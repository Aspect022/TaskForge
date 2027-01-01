package com.taskforge.gateway;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.data.redis.core.ReactiveStringRedisTemplate;
import org.springframework.security.config.Customizer;
import org.springframework.security.config.annotation.web.reactive.EnableWebFluxSecurity;
import org.springframework.security.config.web.server.ServerHttpSecurity;
import org.springframework.security.oauth2.jwt.NimbusReactiveJwtDecoder;
import org.springframework.security.oauth2.jwt.ReactiveJwtDecoder;
import org.springframework.security.oauth2.server.resource.web.server.authentication.ServerBearerTokenAuthenticationConverter;
import org.springframework.security.web.server.SecurityWebFilterChain;
import org.springframework.security.web.server.authentication.ServerAuthenticationConverter;
import reactor.core.publisher.Mono;

@Configuration
@EnableWebFluxSecurity
public class SecurityConfig {

	private static final String AUTH_PATH = "/api/v1/auth/";

	@Bean
	SecurityWebFilterChain securityWebFilterChain(ServerHttpSecurity http) {
		return http
				.csrf(ServerHttpSecurity.CsrfSpec::disable)
				.authorizeExchange(exchange -> exchange
						.pathMatchers(AUTH_PATH + "**", "/ws", "/actuator/**").permitAll()
						.anyExchange().authenticated())
				.oauth2ResourceServer(server -> server
						.bearerTokenConverter(bearerTokenConverter())
						.jwt(Customizer.withDefaults()))
				.build();
	}

	@Bean
	ReactiveJwtDecoder jwtDecoder(@Value("${taskforge.jwks-uri}") String jwksUri, ReactiveStringRedisTemplate redis) {
		return new RevocationCheckingJwtDecoder(NimbusReactiveJwtDecoder.withJwkSetUri(jwksUri).build(), redis);
	}

	/** Ignores tokens on auth routes, so an expired one never blocks signing in, refreshing or signing out. */
	private static ServerAuthenticationConverter bearerTokenConverter() {
		ServerBearerTokenAuthenticationConverter converter = new ServerBearerTokenAuthenticationConverter();
		return exchange -> exchange.getRequest().getPath().value().startsWith(AUTH_PATH)
				? Mono.empty() : converter.convert(exchange);
	}
}
