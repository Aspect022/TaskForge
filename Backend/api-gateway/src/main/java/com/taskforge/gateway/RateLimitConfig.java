package com.taskforge.gateway;

import java.net.InetSocketAddress;
import java.security.Principal;
import org.springframework.cloud.gateway.filter.ratelimit.KeyResolver;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Primary;
import reactor.core.publisher.Mono;

@Configuration
public class RateLimitConfig {

	@Bean
	@Primary
	KeyResolver userKeyResolver() {
		return exchange -> exchange.getPrincipal().map(Principal::getName);
	}

	@Bean
	KeyResolver clientIpKeyResolver() {
		return exchange -> {
			InetSocketAddress address = exchange.getRequest().getRemoteAddress();
			return Mono.just(address == null ? "unknown" : address.getAddress().getHostAddress());
		};
	}
}
