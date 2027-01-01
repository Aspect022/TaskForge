import type { JobType, Priority, Status } from "../types";
import { PermanentError, runJob } from "./executors";

/**
 * A small model of TaskForge that follows the backend's rules: outbox before Kafka, one consumer per
 * priority, claims guarded by status and attempt, retries through the outbox. Only the waiting times are
 * shorter. It has no timers of its own: call step() with the time that has passed.
 */

export type Lane = "high" | "normal" | "low";
export type NodeId = "client" | "gateway" | "jobs" | "outbox" | "live" | "dlq" | `topic-${Lane}` | `slot-${string}`;
export type Tone = "info" | "good" | "warn" | "bad";

export interface SimJob {
  id: string;
  type: JobType;
  priority: Priority;
  payload: unknown;
  status: Status;
  attempt: number;
  maxRetries: number;
  /** How many attempts fail before one works. */
  failures: number;
  createdAt: number;
  startedAt: number | null;
  completedAt: number | null;
  output: string | null;
  error: string | null;
}

export interface Token {
  id: number;
  jobId: string | null;
  kind: "job" | "event" | "rejected";
  path: NodeId[];
  start: number;
  duration: number;
}

export interface Slot {
  id: string;
  worker: string;
  lane: Lane;
  /** Set while a message is on its way or being worked on. */
  busy: boolean;
  jobId: string | null;
  attempt: number;
  startedAt: number;
  doneAt: number;
}

export interface LogLine {
  id: number;
  at: number;
  text: string;
  tone: Tone;
}

export interface SubmitOptions {
  failures?: number;
  duplicate?: boolean;
}

export const TIMES = { travel: 520, poll: 500, work: 2600, retryBase: 1600, recovery: 5200, restart: 4200 };
export const LANES: Lane[] = ["high", "normal", "low"];
export const WORKERS = ["A", "B"];
const MAX_JOBS = 200;
const MAX_LOG = 40;

const laneOf = (priority: Priority) => priority.toLowerCase() as Lane;
export const shortId = (id: string) => id.slice(0, 4);

export class Engine {
  now = 0;
  kafkaUp = true;
  jobs = new Map<string, SimJob>();
  outbox: { jobId: string; at: number; copies: number }[] = [];
  topics: Record<Lane, string[]> = { high: [], normal: [], low: [] };
  deadLetters: string[] = [];
  slots: Slot[] = WORKERS.flatMap((worker) => LANES.map((lane) => (
    { id: `${worker}-${lane}`, worker, lane, busy: false, jobId: null, attempt: 0, startedAt: 0, doneAt: 0 })));
  downUntil: Record<string, number> = Object.fromEntries(WORKERS.map((worker) => [worker, 0]));
  tokens: Token[] = [];
  log: LogLine[] = [];
  private arrivals = new Map<number, () => void>();
  private lost: { jobId: string; attempt: number; at: number }[] = [];
  private listeners = new Set<(jobId: string, status: Status) => void>();
  private nextPoll = 0;
  private sequence = 0;

  constructor(private readonly random: () => number = Math.random, private readonly newId: () => string = () => crypto.randomUUID()) {}

  onStatus(listener: (jobId: string, status: Status) => void): () => void {
    this.listeners.add(listener);
    return () => this.listeners.delete(listener);
  }

  submit(type: JobType, priority: Priority, payload: unknown, options: SubmitOptions = {}): SimJob {
    const job: SimJob = {
      id: this.newId(), type, priority, payload, status: "QUEUED", attempt: 0, maxRetries: 3,
      failures: options.failures ?? 0, createdAt: this.now, startedAt: null, completedAt: null, output: null, error: null,
    };
    this.jobs.set(job.id, job);
    this.forgetOldJobs();
    this.send(["client", "gateway", "jobs", "outbox"], job.id, "job", () => {
      this.outbox.push({ jobId: job.id, at: this.now, copies: options.duplicate ? 2 : 1 });
      this.say(`Job ${shortId(job.id)} saved together with its outbox row`, "info");
    });
    return job;
  }

