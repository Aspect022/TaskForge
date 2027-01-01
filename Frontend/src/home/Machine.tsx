import { LANES, shortId, WORKERS, type Engine, type Lane, type NodeId, type Token } from "../sim/engine";

type Point = [number, number];

const LANE_Y: Record<Lane, number> = { high: 160, normal: 300, low: 440 };
const WORKER_Y: Record<string, number> = { A: 84, B: 324 };
const slotY = (worker: string, lane: Lane) => WORKER_Y[worker] + 62 + LANES.indexOf(lane) * 46;

const PORTS: Record<string, { in: Point; out: Point }> = {
  client: { in: [66, 300], out: [66, 300] },
  gateway: { in: [150, 300], out: [226, 300] },
  jobs: { in: [282, 300], out: [368, 300] },
  outbox: { in: [424, 300], out: [530, 300] },
  live: { in: [520, 556], out: [390, 556] },
  dlq: { in: [1092, 300], out: [1092, 300] },
};
for (const lane of LANES) PORTS[`topic-${lane}`] = { in: [620, LANE_Y[lane]], out: [790, LANE_Y[lane]] };
for (const worker of WORKERS) {
  for (const lane of LANES) PORTS[`slot-${worker}-${lane}`] = { in: [858, slotY(worker, lane)], out: [1030, slotY(worker, lane)] };
}

/** A curve between two parts of the diagram: start, control point, end. */
function curve(from: NodeId, to: NodeId): [Point, Point, Point] {
  const a = PORTS[from].out;
  const b = PORTS[to].in;
  if (to === "outbox" && from.startsWith("slot")) return [[PORTS[from].in[0], a[1]], [700, -70], [477, 236]];
  if (to === "live") return [[PORTS[from].in[0], a[1]], [800, 575], b];
  if (from === "live") return [a, [66, 556], [66, 336]];
  if (to === "dlq" && from === "jobs") return [a, [760, -120], b];
  return [a, [(a[0] + b[0]) / 2, (a[1] + b[1]) / 2], b];
}

const draw = ([a, c, b]: [Point, Point, Point]) => `M${a} Q${c} ${b}`;

function position(token: Token, now: number, still: boolean): Point {
  const legs = token.path.length - 1;
  const progress = still ? legs : Math.max(0, Math.min(1, (now - token.start) / token.duration)) * legs;
  const leg = Math.min(Math.floor(progress), legs - 1);
  const [a, c, b] = curve(token.path[leg], token.path[leg + 1]);
  const linear = progress - leg;
  const t = linear * linear * (3 - 2 * linear);
  const mix = (axis: 0 | 1) => (1 - t) ** 2 * a[axis] + 2 * (1 - t) * t * c[axis] + t ** 2 * b[axis];
  return [mix(0), mix(1)];
}

const WIRES: [NodeId, NodeId][] = [
  ["client", "gateway"], ["gateway", "jobs"], ["jobs", "outbox"], ["live", "client"],
  ...LANES.flatMap((lane): [NodeId, NodeId][] => [
    ["outbox", `topic-${lane}`], [`topic-${lane}`, `slot-A-${lane}`], [`topic-${lane}`, `slot-B-${lane}`],
  ]),
];

