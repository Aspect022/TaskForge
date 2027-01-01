package com.taskforge.workerservice.job;

/** A failure that a retry cannot fix, such as an invalid payload. */
public class PermanentJobException extends RuntimeException {

	public PermanentJobException(String message) {
		super(message);
	}
}
