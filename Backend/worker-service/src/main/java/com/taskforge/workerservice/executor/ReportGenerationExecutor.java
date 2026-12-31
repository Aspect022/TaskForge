package com.taskforge.workerservice.executor;

import java.math.BigDecimal;
import java.math.MathContext;
import java.util.ArrayList;
import java.util.List;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;

/** Summarises the numeric columns of {"title": "...", "rows": [{...}, ...]} as a Markdown table. */
@Component
public class ReportGenerationExecutor implements JobExecutor {

	@Override
	public String jobType() {
		return "REPORT_GENERATION";
	}

	@Override
	public String execute(JsonNode payload) {
		String title = Payloads.requireText(payload, "title");
		JsonNode rows = Payloads.requireRows(payload);
		StringBuilder report = new StringBuilder("# ").append(title.replaceAll("\\R", " ")).append("\n\n")
				.append("Rows: ").append(rows.size()).append("\n\n")
				.append("| Column | Count | Total | Average | Min | Max |\n|---|---:|---:|---:|---:|---:|\n");
		for (String column : Payloads.columns(rows)) {
			List<BigDecimal> values = new ArrayList<>();
			for (JsonNode row : rows) {
				if (row.path(column).isNumber()) {
					values.add(row.path(column).decimalValue());
				}
			}
			if (!values.isEmpty()) {
				BigDecimal total = values.stream().reduce(BigDecimal.ZERO, BigDecimal::add);
				BigDecimal average = total.divide(BigDecimal.valueOf(values.size()), MathContext.DECIMAL32);
				report.append("| ").append(column.replace("|", "\\|")).append(" | ").append(values.size())
						.append(" | ").append(plain(total)).append(" | ").append(plain(average))
						.append(" | ").append(plain(values.stream().min(BigDecimal::compareTo).orElseThrow()))
						.append(" | ").append(plain(values.stream().max(BigDecimal::compareTo).orElseThrow())).append(" |\n");
			}
		}
		return report.toString();
	}

	private static String plain(BigDecimal value) {
		return value.signum() == 0 ? "0" : value.stripTrailingZeros().toPlainString();
	}
}
