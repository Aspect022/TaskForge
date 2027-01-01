package com.taskforge.workerservice.executor;

import java.util.Set;
import java.util.stream.Collectors;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;

/** Turns {"rows": [{...}, ...]} into CSV. */
@Component
public class DataExportExecutor implements JobExecutor {

	@Override
	public String jobType() {
		return "DATA_EXPORT";
	}

	@Override
	public String execute(JsonNode payload) {
		JsonNode rows = Payloads.requireRows(payload);
		Set<String> columns = Payloads.columns(rows);
		StringBuilder csv = new StringBuilder(
				columns.stream().map(name -> escape(name, false)).collect(Collectors.joining(","))).append("\r\n");
		for (JsonNode row : rows) {
			csv.append(columns.stream()
					.map(name -> escape(Payloads.text(row.path(name)), row.path(name).isNumber()))
					.collect(Collectors.joining(","))).append("\r\n");
		}
		return csv.toString();
	}

	private static String escape(String value, boolean number) {
		// Spreadsheets run cells that start with these characters as formulas.
		if (!number && !value.isEmpty() && "=+-@\t\r".indexOf(value.charAt(0)) >= 0) {
			value = "'" + value;
		}
		if (value.contains(",") || value.contains("\"") || value.contains("\n") || value.contains("\r")) {
			return "\"" + value.replace("\"", "\"\"") + "\"";
		}
		return value;
	}
}
