import type { JobType } from "../types";

export const JOB_TYPES: Record<JobType, { label: string; about: string; sample: unknown }> = {
  DATA_EXPORT: {
    label: "Data export", about: "Turns rows into a CSV file.",
    sample: { rows: [{ city: "Pune", orders: 128, revenue: 45210 }, { city: "Bengaluru", orders: 312, revenue: 118400 }, { city: "Delhi", orders: 207, revenue: 80950.5 }] },
  },
  REPORT_GENERATION: {
    label: "Report", about: "Totals and averages every numeric column.",
    sample: { title: "Orders by city", rows: [{ city: "Pune", orders: 128 }, { city: "Bengaluru", orders: 312 }, { city: "Delhi", orders: 207 }] },
  },
  EMAIL_DISPATCH: {
    label: "Email", about: "Sends a plain-text email. The local setup catches it at localhost:8025.",
    sample: { to: "friend@example.com", subject: "Your export is ready", body: "It finished in the background." },
  },
  WEBHOOK_CALL: {
    label: "Webhook", about: "Calls a URL. Only allowed hosts work, so this sample is refused.",
    sample: { url: "https://example.com/hook", body: { event: "job.done" } },
  },
  IMAGE_PROCESSING: { label: "Image processing", about: "No worker supports this yet, so it fails without retrying.", sample: { image: "photo.png" } },
  CUSTOM_SCRIPT: { label: "Custom script", about: "No worker supports this yet, so it fails without retrying.", sample: { script: "echo hello" } },
};
