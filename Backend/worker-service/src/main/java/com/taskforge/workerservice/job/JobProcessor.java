package com.taskforge.workerservice.job;

import com.taskforge.workerservice.config.WorkerProperties;
import com.taskforge.workerservice.executor.JobExecutor;
import io.micrometer.core.instrument.MeterRegistry;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import tools.jackson.databind.ObjectMapper;

@Service
public class JobProcessor {

	private static final Logger log = LoggerFactory.getLogger(JobProcessor.class);

	private final JobStore store;
	private final JobEvents events;
	private final WorkerProperties properties;
	private final ObjectMapper objectMapper;
	private final MeterRegistry metrics;
	private final Map<String, JobExecutor> executors;
	private final ExecutorService threads = Executors.newVirtualThreadPerTaskExecutor();

	public JobProcessor(JobStore store, JobEvents events, WorkerProperties properties, ObjectMapper objectMapper,
			MeterRegistry metrics, List<JobExecutor> executors) {
		this.store = store;
		this.events = events;
		this.properties = properties;
		this.objectMapper = objectMapper;
		this.metrics = metrics;
		this.executors = executors.stream().collect(Collectors.toMap(JobExecutor::jobType, Function.identity()));
	}

	public void process(UUID jobId) {
		store.claim(jobId).ifPresent(this::run);
	}

	private void run(ClaimedJob job) {
		events.statusChanged(job, "PROCESSING");
		Instant started = Instant.now();
		Future<String> work = threads.submit(() -> execute(job));
		try {
			String output = await(job, work, started.plus(properties.jobTimeout()));
			if (output == null) {
				record(job, "cancelled", started);
			} else if (store.complete(job, output, Duration.between(started, Instant.now()))) {
				events.statusChanged(job, "COMPLETED");
				record(job, "completed", started);
			}
		} catch (ExecutionException ex) {
			boolean permanent = ex.getCause() instanceof PermanentJobException;
			log.warn("Job {} failed on attempt {}", job.id(), job.attempt(), ex.getCause());
			handleFailure(job, describe(ex.getCause()), permanent, started);
		} catch (TimeoutException ex) {
			handleFailure(job, "Timed out after " + properties.jobTimeout().toSeconds() + " seconds", false, started);
		} catch (InterruptedException ex) {
			// The worker is shutting down. Give the job to another worker straight away.
			Thread.currentThread().interrupt();
			store.retry(job, "Worker stopped", Duration.ZERO);
		} finally {
			work.cancel(true);
		}
	}

	private String execute(ClaimedJob job) throws Exception {
		JobExecutor executor = executors.get(job.type());
		if (executor == null) {
			throw new PermanentJobException("This worker does not support " + job.type() + " jobs");
		}
		return executor.execute(objectMapper.readTree(job.payload()));
	}

	/** Waits for the result, checking once a second for a cancellation. Returns null when cancelled. */
	private String await(ClaimedJob job, Future<String> work, Instant deadline)
			throws ExecutionException, InterruptedException, TimeoutException {
		while (true) {
			long left = Duration.between(Instant.now(), deadline).toMillis();
			if (left <= 0) {
				throw new TimeoutException();
			}
			try {
				return work.get(Math.min(left, 1_000), TimeUnit.MILLISECONDS);
			} catch (TimeoutException ex) {
				if (!store.isStillOurs(job)) {
					return null;
				}
			}
		}
	}

	private void handleFailure(ClaimedJob job, String error, boolean permanent, Instant started) {
		if (!permanent && job.attempt() <= job.maxRetries()) {
			if (store.retry(job, error, properties.retryDelay(job.attempt()))) {
				events.statusChanged(job, "QUEUED");
				record(job, "retried", started);
			}
		} else if (store.fail(job, error, Duration.between(started, Instant.now()))) {
			events.statusChanged(job, "FAILED");
			record(job, "failed", started);
		}
	}

	/** Recovers jobs left in PROCESSING by a worker that crashed. */
	@Scheduled(fixedDelayString = "${taskforge.worker.recovery-interval:1m}")
	public void recoverAbandonedJobs() {
		Instant cutoff = Instant.now().minus(properties.jobTimeout()).minusSeconds(60);
		for (ClaimedJob job : store.findAbandoned(cutoff)) {
			log.warn("Recovering job {}: its worker stopped responding", job.id());
			handleFailure(job, "Worker stopped responding", false, Instant.now());
		}
	}

	private void record(ClaimedJob job, String outcome, Instant started) {
		metrics.timer("taskforge.jobs", "type", job.type(), "outcome", outcome)
				.record(Duration.between(started, Instant.now()));
	}

	private static String describe(Throwable error) {
		return error.getMessage() == null ? error.getClass().getSimpleName() : error.getMessage();
	}
}
