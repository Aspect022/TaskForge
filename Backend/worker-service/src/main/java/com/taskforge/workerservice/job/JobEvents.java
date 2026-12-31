package com.taskforge.workerservice.job;

import java.time.Instant;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.stereotype.Component;
import tools.jackson.databind.ObjectMapper;

/** Live status updates for the WebSocket service. Best effort: the database stays the source of truth. */
@Component
public class JobEvents {

	public static final String TOPIC = "job.events";
	private static final Logger log = LoggerFactory.getLogger(JobEvents.class);

	private final KafkaTemplate<String, String> kafkaTemplate;
	private final ObjectMapper objectMapper;

	public JobEvents(KafkaTemplate<String, String> kafkaTemplate, ObjectMapper objectMapper) {
		this.kafkaTemplate = kafkaTemplate;
		this.objectMapper = objectMapper;
	}

	public void statusChanged(ClaimedJob job, String status) {
		String event = objectMapper.writeValueAsString(Map.of(
				"jobId", job.id(), "userId", job.userId(), "status", status,
				"attempt", job.attempt(), "timestamp", Instant.now().toString()));
		kafkaTemplate.send(TOPIC, job.userId().toString(), event).whenComplete((result, error) -> {
			if (error != null) {
				log.warn("Status update for job {} was not sent", job.id(), error);
			}
		});
	}
}
