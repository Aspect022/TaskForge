export type JobType =
  | "DATA_EXPORT" | "REPORT_GENERATION" | "EMAIL_DISPATCH" | "WEBHOOK_CALL" | "IMAGE_PROCESSING" | "CUSTOM_SCRIPT";
export type Priority = "HIGH" | "NORMAL" | "LOW";
export type Status = "QUEUED" | "PROCESSING" | "COMPLETED" | "FAILED" | "CANCELLED" | "PENDING";

export interface JobSummary {
  jobId: string;
  jobType: JobType;
  priority: Priority;
  status: Status;
  createdAt: string;
}

export interface JobDetail extends JobSummary {
  payload: unknown;
  attemptCount: number;
  maxRetries: number;
  result: { output: unknown; errorDetail: unknown; durationMs: number | null } | null;
  startedAt: string | null;
  completedAt: string | null;
}

export interface JobEvent {
  jobId: string;
  status: Status;
}
