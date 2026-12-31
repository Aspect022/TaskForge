package com.taskforge.workerservice.executor;

import com.taskforge.workerservice.config.WorkerProperties;
import org.springframework.mail.SimpleMailMessage;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;

/** Sends {"to": "...", "subject": "...", "body": "..."} as a plain-text email. */
@Component
public class EmailDispatchExecutor implements JobExecutor {

	private final JavaMailSender mailSender;
	private final WorkerProperties properties;

	public EmailDispatchExecutor(JavaMailSender mailSender, WorkerProperties properties) {
		this.mailSender = mailSender;
		this.properties = properties;
	}

	@Override
	public String jobType() {
		return "EMAIL_DISPATCH";
	}

	@Override
	public String execute(JsonNode payload) {
		SimpleMailMessage message = new SimpleMailMessage();
		message.setFrom(properties.mailFrom());
		message.setTo(Payloads.requireText(payload, "to"));
		message.setSubject(Payloads.requireText(payload, "subject"));
		message.setText(Payloads.requireText(payload, "body"));
		mailSender.send(message);
		return "Email accepted by the mail server";
	}
}
