package com.taskforge.jobservice.service;

import static org.assertj.core.api.Assertions.assertThat;

import com.taskforge.jobservice.domain.JobPriority;
import com.taskforge.jobservice.domain.JobType;
import com.taskforge.jobservice.domain.OutboxEvent;
import com.taskforge.jobservice.dto.JobSubmitRequest;
import com.taskforge.jobservice.repository.OutboxEventRepository;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.apache.kafka.clients.consumer.Consumer;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.common.serialization.StringDeserializer;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.kafka.core.DefaultKafkaConsumerFactory;
import org.springframework.kafka.test.EmbeddedKafkaBroker;
import org.springframework.kafka.test.context.EmbeddedKafka;
import org.springframework.kafka.test.utils.KafkaTestUtils;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.ActiveProfiles;
import tools.jackson.databind.ObjectMapper;

@SpringBootTest(properties = {
		"taskforge.outbox.enabled=true",
		"taskforge.outbox.poll-interval=1h",
		"spring.kafka.bootstrap-servers=${spring.embedded.kafka.brokers}"})
@EmbeddedKafka
@ActiveProfiles("test")
@DirtiesContext
class OutboxPublisherTest {

	@Autowired
	private JobService jobService;
	@Autowired
	private OutboxPublisher publisher;
	@Autowired
	private OutboxEventRepository repository;
	@Autowired
	private EmbeddedKafkaBroker broker;
	@Autowired
	private ObjectMapper objectMapper;

	@BeforeEach
	void clearOutbox() {
		repository.deleteAll();
	}

	@Test
	void publishesSubmittedJobOnceToItsPriorityTopic() {
		UUID userId = UUID.randomUUID();
		UUID jobId = jobService.submitJob(
				new JobSubmitRequest(JobType.DATA_EXPORT, JobPriority.HIGH, objectMapper.readTree("{\"rows\":[]}")), userId, "c1").jobId();

		publisher.publishPending();
		publisher.publishPending();

		try (Consumer<String, String> consumer = consumer("job.high")) {
			var records = KafkaTestUtils.getRecords(consumer, Duration.ofSeconds(10));
			assertThat(records.count()).isEqualTo(1);
			ConsumerRecord<String, String> record = records.iterator().next();
			assertThat(record.key()).isEqualTo(userId.toString());
			assertThat(objectMapper.readTree(record.value()).path("jobId").asString()).isEqualTo(jobId.toString());
		}
		assertThat(repository.findAll()).allSatisfy(event -> assertThat(event.getPublishedAt()).isNotNull());
	}

	@Test
	void holdsBackEventsUntilTheirDelayHasPassed() {
		OutboxEvent delayed = new OutboxEvent("Job", UUID.randomUUID(), "JOB_RETRY", "{\"userId\":\"u\",\"priority\":\"LOW\"}");
		delayed.setAvailableAt(Instant.now().plusSeconds(60));
		repository.save(delayed);

		publisher.publishPending();
		assertThat(repository.findById(delayed.getId()).orElseThrow().getPublishedAt()).isNull();

		OutboxEvent due = repository.findById(delayed.getId()).orElseThrow();
		due.setAvailableAt(Instant.now().minusSeconds(1));
		repository.save(due);
		publisher.publishPending();
		assertThat(repository.findById(delayed.getId()).orElseThrow().getPublishedAt()).isNotNull();
	}

	private Consumer<String, String> consumer(String topic) {
		Map<String, Object> props = KafkaTestUtils.consumerProps(broker, "test-" + UUID.randomUUID(), true);
		props.put("auto.offset.reset", "earliest");
		var consumer = new DefaultKafkaConsumerFactory<>(props, new StringDeserializer(), new StringDeserializer()).createConsumer();
		consumer.subscribe(List.of(topic));
		return consumer;
	}
}
