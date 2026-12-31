package com.taskforge.gateway;

import org.springframework.data.redis.core.ReactiveStringRedisTemplate;
import org.springframework.security.oauth2.jwt.BadJwtException;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.ReactiveJwtDecoder;
import reactor.core.publisher.Mono;

/** Rejects valid tokens that auth-service blacklisted at logout. */
class RevocationCheckingJwtDecoder implements ReactiveJwtDecoder {

	private final ReactiveJwtDecoder delegate;
	private final ReactiveStringRedisTemplate redis;

	RevocationCheckingJwtDecoder(ReactiveJwtDecoder delegate, ReactiveStringRedisTemplate redis) {
		this.delegate = delegate;
		this.redis = redis;
	}

	@Override
	public Mono<Jwt> decode(String token) {
		return delegate.decode(token).flatMap(jwt -> redis.hasKey("blacklist:" + jwt.getId())
				.flatMap(revoked -> revoked ? Mono.error(new BadJwtException("Token has been revoked")) : Mono.just(jwt)));
	}
}
