package com.taskforge.workerservice.job;

import java.util.UUID;

/** A job this worker owns. The attempt number guards every later update against a newer attempt. */
public record ClaimedJob(
		UUID id, UUID userId, String type, String priority, String payload, int attempt, int maxRetries) {
}
