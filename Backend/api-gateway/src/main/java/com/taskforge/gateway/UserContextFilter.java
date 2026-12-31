package com.taskforge.gateway;

import java.util.UUID;
import org.springframework.cloud.gateway.filter.GatewayFilterChain;
import org.springframework.cloud.gateway.filter.GlobalFilter;
import org.springframework.core.Ordered;
import org.springframework.http.server.reactive.ServerHttpRequest;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ServerWebExchange;
import reactor.core.publisher.Mono;

/**
 * Tells the services behind the gateway who the user is. They trust these headers, so any copy sent by the
 * client is removed first.
 */
@Component
public class UserContextFilter implements GlobalFilter, Ordered {

	static final String USER_ID = "X-User-Id";
	static final String USER_ROLE = "X-User-Role";
	static final String CORRELATION_ID = "X-Correlation-ID";

	@Override
	public Mono<Void> filter(ServerWebExchange exchange, GatewayFilterChain chain) {
		String correlationId = correlationId(exchange.getRequest());
		exchange.getResponse().getHeaders().set(CORRELATION_ID, correlationId);
		ServerHttpRequest request = exchange.getRequest().mutate().headers(headers -> {
			headers.remove(USER_ID);
			headers.remove(USER_ROLE);
			headers.set(CORRELATION_ID, correlationId);
		}).build();

		return exchange.getPrincipal()
				.ofType(JwtAuthenticationToken.class)
				.map(authentication -> withUser(request, authentication.getToken()))
				.defaultIfEmpty(request)
				.flatMap(updated -> chain.filter(exchange.mutate().request(updated).build()));
	}

	@Override
	public int getOrder() {
		return Ordered.HIGHEST_PRECEDENCE;
	}

	private static ServerHttpRequest withUser(ServerHttpRequest request, Jwt jwt) {
		return request.mutate()
				.header(USER_ID, jwt.getSubject())
				.header(USER_ROLE, jwt.getClaimAsString("role"))
				.build();
	}

	private static String correlationId(ServerHttpRequest request) {
		String supplied = request.getHeaders().getFirst(CORRELATION_ID);
		return supplied != null && supplied.matches("[A-Za-z0-9-]{1,64}") ? supplied : UUID.randomUUID().toString();
	}
}
