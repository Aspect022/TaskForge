package com.taskforge.workerservice.executor;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.sun.net.httpserver.HttpServer;
import com.taskforge.workerservice.config.WorkerProperties;
import com.taskforge.workerservice.job.PermanentJobException;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.time.Duration;
import java.util.Set;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

class ExecutorsTest {

	private final ObjectMapper mapper = new ObjectMapper();

	@Test
	void exportQuotesValuesAndDisarmsFormulas() {
		String csv = new DataExportExecutor().execute(json("""
				{"rows": [{"name": "Rao, A", "n": -5}, {"name": "=1+1", "extra": "say \\"hi\\""}]}
				"""));
		assertThat(csv).isEqualTo("name,n,extra\r\n\"Rao, A\",-5,\r\n'=1+1,,\"say \"\"hi\"\"\"\r\n");
	}

	@Test
	void reportSummarisesNumericColumns() {
		String report = new ReportGenerationExecutor().execute(json("""
				{"title": "Sales", "rows": [{"city": "Pune", "amount": 10}, {"city": "Delhi", "amount": 20.5}]}
				"""));
		assertThat(report).contains("# Sales", "Rows: 2", "| amount | 2 | 30.5 | 15.25 | 10 | 20.5 |").doesNotContain("| city");
	}

	@Test
	void webhookRefusesHostsThatAreNotAllowed() {
		WebhookCallExecutor webhook = webhook("example.com");
		assertThatThrownBy(() -> webhook.execute(json("{\"url\": \"http://169.254.169.254/latest\"}")))
				.isInstanceOf(PermanentJobException.class).hasMessageContaining("allow list");
		assertThatThrownBy(() -> webhook.execute(json("{\"url\": \"file:///etc/passwd\"}")))
				.isInstanceOf(PermanentJobException.class);
	}

	@Test
	void webhookRetriesServerErrorsButNotClientErrors() throws Exception {
		HttpServer server = HttpServer.create(new InetSocketAddress("localhost", 0), 0);
		server.createContext("/", exchange -> {
			exchange.sendResponseHeaders(Integer.parseInt(exchange.getRequestURI().getPath().substring(1)), -1);
			exchange.close();
		});
		server.start();
		try {
			WebhookCallExecutor webhook = webhook("localhost");
			String url = "http://localhost:" + server.getAddress().getPort() + "/";
			assertThat(webhook.execute(json("{\"url\": \"" + url + "200\"}"))).contains("200");
			assertThatThrownBy(() -> webhook.execute(json("{\"url\": \"" + url + "503\"}"))).isInstanceOf(IOException.class);
			assertThatThrownBy(() -> webhook.execute(json("{\"url\": \"" + url + "404\"}"))).isInstanceOf(PermanentJobException.class);
		} finally {
			server.stop(0);
		}
	}

	@Test
	void retryDelayDoublesUpToTheMaximum() {
		WorkerProperties properties = properties(Set.of());
		assertThat(properties.retryDelay(1)).isEqualTo(Duration.ofSeconds(5));
		assertThat(properties.retryDelay(3)).isEqualTo(Duration.ofSeconds(20));
		assertThat(properties.retryDelay(50)).isEqualTo(Duration.ofMinutes(5));
	}

	private WebhookCallExecutor webhook(String host) {
		return new WebhookCallExecutor(properties(Set.of(host)));
	}

	private WorkerProperties properties(Set<String> hosts) {
		return new WorkerProperties(Duration.ofMinutes(5), Duration.ofSeconds(5), Duration.ofMinutes(5), "a@b.c", hosts);
	}

	private JsonNode json(String text) {
		return mapper.readTree(text);
	}
}
