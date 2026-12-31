import { useCallback, useEffect, useState, type FormEvent } from "react";
import { api } from "../api";
import { engine } from "../sim/useEngine";
import type { JobDetail, JobSummary, JobType, Priority, Status } from "../types";
import { JOB_TYPES } from "./samples";

const STATUS: Record<Status, string> = {
  PENDING: "Pending", QUEUED: "Queued", PROCESSING: "Running", COMPLETED: "Completed", FAILED: "Failed", CANCELLED: "Cancelled",
};
const FILTERS: Record<string, Status[]> = {
  All: Object.keys(STATUS) as Status[], Active: ["PENDING", "QUEUED", "PROCESSING"], Completed: ["COMPLETED"], Failed: ["FAILED"], Cancelled: ["CANCELLED"],
};
const active = (status: Status) => FILTERS.Active.includes(status);
const clock = (iso: string) => new Date(iso).toLocaleTimeString([], { hour: "2-digit", minute: "2-digit", second: "2-digit" });
const messageOf = (error: unknown) => (error instanceof Error ? error.message : "Something went wrong. Try again.");

export function Console() {
  const [signedIn, setSignedIn] = useState(api.signedIn);
  return (
    <main className="console band">
      {api.demo && <DemoClock />}
      {signedIn ? <Jobs onSignOut={() => setSignedIn(false)} /> : <SignIn onDone={() => setSignedIn(true)} />}
    </main>
  );
}

/** Runs the simulation while the console is open. A timer, because hidden tabs get no animation frames. */
function DemoClock() {
  useEffect(() => {
    let last = performance.now();
    const timer = setInterval(() => {
      const now = performance.now();
      engine.step(now - last);
      last = now;
    }, 100);
    return () => clearInterval(timer);
  }, []);
  return null;
}

function SignIn({ onDone }: { onDone: () => void }) {
  const [creating, setCreating] = useState(false);
  const [error, setError] = useState("");
  const [busy, setBusy] = useState(false);

  async function submit(event: FormEvent<HTMLFormElement>) {
    event.preventDefault();
    const form = new FormData(event.currentTarget);
    setBusy(true);
    setError("");
    try {
      await (creating ? api.register : api.signIn)(String(form.get("email")), String(form.get("password")));
      onDone();
    } catch (problem) {
      setError(messageOf(problem));
      setBusy(false);
    }
  }

  return (
    <form className="signin panel" onSubmit={submit}>
      <h1>{creating ? "Create an account" : "Sign in"}</h1>
      <label htmlFor="email">Email</label>
      <input id="email" name="email" type="email" autoComplete="email" required />
      <label htmlFor="password">Password</label>
      <input id="password" name="password" type="password" minLength={creating ? 8 : 1} maxLength={72} required
        autoComplete={creating ? "new-password" : "current-password"} aria-describedby={creating ? "password-help" : undefined} />
      {creating && <p id="password-help" className="muted">At least 8 characters.</p>}
      {error && <p role="alert" className="error">{error}</p>}
      <button className="button hot" disabled={busy}>{creating ? "Create account" : "Sign in"}</button>
      <button type="button" className="textual" onClick={() => { setCreating(!creating); setError(""); }}>
        {creating ? "I already have an account" : "Create an account"}
      </button>
    </form>
  );
}

