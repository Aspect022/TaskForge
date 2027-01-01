package com.taskforge.workerservice.executor;

import com.taskforge.workerservice.job.PermanentJobException;
import java.util.LinkedHashSet;
import java.util.Set;
import tools.jackson.databind.JsonNode;

final class Payloads {

	private Payloads() {
	}

	static String requireText(JsonNode payload, String field) {
		JsonNode value = payload.path(field);
		if (!value.isString() || value.asString().isBlank()) {
			throw new PermanentJobException("Payload needs a non-empty \"" + field + "\" string");
		}
		return value.asString();
	}

	static JsonNode requireRows(JsonNode payload) {
		JsonNode rows = payload.path("rows");
		if (!rows.isArray() || rows.isEmpty()) {
			throw new PermanentJobException("Payload needs a non-empty \"rows\" array");
		}
		for (JsonNode row : rows) {
			if (!row.isObject()) {
				throw new PermanentJobException("Every entry in \"rows\" must be an object");
			}
		}
		return rows;
	}

	/** Every column used by any row, in the order it first appears. */
	static Set<String> columns(JsonNode rows) {
		Set<String> columns = new LinkedHashSet<>();
		for (JsonNode row : rows) {
			columns.addAll(row.propertyNames());
		}
		return columns;
	}

	static String text(JsonNode value) {
		if (value.isMissingNode() || value.isNull()) {
			return "";
		}
		return value.isValueNode() ? value.asString() : value.toString();
	}
}
