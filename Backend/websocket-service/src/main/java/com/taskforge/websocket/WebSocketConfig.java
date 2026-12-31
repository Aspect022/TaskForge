package com.taskforge.websocket;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.messaging.simp.config.ChannelRegistration;
import org.springframework.messaging.simp.config.MessageBrokerRegistry;
import org.springframework.scheduling.concurrent.ThreadPoolTaskScheduler;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.NimbusJwtDecoder;
import org.springframework.web.socket.config.annotation.EnableWebSocketMessageBroker;
import org.springframework.web.socket.config.annotation.StompEndpointRegistry;
import org.springframework.web.socket.config.annotation.WebSocketMessageBrokerConfigurer;

@Configuration
@EnableWebSocketMessageBroker
public class WebSocketConfig implements WebSocketMessageBrokerConfigurer {

	private final StompSecurityInterceptor security;
	private final String[] allowedOrigins;

	public WebSocketConfig(
			StompSecurityInterceptor security, @Value("${taskforge.websocket.allowed-origins}") String[] allowedOrigins) {
		this.security = security;
		this.allowedOrigins = allowedOrigins;
	}

	@Override
	public void registerStompEndpoints(StompEndpointRegistry registry) {
		registry.addEndpoint("/ws").setAllowedOrigins(allowedOrigins);
	}

	@Override
	public void configureMessageBroker(MessageBrokerRegistry registry) {
		ThreadPoolTaskScheduler heartbeats = new ThreadPoolTaskScheduler();
		heartbeats.setPoolSize(1);
		heartbeats.setThreadNamePrefix("ws-heartbeat-");
		heartbeats.setDaemon(true);
		heartbeats.initialize();
		// Without this, "processing" can overtake "completed" on its way to the browser.
		registry.setPreservePublishOrder(true);
		registry.enableSimpleBroker("/queue").setTaskScheduler(heartbeats).setHeartbeatValue(new long[] {10_000, 10_000});
	}

	@Override
	public void configureClientInboundChannel(ChannelRegistration registration) {
		registration.interceptors(security);
	}

	@Configuration
	static class JwtConfig {

		@Bean
		JwtDecoder jwtDecoder(@Value("${taskforge.jwks-uri}") String jwksUri) {
			return NimbusJwtDecoder.withJwkSetUri(jwksUri).build();
		}
	}
}