  /** Requests over the limit are turned away at the gateway and never reach a service. */
  reject(): void {
    this.send(["client", "gateway"], null, "rejected", () => this.say("Gateway answered 429: over the rate limit", "warn"));
  }

  cancel(jobId: string): boolean {
    const job = this.jobs.get(jobId);
    if (!job || (job.status !== "QUEUED" && job.status !== "PROCESSING")) return false;
    const running = job.status === "PROCESSING";
    job.completedAt = this.now;
    this.setStatus(job, "CANCELLED");
    this.say(`Job ${shortId(jobId)} cancelled${running ? ": its worker stops within a second" : ""}`, "warn");
    for (const slot of this.slots) {
      if (slot.jobId === jobId) slot.doneAt = Math.min(slot.doneAt, this.now + 400);
    }
    return true;
  }

  setKafka(up: boolean): void {
    if (up === this.kafkaUp) return;
    this.kafkaUp = up;
    this.say(up ? "Kafka is back: the outbox publishes everything that waited" : "Kafka is down: new jobs wait safely in the outbox", up ? "good" : "bad");
  }

  isUp(worker: string): boolean {
    return this.now >= this.downUntil[worker];
  }

  /** Stops a worker without warning. Its jobs stay PROCESSING until the recovery check finds them. */
  crash(worker: string): number {
    if (!this.isUp(worker)) return 0;
    this.downUntil[worker] = this.now + TIMES.restart;
    let count = 0;
    for (const slot of this.slots.filter((candidate) => candidate.worker === worker)) {
      if (slot.jobId) {
        this.lost.push({ jobId: slot.jobId, attempt: slot.attempt, at: this.now + TIMES.recovery });
        slot.jobId = null;
        count++;
      }
      slot.busy = false;
    }
    this.say(`Worker ${worker} crashed${count ? ` with ${count} job${count > 1 ? "s" : ""} running` : ""}`, "bad");
    return count;
  }

  step(elapsed: number): void {
    // Small steps keep the order of events right after a slow frame.
    for (let left = Math.min(elapsed, 5_000); left > 0; left -= 50) this.tick(Math.min(left, 50));
  }

  private tick(elapsed: number): void {
    this.now += elapsed;
    const arrived = this.tokens.filter((token) => this.now >= token.start + token.duration);
    this.tokens = this.tokens.filter((token) => this.now < token.start + token.duration);
    for (const token of arrived) {
      const action = this.arrivals.get(token.id);
      this.arrivals.delete(token.id);
      action?.();
    }
    if (this.now >= this.nextPoll) {
      this.nextPoll = this.now + TIMES.poll;
      this.publishOutbox();
    }
    this.slots.forEach((slot) => this.runSlot(slot));
    this.recoverLostJobs();
  }

  private publishOutbox(): void {
    if (!this.kafkaUp) return;
    const due = this.outbox.filter((row) => row.at <= this.now);
    this.outbox = this.outbox.filter((row) => row.at > this.now);
    for (const { jobId, copies } of due) {
      const job = this.jobs.get(jobId);
      if (!job) continue;
      const lane = laneOf(job.priority);
      for (let copy = 0; copy < copies; copy++) {
        this.send(["outbox", `topic-${lane}`], jobId, "job", () => this.topics[lane].push(jobId), copy * 160);
      }
      if (copies > 1) this.say(`Job ${shortId(jobId)} was published twice`, "warn");
    }
  }

  private runSlot(slot: Slot): void {
    if (!this.isUp(slot.worker)) return;
    if (slot.jobId) {
      if (this.now >= slot.doneAt) this.finish(slot);
    } else if (!slot.busy && this.kafkaUp && this.topics[slot.lane].length) {
      const jobId = this.topics[slot.lane].shift()!;
      slot.busy = true;
      this.send([`topic-${slot.lane}`, `slot-${slot.id}`], jobId, "job", () => this.claim(slot, jobId));
    }
  }

