package com.taskforge.workerservice.executor;

import com.taskforge.workerservice.config.WorkerProperties;
import com.taskforge.workerservice.job.PermanentJobException;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.Set;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;

/**
 * POSTs {"url": "...", "body": {...}} as JSON. Only hosts on the allow list can be called and redirects are
 * not followed, so users cannot make the worker reach internal services.
 */
@Component
public class WebhookCallExecutor implements JobExecutor {

	private final HttpClient client = HttpClient.newBuilder()
			.connectTimeout(Duration.ofSeconds(10)).followRedirects(HttpClient.Redirect.NEVER).build();
	private final Set<String> allowedHosts;

	public WebhookCallExecutor(WorkerProperties properties) {
		this.allowedHosts = properties.webhookAllowedHosts();
	}

	@Override
	public String jobType() {
		return "WEBHOOK_CALL";
	}

	@Override
	public String execute(JsonNode payload) throws IOException, InterruptedException {
		HttpRequest request = HttpRequest.newBuilder(target(Payloads.requireText(payload, "url")))
				.timeout(Duration.ofSeconds(30)).header("Content-Type", "application/json")
				.POST(HttpRequest.BodyPublishers.ofString(payload.path("body").isMissingNode() ? "{}" : payload.path("body").toString()))
				.build();
		int status = client.send(request, HttpResponse.BodyHandlers.discarding()).statusCode();
		if (status >= 200 && status < 300) {
			return "Webhook returned " + status;
		}
		if (status >= 500 || status == 408 || status == 429) {
			throw new IOException("Webhook returned " + status);
		}
		throw new PermanentJobException("Webhook returned " + status);
	}

	private URI target(String url) {
		URI uri;
		try {
			uri = URI.create(url);
		} catch (IllegalArgumentException ex) {
			throw new PermanentJobException("Webhook URL is not valid");
		}
		if (!"http".equals(uri.getScheme()) && !"https".equals(uri.getScheme())) {
			throw new PermanentJobException("Webhook URL must use http or https");
		}
		if (uri.getHost() == null || !allowedHosts.contains(uri.getHost())) {
			throw new PermanentJobException("Webhook host is not on the allow list");
		}
		return uri;
	}
}
