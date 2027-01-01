package com.taskforge.websocket;

import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.messaging.Message;
import org.springframework.messaging.MessageChannel;
import org.springframework.messaging.MessagingException;
import org.springframework.messaging.simp.stomp.StompCommand;
import org.springframework.messaging.simp.stomp.StompHeaderAccessor;
import org.springframework.messaging.support.ChannelInterceptor;
import org.springframework.messaging.support.MessageHeaderAccessor;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.JwtException;
import org.springframework.stereotype.Component;

/**
 * Clients send their access token in the CONNECT frame, because browsers cannot set headers on a WebSocket
 * request. After that they may only subscribe to their own job updates.
 */
@Component
public class StompSecurityInterceptor implements ChannelInterceptor {

	static final String JOB_UPDATES = "/user/queue/jobs";
	private static final String BEARER = "Bearer ";

	private final JwtDecoder jwtDecoder;
	private final StringRedisTemplate redis;

	public StompSecurityInterceptor(JwtDecoder jwtDecoder, StringRedisTemplate redis) {
		this.jwtDecoder = jwtDecoder;
		this.redis = redis;
	}

	@Override
	public Message<?> preSend(Message<?> message, MessageChannel channel) {
		StompHeaderAccessor frame = MessageHeaderAccessor.getAccessor(message, StompHeaderAccessor.class);
		StompCommand command = frame == null ? null : frame.getCommand();
		if (command == StompCommand.CONNECT || command == StompCommand.STOMP) {
			String userId = authenticate(frame.getFirstNativeHeader("Authorization"));
			frame.setUser(() -> userId);
		} else if (command == StompCommand.SUBSCRIBE && !JOB_UPDATES.equals(frame.getDestination())) {
			throw new MessagingException("You can only subscribe to " + JOB_UPDATES);
		} else if (command == StompCommand.SEND) {
			throw new MessagingException("This connection only delivers updates");
		}
		return message;
	}

	private String authenticate(String header) {
		if (header == null || !header.startsWith(BEARER)) {
			throw new MessagingException("CONNECT needs an Authorization header with a bearer token");
		}
		try {
			Jwt jwt = jwtDecoder.decode(header.substring(BEARER.length()));
			if (Boolean.TRUE.equals(redis.hasKey("blacklist:" + jwt.getId()))) {
				throw new MessagingException("Token has been revoked");
			}
			return jwt.getSubject();
		} catch (JwtException ex) {
			throw new MessagingException("Token is not valid");
		}
	}
}
