import { useCallback, useRef, useState, type ReactNode } from "react";
import { REPO } from "../App";
import { WORKERS } from "../sim/engine";
import { engine, useEngine } from "../sim/useEngine";
import type { Priority } from "../types";
import { DECISIONS } from "./decisions";
import { Machine } from "./Machine";

const PRIORITIES: Priority[] = ["HIGH", "NORMAL", "LOW"];
const SAMPLE = { rows: [{ city: "Pune", orders: 3 }, { city: "Delhi", orders: 5 }] };
const anyPriority = () => PRIORITIES[Math.floor(Math.random() * 3)];
const send = (options?: { failures?: number; duplicate?: boolean }) => engine.submit("DATA_EXPORT", anyPriority(), SAMPLE, options);

const SERVICES = [
  ["API gateway", "Checks tokens, limits requests, routes traffic", "Spring Cloud Gateway, Redis"],
  ["Auth service", "Accounts, signed tokens, refresh and logout", "Spring Security, PostgreSQL, Redis"],
  ["Job service", "Job API, state machine, outbox publisher", "Spring MVC, PostgreSQL, Kafka"],
  ["Worker service", "Runs jobs, retries, recovers from crashes", "Virtual threads, Kafka, PostgreSQL"],
  ["WebSocket service", "Pushes status changes to the job's owner", "STOMP, Kafka, Redis"],
];

export function HowItWorks({ consoleLink }: { consoleLink: (label: string) => ReactNode }) {
  const [traffic, setTraffic] = useState(true);
  const [open, setOpen] = useState(0);
  const [still] = useState(() => matchMedia("(prefers-reduced-motion: reduce)").matches);
  const nextJob = useRef(0);

  const keepBusy = useCallback(() => {
    if (!traffic || engine.now < nextJob.current) return;
    nextJob.current = engine.now + 1_500 + Math.random() * 900;
    if (engine.outbox.length < 5) send();
  }, [traffic]);
  const sim = useEngine(keepBusy);
  const decision = DECISIONS[open];

  return (
    <main>
      <section className="stage band">
        <div className="intro">
          <h1>Break it. The jobs still finish.</h1>
          <p>TaskForge runs slow work in the background across five services. Crash a worker or take Kafka down, and follow what happens to each job.</p>
        </div>

        <div className="controls">
          <div role="group" aria-label="Send jobs">
            <button className="button hot" onClick={() => send()}>Send a job</button>
            <button className="button" onClick={() => send({ failures: 2 })}>One that fails twice</button>
            <button className="button" onClick={() => send({ duplicate: true })}>One delivered twice</button>
            <button className="button" onClick={() => {
              for (let i = 0; i < 12; i++) i < 10 ? send() : sim.reject();
            }}>12 at once</button>
          </div>
          <div role="group" aria-label="Break things">
            {WORKERS.map((worker) => (
              <button key={worker} className="button danger" disabled={!sim.isUp(worker)} onClick={() => sim.crash(worker)}>Crash worker {worker}</button>
            ))}
            <button className="button danger" onClick={() => sim.setKafka(!sim.kafkaUp)}>{sim.kafkaUp ? "Take Kafka down" : "Bring Kafka back"}</button>
          </div>
        </div>

        <div className="scroll"><Machine sim={sim} still={still} /></div>

        <div className="log">
          <ol aria-label="What just happened">
            {sim.log.slice(0, 6).map((line) => <li key={line.id} className={line.tone}>{line.text}</li>)}
          </ol>
          <div className="aside">
            <label className="switch">
              <input type="checkbox" id="traffic" checked={traffic} onChange={(event) => setTraffic(event.target.checked)} /> Keep sending jobs
            </label>
            <p>This is a simulation with the backend's rules and shorter waits.</p>
          </div>
        </div>
      </section>

      <section className="band">
        <h2>Six questions the design had to answer</h2>
        <div className="decisions">
          <div className="questions" role="tablist" aria-orientation="vertical" aria-label="Design questions">
            {DECISIONS.map((item, i) => (
              <button key={item.question} role="tab" id={`q${i}`} aria-selected={i === open} aria-controls="answer" onClick={() => setOpen(i)}>{item.question}</button>
            ))}
          </div>
          <div className="answer" id="answer" role="tabpanel" aria-labelledby={`q${open}`}>
            <p>{decision.answer}</p>
            <pre><code>{decision.code}</code></pre>
            <a href={`${REPO}/blob/main/${decision.file}`}>Open {decision.file.split("/").at(-1)}</a>
          </div>
        </div>
      </section>

      <section className="band tint">
        <h2>Five services, one job each</h2>
        <div className="services">
          {SERVICES.map(([name, role, stack]) => (
            <div key={name}><h3>{name}</h3><p>{role}</p><p className="muted">{stack}</p></div>
          ))}
        </div>
      </section>

      <section className="band run">
        <div>
          <h2>Run the real thing</h2>
          <p>You need Docker. The last line sends real jobs through every service and checks the results.</p>
          {consoleLink("Try the console first")}
        </div>
        <pre><code>{`git clone ${REPO}.git\ncd TaskForge\ndocker compose up -d --build --wait\nbash scripts/smoke-test.sh`}</code></pre>
      </section>
    </main>
  );
}
