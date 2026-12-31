package com.taskforge.gateway;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.when;

import com.nimbusds.jose.JOSEException;
import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.JWSHeader;
import com.nimbusds.jose.crypto.RSASSASigner;
import com.nimbusds.jose.jwk.JWKSet;
import com.nimbusds.jose.jwk.RSAKey;
import com.nimbusds.jose.jwk.gen.RSAKeyGenerator;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.SignedJWT;
import com.sun.net.httpserver.Headers;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.URI;
import java.time.Duration;
import java.time.Instant;
import java.util.Date;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.cloud.gateway.filter.ratelimit.RateLimiter;
import org.springframework.cloud.gateway.filter.ratelimit.RedisRateLimiter;
import org.springframework.data.redis.core.ReactiveStringRedisTemplate;
import org.springframework.http.HttpHeaders;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.reactive.server.WebTestClient;
import org.springframework.web.reactive.socket.client.ReactorNettyWebSocketClient;
import reactor.core.publisher.Mono;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = "management.server.port=0")
class ApiGatewayTest {

	private static final AtomicReference<Headers> received = new AtomicReference<>();
	private static RSAKey key;
	private static HttpServer backend;

	@MockitoBean
	private ReactiveStringRedisTemplate redis;
	@MockitoBean
	private RedisRateLimiter rateLimiter;
	@LocalServerPort
	private int port;
	private WebTestClient client;

	/** One server plays both auth-service, which publishes the signing key, and job-service. */
	@DynamicPropertySource
	static void startBackend(DynamicPropertyRegistry registry) throws JOSEException, IOException {
		key = new RSAKeyGenerator(2048).keyID("test").generate();
		byte[] jwks = new JWKSet(key.toPublicJWK()).toString().getBytes();
		backend = HttpServer.create(new InetSocketAddress("localhost", 0), 0);
		backend.createContext("/.well-known/jwks.json", exchange -> {
			exchange.getResponseHeaders().set("Content-Type", "application/json");
			exchange.sendResponseHeaders(200, jwks.length);
			exchange.getResponseBody().write(jwks);
			exchange.close();
		});
		backend.createContext("/api/", exchange -> {
			received.set(exchange.getRequestHeaders());
			exchange.sendResponseHeaders(200, -1);
			exchange.close();
		});
		backend.createContext("/ws", exchange -> {
			received.set(exchange.getRequestHeaders());
			exchange.sendResponseHeaders(400, -1);
			exchange.close();
		});
		backend.start();
		String url = "http://localhost:" + backend.getAddress().getPort();
		registry.add("AUTH_SERVICE_URL", () -> url);
		registry.add("JOB_SERVICE_URL", () -> url);
		registry.add("WEBSOCKET_SERVICE_URL", () -> url);
	}

	@AfterAll
	static void stopBackend() {
		backend.stop(0);
	}

	@BeforeEach
	void setUp() {
		received.set(null);
		client = WebTestClient.bindToServer().baseUrl("http://localhost:" + port).build();
		when(redis.hasKey(anyString())).thenReturn(Mono.just(false));
		allowRequests(true);
	}

	@Test
	void replacesSpoofedUserHeadersWithTheTokenOwner() {
		String userId = UUID.randomUUID().toString();
		client.get().uri("/api/v1/jobs")
				.headers(headers -> headers.setBearerAuth(token(userId, "id-1", 60)))
				.header("X-User-Id", "someone-else").header("X-User-Role", "ADMIN")
				.exchange().expectStatus().isOk().expectHeader().exists("X-Correlation-ID");

		assertThat(received.get().get("X-User-Id")).containsExactly(userId);
		assertThat(received.get().get("X-User-Role")).containsExactly("USER");
	}

	@Test
	void rejectsMissingExpiredAndForgedTokens() throws JOSEException {
		client.get().uri("/api/v1/jobs").header("X-User-Id", "someone").exchange().expectStatus().isUnauthorized();
		expectUnauthorized(token("u", "id-2", -120));
		RSAKey attacker = new RSAKeyGenerator(2048).keyID("test").generate();
		expectUnauthorized(sign(attacker, "u", "id-3", 60));
		assertThat(received.get()).isNull();
	}

	@Test
	void rejectsATokenAfterLogout() {
		when(redis.hasKey("blacklist:logged-out")).thenReturn(Mono.just(true));
		expectUnauthorized(token("u", "logged-out", 60));
	}

	@Test
	void letsUsersReachAuthRoutesWithoutAValidToken() {
		client.post().uri("/api/v1/auth/login").headers(headers -> headers.setBearerAuth("expired"))
				.header("X-User-Id", "someone").exchange().expectStatus().isOk();
		assertThat(received.get().containsKey("X-User-Id")).isFalse();
	}

	@Test
	void returns429WhenTheLimitIsReached() {
		allowRequests(false);
		client.post().uri("/api/v1/jobs").headers(headers -> headers.setBearerAuth(token("u", "id-4", 60)))
				.exchange().expectStatus().isEqualTo(429);
		assertThat(received.get()).isNull();
	}

	@Test
	void onlyLetsTheWebsiteOpenWebSockets() {
		openWebSocket("https://evil.example");
		assertThat(received.get()).isNull();
		openWebSocket("http://localhost:3000");
		assertThat(received.get()).isNotNull();
	}

	/** The backend refuses the upgrade, so the connection always closes. What matters is whether the request got there. */
	private void openWebSocket(String origin) {
		HttpHeaders headers = new HttpHeaders();
		headers.setOrigin(origin);
		new ReactorNettyWebSocketClient().execute(URI.create("ws://localhost:" + port + "/ws"), headers, session -> session.receive().then())
				.onErrorComplete().block(Duration.ofSeconds(10));
	}

	private void allowRequests(boolean allowed) {
		when(rateLimiter.isAllowed(anyString(), any())).thenReturn(Mono.just(new RateLimiter.Response(allowed, Map.of())));
	}

	private void expectUnauthorized(String token) {
		client.get().uri("/api/v1/jobs").headers(headers -> headers.setBearerAuth(token))
				.exchange().expectStatus().isUnauthorized();
	}

	private static String token(String userId, String id, long secondsLeft) {
		return sign(key, userId, id, secondsLeft);
	}

	private static String sign(RSAKey signingKey, String userId, String id, long secondsLeft) {
		try {
			SignedJWT jwt = new SignedJWT(new JWSHeader.Builder(JWSAlgorithm.RS256).keyID("test").build(),
					new JWTClaimsSet.Builder().subject(userId).jwtID(id).claim("role", "USER")
							.expirationTime(Date.from(Instant.now().plusSeconds(secondsLeft))).build());
			jwt.sign(new RSASSASigner(signingKey));
			return jwt.serialize();
		} catch (JOSEException ex) {
			throw new IllegalStateException(ex);
		}
	}
}
