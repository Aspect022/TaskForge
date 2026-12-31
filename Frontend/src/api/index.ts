import type { JobDetail, JobEvent, JobSummary, JobType, Priority } from "../types";
import { demoApi } from "./demo";
import { liveApi } from "./live";

export interface Api {
  demo: boolean;
  signedIn(): boolean;
  signIn(email: string, password: string): Promise<void>;
  register(email: string, password: string): Promise<void>;
  signOut(): Promise<void>;
  list(): Promise<JobSummary[]>;
  get(jobId: string): Promise<JobDetail>;
  submit(type: JobType, priority: Priority, payload: unknown): Promise<string>;
  cancel(jobId: string): Promise<void>;
  /** Calls back on every status change. onState reports whether live updates are connected. */
  subscribe(onEvent: (event: JobEvent) => void, onState: (connected: boolean) => void): () => void;
}

export const api: Api = import.meta.env.VITE_API_MODE === "live" ? liveApi : demoApi;
