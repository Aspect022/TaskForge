package com.taskforge.jobservice.config;

import org.apache.kafka.clients.admin.NewTopic;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.kafka.config.TopicBuilder;
import org.springframework.kafka.core.KafkaAdmin;

@Configuration
@ConditionalOnProperty(name = "taskforge.outbox.enabled", havingValue = "true", matchIfMissing = true)
public class KafkaTopicsConfig {

	@Bean
	KafkaAdmin.NewTopics taskforgeTopics() {
		return new KafkaAdmin.NewTopics(
				topic("job.high", 6), topic("job.normal", 12), topic("job.low", 6), topic("job.dlq", 3), topic("job.events", 6));
	}

	private NewTopic topic(String name, int partitions) {
		return TopicBuilder.name(name).partitions(partitions).build();
	}
}