function Jobs({ onSignOut }: { onSignOut: () => void }) {
  const [jobs, setJobs] = useState<JobSummary[] | null>(null);
  const [selected, setSelected] = useState<string | null>(null);
  const [detail, setDetail] = useState<JobDetail | null>(null);
  const [filter, setFilter] = useState("All");
  const [connected, setConnected] = useState(true);
  const [error, setError] = useState("");

  const guard = useCallback(async (work: () => Promise<void>) => {
    try {
      await work();
      setError("");
    } catch (problem) {
      if (api.signedIn()) setError(messageOf(problem));
      else onSignOut();
    }
  }, [onSignOut]);

  const reload = useCallback(() => guard(async () => setJobs(await api.list())), [guard]);

  useEffect(() => {
    void reload();
    let wasConnected = true;
    return api.subscribe(
      ({ jobId, status }) => setJobs((current) => current?.map((job) => (job.jobId === jobId ? { ...job, status } : job)) ?? null),
      (now) => {
        // Updates sent while disconnected are gone, so read the list again.
        if (now && !wasConnected) void reload();
        wasConnected = now;
        setConnected(now);
      },
    );
  }, [reload]);

  const selectedStatus = jobs?.find((job) => job.jobId === selected)?.status;
  useEffect(() => {
    if (!selected) return setDetail(null);
    let current = true;
    void guard(async () => {
      const next = await api.get(selected);
      if (!current) return;
      setDetail(next);
      // Covers an update that arrived before the job was in the list.
      setJobs((list) => list?.map((job) => (job.jobId === selected ? { ...job, status: next.status } : job)) ?? null);
    });
    return () => { current = false; };
  }, [selected, selectedStatus, guard]);

  const submit = (type: JobType, priority: Priority, payload: unknown) => guard(async () => {
    const jobId = await api.submit(type, priority, payload);
    setJobs((current) => [{ jobId, jobType: type, priority, status: "QUEUED", createdAt: new Date().toISOString() }, ...(current ?? [])]);
    setFilter("All");
    setSelected(jobId);
  });

  const cancel = (jobId: string) => guard(async () => {
    await api.cancel(jobId);
    setJobs((current) => current?.map((job) => (job.jobId === jobId ? { ...job, status: "CANCELLED" } : job)) ?? null);
  });

  const shown = jobs?.filter((job) => FILTERS[filter].includes(job.status)) ?? [];

  return (
    <>
      <div className="heading">
        <h1>Jobs</h1>
        {api.demo
          ? <p className="muted">Demo: jobs run in this page and nothing is sent. They also appear in the diagram.</p>
          : <p className="muted">{connected ? "Live updates are on" : "Reconnecting to live updates…"}{" "}
            <button className="textual" onClick={() => void api.signOut().then(onSignOut)}>Sign out</button></p>}
      </div>
      {error && <p role="alert" className="error">{error}</p>}
      <div className="workbench">
        <NewJob onSubmit={submit} />
        <section className="panel list" aria-label="Your jobs">
          <div className="filters" role="group" aria-label="Filter by status">
            {Object.keys(FILTERS).map((name) => (
              <button key={name} aria-pressed={filter === name} onClick={() => setFilter(name)}>
                {name} <span>{jobs?.filter((job) => FILTERS[name].includes(job.status)).length ?? 0}</span>
              </button>
            ))}
          </div>
          {jobs === null ? <p className="empty">Loading your jobs…</p>
            : shown.length === 0 ? <p className="empty">{filter === "All" ? "No jobs yet. Submit the sample to see one run." : `No ${filter.toLowerCase()} jobs.`}</p>
              : <ul>{shown.map((job) => (
                <li key={job.jobId}>
                  <button className="job" aria-expanded={selected === job.jobId} onClick={() => setSelected(selected === job.jobId ? null : job.jobId)}>
                    <Badge status={job.status} />
                    <span className="what">{JOB_TYPES[job.jobType].label}<small>{job.priority.toLowerCase()} priority</small></span>
                    <span className="when">{clock(job.createdAt)}</span>
                  </button>
                  {selected === job.jobId && detail?.jobId === job.jobId && <Detail job={detail} status={job.status} onCancel={() => cancel(job.jobId)} />}
                </li>
              ))}</ul>}
        </section>
      </div>
    </>
  );
}

const Badge = ({ status }: { status: Status }) => <span className={`badge ${status.toLowerCase()}`}>{STATUS[status]}</span>;

