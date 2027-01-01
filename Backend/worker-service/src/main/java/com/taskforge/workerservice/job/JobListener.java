package com.taskforge.workerservice.job;

import java.util.UUID;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;
import tools.jackson.databind.ObjectMapper;

/** Each priority has its own consumers, so low-priority work can never hold up urgent jobs. */
@Component
public class JobListener {

	private final JobProcessor processor;
	private final ObjectMapper objectMapper;

	public JobListener(JobProcessor processor, ObjectMapper objectMapper) {
		this.processor = processor;
		this.objectMapper = objectMapper;
	}

	@KafkaListener(id = "high", topics = "job.high", idIsGroup = false, concurrency = "${WORKER_CONCURRENCY_HIGH:4}")
	void high(String message) {
		handle(message);
	}

	@KafkaListener(id = "normal", topics = "job.normal", idIsGroup = false, concurrency = "${WORKER_CONCURRENCY_NORMAL:4}")
	void normal(String message) {
		handle(message);
	}

	@KafkaListener(id = "low", topics = "job.low", idIsGroup = false, concurrency = "${WORKER_CONCURRENCY_LOW:2}")
	void low(String message) {
		handle(message);
	}

	private void handle(String message) {
		processor.process(UUID.fromString(objectMapper.readTree(message).path("jobId").asString()));
	}
}
