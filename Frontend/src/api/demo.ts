import { engine } from "../sim/useEngine";
import type { SimJob } from "../sim/engine";
import type { JobDetail, JobSummary } from "../types";
import type { Api } from "./index";

/** The console's API, answered by the simulation. */
const openedAt = Date.now() - performance.now();
const pageStart = performance.now();
const time = (at: number) => new Date(openedAt + pageStart + at).toISOString();

const summary = (job: SimJob): JobSummary => (
  { jobId: job.id, jobType: job.type, priority: job.priority, status: job.status, createdAt: time(job.createdAt) });

export const demoApi: Api = {
  demo: true,
  signedIn: () => true,
  signIn: async () => {},
  register: async () => {},
  signOut: async () => {},
  list: async () => [...engine.jobs.values()].reverse().map(summary),
  get: async (jobId): Promise<JobDetail> => {
    const job = engine.jobs.get(jobId);
    if (!job) throw new Error("This job is no longer in the demo");
    const finished = job.status === "COMPLETED" || job.status === "FAILED";
    return {
      ...summary(job),
      payload: job.payload,
      attemptCount: job.attempt,
      maxRetries: job.maxRetries,
      startedAt: job.startedAt === null ? null : time(job.startedAt),
      completedAt: job.completedAt === null ? null : time(job.completedAt),
      result: finished
        ? { output: job.output, errorDetail: job.error, durationMs: Math.round(job.completedAt! - job.startedAt!) }
        : null,
    };
  },
  submit: async (type, priority, payload) => engine.submit(type, priority, payload).id,
  cancel: async (jobId) => {
    if (!engine.cancel(jobId)) throw new Error("This job has already finished");
  },
  subscribe: (onEvent, onState) => {
    onState(true);
    return engine.onStatus((jobId, status) => onEvent({ jobId, status }));
  },
};
