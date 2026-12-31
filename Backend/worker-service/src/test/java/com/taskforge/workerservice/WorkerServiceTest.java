package com.taskforge.workerservice;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.taskforge.workerservice.executor.JobExecutor;
import com.taskforge.workerservice.job.JobProcessor;
import java.time.Duration;
import java.time.OffsetDateTime;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.kafka.test.context.EmbeddedKafka;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.ActiveProfiles;
import tools.jackson.databind.JsonNode;

@SpringBootTest
@EmbeddedKafka(partitions = 1, topics = {"job.high", "job.normal", "job.low", "job.events"})
@ActiveProfiles("test")
@DirtiesContext
class WorkerServiceTest {

	private static CountDownLatch started;
	private static CountDownLatch interrupted;

	@TestConfiguration
	static class TestExecutors {

		/** Stands in for a job type with no executor, to simulate failures and slow work. */
		@Bean
		JobExecutor scriptedExecutor() {
			return new JobExecutor() {
				@Override
				public String jobType() {
					return "CUSTOM_SCRIPT";
				}

				@Override
				public String execute(JsonNode payload) throws Exception {
					if (payload.path("fail").asBoolean(false)) {
						throw new IllegalStateException("temporary problem");
					}
					started.countDown();
					try {
						Thread.sleep(60_000);
					} catch (InterruptedException ex) {
						interrupted.countDown();
						throw ex;
					}
					return "done";
				}
			};
		}
	}

	@Autowired
	private JdbcClient jdbc;
	@Autowired
	private KafkaTemplate<String, String> kafka;
	@Autowired
	private JobProcessor processor;

	@BeforeEach
	void reset() {
		started = new CountDownLatch(1);
		interrupted = new CountDownLatch(1);
		jdbc.sql("delete from outbox").update();
		jdbc.sql("delete from job_results").update();
		jdbc.sql("delete from jobs").update();
	}

	@Test
	void completesAJobFromKafkaOnceEvenWhenDeliveredTwice() {
		UUID id = job("DATA_EXPORT", "{\"rows\":[{\"a\":1}]}", "QUEUED", 0);
		kafka.send("job.high", "u", "{\"jobId\":\"" + id + "\"}");
		kafka.send("job.high", "u", "{\"jobId\":\"" + id + "\"}");

		await().atMost(Duration.ofSeconds(20)).until(() -> status(id).equals("COMPLETED"));
		processor.process(id);

		assertThat(row(id).get("attempt_count")).isEqualTo(1);
		assertThat(jdbc.sql("select output from job_results").query(String.class).single()).isEqualTo("\"a\\r\\n1\\r\\n\"");
	}

	@Test
	void requeuesAFailedJobWithADelay() {
		UUID id = job("CUSTOM_SCRIPT", "{\"fail\":true}", "QUEUED", 0);

		processor.process(id);

		assertThat(status(id)).isEqualTo("QUEUED");
		assertThat(row(id).get("error_message")).isEqualTo("temporary problem");
		Map<String, Object> event = jdbc.sql("select * from outbox").query().singleRow();
		assertThat(event.get("event_type")).isEqualTo("JOB_RETRY");
		assertThat((OffsetDateTime) event.get("available_at")).isAfter(OffsetDateTime.now().plusSeconds(2));
	}

	@Test
	void deadLettersAJobThatIsOutOfRetries() {
		UUID id = job("CUSTOM_SCRIPT", "{\"fail\":true}", "QUEUED", 3);

		processor.process(id);

		assertThat(status(id)).isEqualTo("FAILED");
		assertThat(jdbc.sql("select event_type from outbox").query(String.class).single()).isEqualTo("JOB_DEAD_LETTERED");
		assertThat(jdbc.sql("select error_detail from job_results").query(String.class).single()).isEqualTo("\"temporary problem\"");
	}

	@Test
	void doesNotRetryABadPayloadOrAnUnsupportedType() {
		UUID badPayload = job("DATA_EXPORT", "{}", "QUEUED", 0);
		UUID unsupported = job("IMAGE_PROCESSING", "{}", "QUEUED", 0);

		processor.process(badPayload);
		processor.process(unsupported);

		assertThat(status(badPayload)).isEqualTo("FAILED");
		assertThat(status(unsupported)).isEqualTo("FAILED");
	}

	@Test
	void stopsARunningJobWhenItIsCancelled() throws Exception {
		UUID id = job("CUSTOM_SCRIPT", "{}", "QUEUED", 0);
		Thread worker = Thread.ofVirtual().start(() -> processor.process(id));
		started.await();
		jdbc.sql("update jobs set status = 'CANCELLED' where id = ?").param(id).update();

		assertThat(worker.join(Duration.ofSeconds(10))).isTrue();
		assertThat(interrupted.await(5, java.util.concurrent.TimeUnit.SECONDS)).isTrue();
		assertThat(status(id)).isEqualTo("CANCELLED");
		assertThat(jdbc.sql("select count(*) from outbox").query(Long.class).single()).isZero();
	}

	@Test
	void retriesAJobThatRunsTooLong() {
		UUID id = job("CUSTOM_SCRIPT", "{}", "QUEUED", 0);

		processor.process(id);

		assertThat(status(id)).isEqualTo("QUEUED");
		assertThat(row(id).get("error_message")).isEqualTo("Timed out after 3 seconds");
	}

	@Test
	void recoversJobsLeftBehindByACrashedWorker() {
		UUID abandoned = job("DATA_EXPORT", "{}", "PROCESSING", 1);
		jdbc.sql("update jobs set started_at = ? where id = ?").params(OffsetDateTime.now().minusHours(1), abandoned).update();
		UUID running = job("DATA_EXPORT", "{}", "PROCESSING", 1);
		jdbc.sql("update jobs set started_at = ? where id = ?").params(OffsetDateTime.now(), running).update();

		processor.recoverAbandonedJobs();

		assertThat(status(abandoned)).isEqualTo("QUEUED");
		assertThat(status(running)).isEqualTo("PROCESSING");
	}

	private UUID job(String type, String payload, String status, int attempts) {
		UUID id = UUID.randomUUID();
		jdbc.sql("""
				insert into jobs (id, user_id, job_type, status, payload, attempt_count, created_at, updated_at)
				values (?, ?, ?, ?, ?, ?, ?, ?)
				""").params(id, UUID.randomUUID(), type, status, payload, attempts, OffsetDateTime.now(), OffsetDateTime.now()).update();
		return id;
	}

	private Map<String, Object> row(UUID id) {
		return jdbc.sql("select * from jobs where id = ?").param(id).query().singleRow();
	}

	private String status(UUID id) {
		return (String) row(id).get("status");
	}
}
