package com.taskforge.websocket;

import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.messaging.simp.SimpMessagingTemplate;
import org.springframework.stereotype.Component;
import tools.jackson.databind.ObjectMapper;

/** Sends each job event to the user who owns the job. */
@Component
public class JobEventForwarder {

	private final SimpMessagingTemplate messaging;
	private final ObjectMapper objectMapper;

	public JobEventForwarder(SimpMessagingTemplate messaging, ObjectMapper objectMapper) {
		this.messaging = messaging;
		this.objectMapper = objectMapper;
	}

	/** Every instance reads every event (its group is unique), because any of them may hold the connection. */
	@KafkaListener(topics = "job.events", groupId = "websocket-${random.uuid}")
	void forward(String event) {
		messaging.convertAndSendToUser(objectMapper.readTree(event).path("userId").asString(), "/queue/jobs", event);
	}
}
