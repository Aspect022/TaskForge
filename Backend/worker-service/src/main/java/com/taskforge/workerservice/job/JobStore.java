package com.taskforge.workerservice.job;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Duration;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ObjectNode;

/**
 * Job state changes. Each update names the status and attempt it expects, so a duplicate message, a
 * cancellation or a second worker can never overwrite a newer state.
 */
@Repository
public class JobStore {

	private static final String COLUMNS =
			"select id, user_id, job_type, priority, payload, attempt_count, max_retries from jobs ";

	private final JdbcClient jdbc;
	private final ObjectMapper objectMapper;

	public JobStore(JdbcClient jdbc, ObjectMapper objectMapper) {
		this.jdbc = jdbc;
		this.objectMapper = objectMapper;
	}

	/** Moves a queued job to PROCESSING. Empty if it was cancelled or another worker already has it. */
	@Transactional
	public Optional<ClaimedJob> claim(UUID jobId) {
		int claimed = jdbc.sql("""
				update jobs set status = 'PROCESSING', attempt_count = attempt_count + 1,
				    started_at = :now, updated_at = :now, version = version + 1
				where id = :id and status = 'QUEUED'
				""").param("now", now()).param("id", jobId).update();
		if (claimed == 0) {
			return Optional.empty();
		}
		return jdbc.sql(COLUMNS + "where id = :id").param("id", jobId).query(JobStore::map).optional();
	}

	public boolean isStillOurs(ClaimedJob job) {
		return jdbc.sql("select count(*) from jobs where id = :id and status = 'PROCESSING' and attempt_count = :attempt")
				.param("id", job.id()).param("attempt", job.attempt()).query(Long.class).single() == 1;
	}

	@Transactional
	public boolean complete(ClaimedJob job, String output, Duration duration) {
		if (!finish(job, "COMPLETED", null)) {
			return false;
		}
		saveResult(job, output, null, duration);
		return true;
	}

	/** Puts the job back in the queue. The outbox publisher holds the event until the delay has passed. */
	@Transactional
	public boolean retry(ClaimedJob job, String error, Duration delay) {
		int updated = jdbc.sql("""
				update jobs set status = 'QUEUED', error_message = :error, updated_at = :now, version = version + 1
				where id = :id and status = 'PROCESSING' and attempt_count = :attempt
				""").param("error", error).param("now", now()).param("id", job.id()).param("attempt", job.attempt()).update();
		if (updated == 1) {
			writeEvent(job, "JOB_RETRY", now().plus(delay));
		}
		return updated == 1;
	}

	@Transactional
	public boolean fail(ClaimedJob job, String error, Duration duration) {
		if (!finish(job, "FAILED", error)) {
			return false;
		}
		saveResult(job, null, error, duration);
		writeEvent(job, "JOB_DEAD_LETTERED", null);
		return true;
	}

	/** Jobs whose worker stopped before it could report a result. */
	public List<ClaimedJob> findAbandoned(Instant startedBefore) {
		return jdbc.sql(COLUMNS + "where status = 'PROCESSING' and started_at < :cutoff order by started_at limit 100")
				.param("cutoff", startedBefore.atOffset(ZoneOffset.UTC)).query(JobStore::map).list();
	}

	private boolean finish(ClaimedJob job, String status, String error) {
		return jdbc.sql("""
				update jobs set status = :status, error_message = :error, completed_at = :now, updated_at = :now,
				    version = version + 1
				where id = :id and status = 'PROCESSING' and attempt_count = :attempt
				""").param("status", status).param("error", error).param("now", now())
				.param("id", job.id()).param("attempt", job.attempt()).update() == 1;
	}

	private void saveResult(ClaimedJob job, String output, String error, Duration duration) {
		jdbc.sql("""
				insert into job_results (id, job_id, output, error_detail, duration_ms, created_at)
				values (:id, :jobId, :output, :error, :duration, :now)
				""").param("id", UUID.randomUUID()).param("jobId", job.id()).param("output", json(output))
				.param("error", json(error)).param("duration", duration.toMillis()).param("now", now()).update();
	}

	/** job-service reads both result columns as JSON. */
	private String json(String text) {
		return text == null ? null : objectMapper.writeValueAsString(text);
	}

	private void writeEvent(ClaimedJob job, String eventType, OffsetDateTime availableAt) {
		ObjectNode event = objectMapper.createObjectNode()
				.put("eventId", UUID.randomUUID().toString())
				.put("jobId", job.id().toString())
				.put("userId", job.userId().toString())
				.put("eventType", eventType)
				.put("jobType", job.type())
				.put("priority", job.priority())
				.put("attemptCount", job.attempt())
				.put("maxRetries", job.maxRetries())
				.put("timestamp", Instant.now().toString());
		event.set("payload", objectMapper.readTree(job.payload()));
		jdbc.sql("""
				insert into outbox (id, aggregate_type, aggregate_id, event_type, payload, created_at, available_at)
				values (:id, 'Job', :jobId, :type, :payload, :now, :availableAt)
				""").param("id", UUID.randomUUID()).param("jobId", job.id()).param("type", eventType)
				.param("payload", objectMapper.writeValueAsString(event)).param("now", now())
				.param("availableAt", availableAt, java.sql.Types.TIMESTAMP_WITH_TIMEZONE).update();
	}

	private static OffsetDateTime now() {
		return OffsetDateTime.now(ZoneOffset.UTC);
	}

	private static ClaimedJob map(ResultSet rs, int row) throws SQLException {
		return new ClaimedJob(rs.getObject("id", UUID.class), rs.getObject("user_id", UUID.class),
				rs.getString("job_type"), rs.getString("priority"), rs.getString("payload"),
				rs.getInt("attempt_count"), rs.getInt("max_retries"));
	}
}
