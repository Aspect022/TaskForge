package com.taskforge.workerservice.executor;

import tools.jackson.databind.JsonNode;

/**
 * Runs one type of job. Return the output to store with the job. Throw PermanentJobException when a retry
 * cannot help, or any other exception to be retried. Long work should react to thread interruption.
 */
public interface JobExecutor {

	String jobType();

	String execute(JsonNode payload) throws Exception;
}