function NewJob({ onSubmit }: { onSubmit: (type: JobType, priority: Priority, payload: unknown) => Promise<void> }) {
  const [type, setType] = useState<JobType>("DATA_EXPORT");
  const [priority, setPriority] = useState<Priority>("NORMAL");
  const [payload, setPayload] = useState(() => JSON.stringify(JOB_TYPES.DATA_EXPORT.sample, null, 2));
  const [error, setError] = useState("");
  const [busy, setBusy] = useState(false);

  async function submit(event: FormEvent) {
    event.preventDefault();
    let parsed: unknown;
    try {
      parsed = JSON.parse(payload);
    } catch (problem) {
      setError(`The payload isn't valid JSON: ${messageOf(problem)}`);
      return;
    }
    setError("");
    setBusy(true);
    await onSubmit(type, priority, parsed);
    setBusy(false);
  }

  return (
    <form className="panel new" onSubmit={submit}>
      <h2>New job</h2>
      <label htmlFor="type">Type</label>
      <select id="type" value={type} aria-describedby="type-help" onChange={(event) => {
        const next = event.target.value as JobType;
        setType(next);
        setPayload(JSON.stringify(JOB_TYPES[next].sample, null, 2));
        setError("");
      }}>
        {Object.entries(JOB_TYPES).map(([value, { label }]) => <option key={value} value={value}>{label}</option>)}
      </select>
      <p id="type-help" className="muted">{JOB_TYPES[type].about}</p>
      <fieldset>
        <legend>Priority</legend>
        {(["HIGH", "NORMAL", "LOW"] as const).map((value) => (
          <label key={value}><input type="radio" name="priority" checked={priority === value} onChange={() => setPriority(value)} />{value[0] + value.slice(1).toLowerCase()}</label>
        ))}
      </fieldset>
      <label htmlFor="payload">Payload (JSON)</label>
      <textarea id="payload" value={payload} spellCheck={false} rows={11} onChange={(event) => setPayload(event.target.value)}
        aria-invalid={error ? true : undefined} aria-describedby={error ? "payload-error" : undefined} />
      {error && <p id="payload-error" role="alert" className="error">{error}</p>}
      <button className="button hot" disabled={busy}>Submit job</button>
    </form>
  );
}

const asText = (value: unknown) => (typeof value === "string" ? value : JSON.stringify(value, null, 2));

function Detail({ job, status, onCancel }: { job: JobDetail; status: Status; onCancel: () => void }) {
  const output = job.result?.output == null ? null : asText(job.result.output);
  return (
    <div className="detail">
      <dl>
        <div><dt>Attempts</dt><dd>{job.attemptCount} of {job.maxRetries + 1}</dd></div>
        <div><dt>Started</dt><dd>{job.startedAt ? clock(job.startedAt) : "Not yet"}</dd></div>
        <div><dt>Finished</dt><dd>{job.completedAt ? clock(job.completedAt) : "Not yet"}</dd></div>
        <div><dt>Took</dt><dd>{job.result?.durationMs != null ? `${(job.result.durationMs / 1000).toFixed(2)} s` : "–"}</dd></div>
      </dl>
      {job.result?.errorDetail != null && <p className="error">{asText(job.result.errorDetail)}</p>}
      {output !== null && (
        <>
          <h3>Result</h3>
          <pre><code>{output}</code></pre>
          {job.jobType === "DATA_EXPORT" && (
            <a className="button" download={`export-${job.jobId.slice(0, 8)}.csv`} href={`data:text/csv;charset=utf-8,${encodeURIComponent(output)}`}>Download CSV</a>
          )}
        </>
      )}
      <details><summary>Payload</summary><pre><code>{JSON.stringify(job.payload, null, 2)}</code></pre></details>
      <p className="muted id">{job.jobId}</p>
      {active(status) && <button className="button" onClick={onCancel}>Cancel job</button>}
    </div>
  );
}
