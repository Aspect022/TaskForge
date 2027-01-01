package com.taskforge.websocket;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.awaitility.Awaitility.await;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.when;

import java.lang.reflect.Type;
import java.time.Duration;
import java.util.List;
import java.util.Queue;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.TimeUnit;
import java.util.stream.IntStream;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.kafka.test.context.EmbeddedKafka;
import org.springframework.messaging.converter.StringMessageConverter;
import org.springframework.messaging.simp.stomp.StompFrameHandler;
import org.springframework.messaging.simp.stomp.StompHeaders;
import org.springframework.messaging.simp.stomp.StompSession;
import org.springframework.messaging.simp.stomp.StompSessionHandlerAdapter;
import org.springframework.security.oauth2.jwt.BadJwtException;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.web.socket.WebSocketHttpHeaders;
import org.springframework.web.socket.client.standard.StandardWebSocketClient;
import org.springframework.web.socket.messaging.WebSocketStompClient;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
		properties = "spring.kafka.bootstrap-servers=${spring.embedded.kafka.brokers}")
@EmbeddedKafka(partitions = 1, topics = "job.events")
@DirtiesContext
class WebSocketServiceTest {

	@MockitoBean
	private JwtDecoder jwtDecoder;
	@MockitoBean
	private StringRedisTemplate redis;
	@Autowired
	private KafkaTemplate<String, String> kafka;
	@LocalServerPort
	private int port;

	@BeforeEach
	void setUp() {
		when(jwtDecoder.decode(anyString())).thenThrow(new BadJwtException("bad"));
		doReturn(Jwt.withTokenValue("alice-token").header("alg", "RS256").subject("alice").jti("alice-id").build())
				.when(jwtDecoder).decode("alice-token");
		when(redis.hasKey(anyString())).thenReturn(false);
	}

	@Test
	void deliversOnlyTheUsersOwnJobUpdates() throws Exception {
		StompSession session = connect("alice-token");
		Queue<String> received = new ConcurrentLinkedQueue<>();
		session.subscribe(StompSecurityInterceptor.JOB_UPDATES, collectInto(received));

		// The consumer starts at the newest message, so keep sending until it has joined.
		await().atMost(Duration.ofSeconds(30)).pollInterval(Duration.ofMillis(500)).until(() -> {
			kafka.send("job.events", "bob", "{\"userId\":\"bob\",\"status\":\"COMPLETED\"}");
			kafka.send("job.events", "alice", "{\"userId\":\"alice\",\"status\":\"COMPLETED\"}");
			return received.size() >= 2;
		});
		assertThat(received).allMatch(event -> event.contains("\"alice\""));
	}

	@Test
	void deliversUpdatesInOrder() throws Exception {
		StompSession session = connect("alice-token");
		Queue<String> received = new ConcurrentLinkedQueue<>();
		session.subscribe(StompSecurityInterceptor.JOB_UPDATES, collectInto(received));
		await().atMost(Duration.ofSeconds(30)).pollInterval(Duration.ofMillis(500)).until(() -> {
			kafka.send("job.events", "alice", "{\"userId\":\"alice\",\"status\":\"QUEUED\"}");
			return !received.isEmpty();
		});

		List<String> sent = IntStream.range(0, 900).mapToObj(i -> "{\"userId\":\"alice\",\"attempt\":" + i + "}").toList();
		// Like real jobs: a few updates at once, then a pause. Idle threads then race to send them.
		for (int i = 0; i < sent.size(); i++) {
			kafka.send("job.events", "alice", sent.get(i));
			if (i % 3 == 2) {
				Thread.sleep(10);
			}
		}
		await().atMost(Duration.ofSeconds(20)).until(() -> received.stream().filter(sent::contains).count() == sent.size());
		assertThat(received.stream().filter(sent::contains)).containsExactlyElementsOf(sent);
	}

	@Test
	void refusesInvalidAndRevokedTokens() {
		assertThatThrownBy(() -> connect("forged")).isInstanceOf(java.util.concurrent.ExecutionException.class);
		when(redis.hasKey("blacklist:alice-id")).thenReturn(true);
		assertThatThrownBy(() -> connect("alice-token")).isInstanceOf(java.util.concurrent.ExecutionException.class);
	}

	@Test
	void closesTheConnectionWhenAClientSubscribesToAnythingElse() throws Exception {
		StompSession session = connect("alice-token");
		session.subscribe("/queue/jobs", collectInto(new ConcurrentLinkedQueue<>()));
		await().atMost(Duration.ofSeconds(10)).until(() -> !session.isConnected());
	}

	private StompSession connect(String token) throws Exception {
		WebSocketStompClient client = new WebSocketStompClient(new StandardWebSocketClient());
		client.setMessageConverter(new StringMessageConverter());
		StompHeaders headers = new StompHeaders();
		headers.add("Authorization", "Bearer " + token);
		return client.connectAsync("ws://localhost:" + port + "/ws", new WebSocketHttpHeaders(), headers,
				new StompSessionHandlerAdapter() { }).get(10, TimeUnit.SECONDS);
	}

	private static StompFrameHandler collectInto(Queue<String> received) {
		return new StompFrameHandler() {
			@Override
			public Type getPayloadType(StompHeaders headers) {
				return String.class;
			}

			@Override
			public void handleFrame(StompHeaders headers, Object payload) {
				received.add((String) payload);
			}
		};
	}
}
