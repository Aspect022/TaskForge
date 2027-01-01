import { describe, expect, it } from "vitest";
import { Engine } from "./engine";
import { runJob } from "./executors";

const rows = { rows: [{ city: "Pune", orders: 3 }] };

function engine() {
  let id = 0;
  return new Engine(() => 0.5, () => `job-${++id}`);
}

function until(sim: Engine, done: () => boolean, limit = 60_000) {
  for (let time = 0; time < limit && !done(); time += 100) sim.step(100);
  expect(done()).toBe(true);
}

describe("Engine", () => {
  it("runs a job from submission to result", () => {
    const sim = engine();
    const job = sim.submit("DATA_EXPORT", "HIGH", rows);
    until(sim, () => job.status === "COMPLETED");
    expect(job).toMatchObject({ attempt: 1, output: "city,orders\r\nPune,3\r\n" });
  });

  it("keeps jobs in the outbox while Kafka is down", () => {
    const sim = engine();
    sim.setKafka(false);
    const job = sim.submit("DATA_EXPORT", "NORMAL", rows);
    sim.step(5_000);
    expect(sim.outbox).toHaveLength(1);
    expect(job.status).toBe("QUEUED");
    sim.setKafka(true);
    until(sim, () => job.status === "COMPLETED");
  });

  it("runs a duplicated message once", () => {
    const sim = engine();
    const job = sim.submit("DATA_EXPORT", "HIGH", rows, { duplicate: true });
    until(sim, () => job.status === "COMPLETED");
    sim.step(5_000);
    expect(job.attempt).toBe(1);
    expect(sim.topics.high).toHaveLength(0);
    expect(sim.log.some((line) => line.text.includes("already claimed"))).toBe(true);
  });

  it("retries, then gives up after three retries", () => {
    const sim = engine();
    const flaky = sim.submit("DATA_EXPORT", "HIGH", rows, { failures: 2 });
    const broken = sim.submit("DATA_EXPORT", "LOW", rows, { failures: 99 });
    until(sim, () => flaky.status === "COMPLETED" && broken.status === "FAILED" && sim.deadLetters.length > 0);
    expect(flaky.attempt).toBe(3);
    expect(broken.attempt).toBe(4);
    expect(sim.deadLetters).toEqual([broken.id]);
  });

  it("does not retry a bad payload", () => {
    const sim = engine();
    const job = sim.submit("DATA_EXPORT", "HIGH", {});
    until(sim, () => job.status === "FAILED");
    expect(job.attempt).toBe(1);
  });

  it("recovers jobs from a crashed worker", () => {
    const sim = engine();
    const job = sim.submit("DATA_EXPORT", "HIGH", rows);
    until(sim, () => job.status === "PROCESSING");
    expect(sim.crash(sim.slots.find((slot) => slot.jobId)!.worker)).toBe(1);
    sim.step(1_000);
    expect(job.status).toBe("PROCESSING");
    until(sim, () => job.status === "COMPLETED");
    expect(job.attempt).toBe(2);
  });

  it("never lets a cancelled job complete", () => {
    const sim = engine();
    const job = sim.submit("DATA_EXPORT", "HIGH", rows);
    until(sim, () => job.status === "PROCESSING");
    expect(sim.cancel(job.id)).toBe(true);
    sim.step(5_000);
    expect(job.status).toBe("CANCELLED");
    expect(sim.slots.every((slot) => !slot.busy)).toBe(true);
    expect(sim.cancel(job.id)).toBe(false);
  });

  it("finishes every job through repeated crashes and outages", () => {
    const sim = engine();
    const jobs = Array.from({ length: 30 }, (_, i) => sim.submit("DATA_EXPORT", (["HIGH", "NORMAL", "LOW"] as const)[i % 3], rows));
    sim.step(3_000);
    sim.crash("A");
    sim.step(2_000);
    sim.setKafka(false);
    sim.crash("B");
    sim.step(4_000);
    sim.setKafka(true);
    until(sim, () => jobs.every((job) => job.status === "COMPLETED"), 200_000);
  });
});

describe("runJob", () => {
  it("matches the backend's CSV and report rules", () => {
    expect(runJob("DATA_EXPORT", { rows: [{ name: "Rao, A", n: -5 }, { name: "=1+1", extra: 'say "hi"' }] }))
      .toBe('name,n,extra\r\n"Rao, A",-5,\r\n\'=1+1,,"say ""hi"""\r\n');
    expect(runJob("REPORT_GENERATION", { title: "Sales", rows: [{ amount: 10 }, { amount: 20.5 }] }))
      .toContain("| amount | 2 | 30.5 | 15.25 | 10 | 20.5 |");
  });
});