export function Machine({ sim, still }: { sim: Engine; still: boolean }) {
  return (
    <svg className="machine" viewBox="0 0 1200 610" role="img"
      aria-label="Jobs moving from the client through the gateway, job service, outbox and Kafka to the workers. The log below describes each step.">
      {WIRES.map(([from, to]) => <path key={from + to} className="wire" d={draw(curve(from, to))} />)}
      <path className="wire dashed" d="M944 84 C920 -10 500 -10 477 236" />
      <text className="note" x="712" y="50">failed attempts wait in the outbox, then go round again</text>
      <path className="wire dashed" d={`M944 516 C930 556 760 556 520 556`} />

      <g className="part">
        <circle cx="66" cy="300" r="34" />
        <path d="M54 312c2-9 22-9 24 0M66 288a7 7 0 1 0 .01 0" className="glyph" />
        <text x="66" y="262" className="name">You</text>
      </g>
      <Box x={150} y={256} width={76} name="Gateway" lines={["JWT", "limits"]} />
      <Box x={282} y={256} width={86} name="Job service" lines={["one", "transaction"]} />

      <g className="part">
        <rect x="424" y="236" width="106" height="128" rx="8" />
        <text x="477" y="222" className="name">Outbox</text>
        <path d="M424 262h106" className="glyph" />
        <text x="477" y="254" className="small">{sim.outbox.length ? `${sim.outbox.length} waiting` : "empty"}</text>
        {sim.outbox.slice(0, 5).map((row, i) => (
          <g key={row.jobId + row.at}>
            <rect x="430" y={267 + i * 19} width="94" height="16" rx="3" className={row.at > sim.now ? "row later" : "row"} />
            <text x="477" y={279 + i * 19} className="cell">{shortId(row.jobId)}{row.at > sim.now ? " retry" : ""}</text>
          </g>
        ))}
      </g>

      <g className={sim.kafkaUp ? "kafka" : "kafka down"}>
        <text x="705" y="112" className="name">{sim.kafkaUp ? "Kafka" : "Kafka is down"}</text>
        {LANES.map((lane) => {
          const y = LANE_Y[lane];
          const waiting = sim.topics[lane];
          return (
            <g key={lane}>
              <rect x="620" y={y - 19} width="170" height="38" rx="19" className="pipe" />
              <text x="705" y={y - 27} className="small">job.{lane}{waiting.length > 9 ? ` (${waiting.length})` : ""}</text>
              {waiting.slice(0, 9).map((id, i) => <circle key={`${id}${i}`} cx={772 - i * 17} cy={y} r="7" className="dot job" />)}
            </g>
          );
        })}
      </g>

      {WORKERS.map((worker) => {
        const up = sim.isUp(worker);
        const y = WORKER_Y[worker];
        return (
          <g key={worker} className={up ? "part worker" : "part worker crashed"}>
            <rect x="858" y={y} width="172" height="192" rx="10" />
            <text x="872" y={y + 25} className="name start">Worker {worker}</text>
            <text x="1016" y={y + 25} className="small end">{up ? "running" : "crashed"}</text>
            {LANES.map((lane) => {
              const slot = sim.slots.find((candidate) => candidate.id === `${worker}-${lane}`)!;
              const done = slot.jobId ? Math.min(1, (sim.now - slot.startedAt) / (slot.doneAt - slot.startedAt)) : 0;
              const top = slotY(worker, lane) - 18;
              return (
                <g key={lane}>
                  <rect x="868" y={top} width="152" height="36" rx="5" className="slot" />
                  {slot.jobId && <rect x="868" y={top} width={152 * done} height="36" rx="5" className="fill" />}
                  <text x="878" y={top + 23} className="cell start">{slot.jobId ? shortId(slot.jobId) : lane}</text>
                  {slot.jobId && <text x="1010" y={top + 23} className="cell end">try {slot.attempt}</text>}
                </g>
              );
            })}
          </g>
        );
      })}

      <g className="part">
        <rect x="390" y="534" width="130" height="44" rx="8" />
        <text x="455" y="561" className="name">Live updates</text>
        <text x="270" y="520" className="note">WebSocket</text>
      </g>

      <g className="part dead">
        <path d="M1030 300h62" className="wire" />
        <rect x="1092" y="240" width="92" height="120" rx="8" />
        <text x="1138" y="226" className="name">Dead letters</text>
        <text x="1138" y="312" className="count">{sim.deadLetters.length}</text>
        <text x="1138" y="340" className="small">job.dlq</text>
      </g>

      {sim.tokens.filter((token) => token.start <= sim.now).map((token) => {
        const [x, y] = position(token, sim.now, still);
        const retry = token.kind === "job" && token.path[0].startsWith("slot") && token.path[1] === "outbox";
        const dead = token.path.at(-1) === "dlq" || token.kind === "rejected";
        return <circle key={token.id} cx={x} cy={y} r={token.kind === "event" ? 5 : 8.5} className={`dot ${dead ? "bad" : retry ? "retry" : token.kind}`} />;
      })}
    </svg>
  );
}

function Box({ x, y, width, name, lines }: { x: number; y: number; width: number; name: string; lines: string[] }) {
  return (
    <g className="part">
      <rect x={x} y={y} width={width} height="88" rx="8" />
      <text x={x + width / 2} y={y - 14} className="name">{name}</text>
      {lines.map((line, i) => <text key={line} x={x + width / 2} y={y + 40 + i * 18} className="small">{line}</text>)}
    </g>
  );
}
