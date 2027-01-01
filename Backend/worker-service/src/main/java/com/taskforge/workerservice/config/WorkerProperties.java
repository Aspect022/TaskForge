package com.taskforge.workerservice.config;

import java.time.Duration;
import java.util.Set;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

@ConfigurationProperties(prefix = "taskforge.worker")
public record WorkerProperties(
		@DefaultValue("5m") Duration jobTimeout,
		@DefaultValue("5s") Duration retryBaseDelay,
		@DefaultValue("5m") Duration retryMaxDelay,
		@DefaultValue("noreply@taskforge.local") String mailFrom,
		@DefaultValue Set<String> webhookAllowedHosts
) {
	/** Doubles the delay for each failed attempt, up to the maximum. */
	public Duration retryDelay(int attempt) {
		Duration delay = retryBaseDelay.multipliedBy(1L << Math.min(attempt - 1, 20));
		return delay.compareTo(retryMaxDelay) > 0 ? retryMaxDelay : delay;
	}
}
