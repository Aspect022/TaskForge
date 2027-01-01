import type { JobType } from "../types";

/** The same rules as worker-service's executors, so the demo gives the results the real system would. */
export class PermanentError extends Error {}

type Row = Record<string, unknown>;

function rowsOf(payload: unknown): Row[] {
  const rows = (payload as { rows?: unknown } | null)?.rows;
  if (!Array.isArray(rows) || rows.length === 0) throw new PermanentError('Payload needs a non-empty "rows" array');
  if (rows.some((row) => typeof row !== "object" || row === null || Array.isArray(row))) {
    throw new PermanentError('Every entry in "rows" must be an object');
  }
  return rows as Row[];
}

function textOf(payload: unknown, field: string): string {
  const value = (payload as Row | null)?.[field];
  if (typeof value !== "string" || !value.trim()) throw new PermanentError(`Payload needs a non-empty "${field}" string`);
  return value;
}

const columnsOf = (rows: Row[]) => [...new Set(rows.flatMap((row) => Object.keys(row)))];

function csvCell(value: unknown): string {
  if (value === null || value === undefined) return "";
  let text = typeof value === "object" ? JSON.stringify(value) : String(value);
  if (typeof value !== "number" && /^[=+\-@\t\r]/.test(text)) text = `'${text}`;
  return /[",\n\r]/.test(text) ? `"${text.replaceAll('"', '""')}"` : text;
}

const round = (value: number) => String(Number(value.toPrecision(7)));

export function runJob(type: JobType, payload: unknown): string {
  switch (type) {
    case "DATA_EXPORT": {
      const rows = rowsOf(payload);
      const columns = columnsOf(rows);
      return [columns.map(csvCell), ...rows.map((row) => columns.map((name) => csvCell(row[name])))]
        .map((line) => `${line.join(",")}\r\n`).join("");
    }
    case "REPORT_GENERATION": {
      const title = textOf(payload, "title");
      const rows = rowsOf(payload);
      const lines = columnsOf(rows).flatMap((name) => {
        const values = rows.map((row) => row[name]).filter((value) => typeof value === "number");
        if (!values.length) return [];
        const total = values.reduce((sum, value) => sum + value, 0);
        const cells = [total, total / values.length, Math.min(...values), Math.max(...values)].map(round);
        return [`| ${name} | ${values.length} | ${cells.join(" | ")} |`];
      });
      return [`# ${title}`, "", `Rows: ${rows.length}`, "", "| Column | Count | Total | Average | Min | Max |",
        "|---|---:|---:|---:|---:|---:|", ...lines, ""].join("\n");
    }
    case "EMAIL_DISPATCH":
      ["to", "subject", "body"].forEach((field) => textOf(payload, field));
      return "Email accepted by the mail server";
    case "WEBHOOK_CALL":
      textOf(payload, "url");
      throw new PermanentError("Webhook host is not on the allow list");
    default:
      throw new PermanentError(`This worker does not support ${type} jobs`);
  }
}