  private claim(slot: Slot, jobId: string): void {
    if (!this.isUp(slot.worker)) {
      // The message was never acknowledged, so Kafka delivers it again.
      this.topics[slot.lane].unshift(jobId);
      return;
    }
    const job = this.jobs.get(jobId);
    if (!job || job.status !== "QUEUED") {
      slot.busy = false;
      if (job) this.say(`Worker ${slot.worker} skipped job ${shortId(jobId)}: ${job.status === "CANCELLED" ? "it was cancelled" : "already claimed"}`, "good");
      return;
    }
    job.attempt++;
    job.startedAt = this.now;
    Object.assign(slot, {
      jobId, attempt: job.attempt, startedAt: this.now, doneAt: this.now + TIMES.work * (0.75 + this.random() * 0.5),
    });
    this.setStatus(job, "PROCESSING");
    this.announce(slot, job);
  }

  private finish(slot: Slot): void {
    const job = this.jobs.get(slot.jobId!);
    const attempt = slot.attempt;
    slot.jobId = null;
    slot.busy = false;
    // The same guard as the SQL update: only the attempt that still owns the job may change it.
    if (!job || job.status !== "PROCESSING" || job.attempt !== attempt) return;
    try {
      if (attempt <= job.failures) throw new Error("The service it called timed out");
      job.output = runJob(job.type, job.payload);
      job.completedAt = this.now;
      job.error = null;
      this.setStatus(job, "COMPLETED");
      this.say(`Job ${shortId(job.id)} completed${attempt > 1 ? ` on attempt ${attempt}` : ""}`, "good");
    } catch (error) {
      this.fail(job, (error as Error).message, error instanceof PermanentError, `slot-${slot.id}`);
    }
    this.announce(slot, job);
  }

  private fail(job: SimJob, message: string, permanent: boolean, from: NodeId): void {
    job.error = message;
    if (!permanent && job.attempt <= job.maxRetries) {
      const delay = TIMES.retryBase * 2 ** (job.attempt - 1);
      this.setStatus(job, "QUEUED");
      this.send([from, "outbox"], job.id, "job", () => this.outbox.push({ jobId: job.id, at: this.now + delay, copies: 1 }));
      this.say(`Job ${shortId(job.id)} failed attempt ${job.attempt}. Next try waits ${5 * 2 ** (job.attempt - 1)} s (sped up here)`, "warn");
      return;
    }
    job.completedAt = this.now;
    this.setStatus(job, "FAILED");
    this.send([from, "dlq"], job.id, "job", () => { this.deadLetters = [job.id, ...this.deadLetters].slice(0, 50); });
    this.say(`Job ${shortId(job.id)} ${permanent ? "can't be fixed by retrying" : "ran out of retries"}: dead-letter topic`, "bad");
  }

  private recoverLostJobs(): void {
    const due = this.lost.filter((entry) => entry.at <= this.now);
    if (!due.length) return;
    this.lost = this.lost.filter((entry) => entry.at > this.now);
    for (const { jobId, attempt } of due) {
      const job = this.jobs.get(jobId);
      if (job?.status === "PROCESSING" && job.attempt === attempt) {
        this.say(`Recovery check found job ${shortId(jobId)} left behind by a crash`, "good");
        this.fail(job, "Worker stopped responding", false, "jobs");
      }
    }
  }

  private announce(slot: Slot, job: SimJob): void {
    this.send([`slot-${slot.id}`, "live", "client"], job.id, "event");
  }

  private setStatus(job: SimJob, status: Status): void {
    job.status = status;
    this.listeners.forEach((listener) => listener(job.id, status));
  }

  private send(path: NodeId[], jobId: string | null, kind: Token["kind"], arrive?: () => void, delay = 0): void {
    const id = ++this.sequence;
    this.tokens.push({ id, jobId, kind, path, start: this.now + delay, duration: TIMES.travel * (path.length - 1) });
    if (arrive) this.arrivals.set(id, arrive);
  }

  private say(text: string, tone: Tone): void {
    this.log = [{ id: ++this.sequence, at: this.now, text, tone }, ...this.log].slice(0, MAX_LOG);
  }

  private forgetOldJobs(): void {
    for (const [id, job] of this.jobs) {
      if (this.jobs.size <= MAX_JOBS) return;
      if (job.completedAt !== null) this.jobs.delete(id);
    }
  }
}
