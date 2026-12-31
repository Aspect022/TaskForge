package com.taskforge.jobservice.service;

import com.taskforge.jobservice.domain.OutboxEvent;
import com.taskforge.jobservice.repository.OutboxEventRepository;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.data.domain.Limit;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * Moves committed outbox rows to Kafka. A row is only marked as published after the broker acknowledges
 * it, so a crash can cause a duplicate but never a lost job. Workers ignore duplicates.
 */
@Component
@ConditionalOnProperty(name = "taskforge.outbox.enabled", havingValue = "true", matchIfMissing = true)
public class OutboxPublisher {

	static final int BATCH_SIZE = 100;
	private static final long SEND_TIMEOUT_SECONDS = 10;
	private static final Logger log = LoggerFactory.getLogger(OutboxPublisher.class);

	private final OutboxEventRepository repository;
	private final KafkaTemplate<String, String> kafkaTemplate;
	private final ObjectMapper objectMapper;

	public OutboxPublisher(
			OutboxEventRepository repository, KafkaTemplate<String, String> kafkaTemplate, ObjectMapper objectMapper) {
		this.repository = repository;
		this.kafkaTemplate = kafkaTemplate;
		this.objectMapper = objectMapper;
	}

	private record Pending(OutboxEvent event, CompletableFuture<?> result) {
	}

	@Scheduled(fixedDelayString = "${taskforge.outbox.poll-interval:500ms}")
	@Transactional
	public void publishPending() {
		List<Pending> sent = new ArrayList<>();
		for (OutboxEvent event : repository.lockPublishable(Instant.now(), Limit.of(BATCH_SIZE))) {
			JsonNode body = objectMapper.readTree(event.getPayload());
			// Keying by user keeps each user's events in order.
			sent.add(new Pending(event, kafkaTemplate.send(
					topicFor(event, body), body.path("userId").asString(), event.getPayload())));
		}
		for (Pending pending : sent) {
			try {
				pending.result().get(SEND_TIMEOUT_SECONDS, TimeUnit.SECONDS);
				pending.event().setPublishedAt(Instant.now());
			} catch (InterruptedException ex) {
				Thread.currentThread().interrupt();
				return;
			} catch (Exception ex) {
				log.warn("Outbox event {} was not published and will be retried", pending.event().getId(), ex);
			}
		}
	}

	static String topicFor(OutboxEvent event, JsonNode body) {
		if ("JOB_DEAD_LETTERED".equals(event.getEventType())) {
			return "job.dlq";
		}
		if ("JOB_CANCELLED".equals(event.getEventType())) {
			return "job.events";
		}
		return "job." + body.path("priority").asString("NORMAL").toLowerCase(java.util.Locale.ROOT);
	}
}
