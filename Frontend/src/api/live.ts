import { Client } from "@stomp/stompjs";
import type { JobDetail, JobEvent, JobSummary } from "../types";
import type { Api } from "./index";

interface Tokens {
  accessToken: string;
  refreshToken: string;
}

const KEY = "taskforge.tokens";
let tokens: Tokens | null = JSON.parse(sessionStorage.getItem(KEY) ?? "null");
let refreshing: Promise<boolean> | null = null;

function keep(next: Tokens | null) {
  tokens = next;
  if (next) sessionStorage.setItem(KEY, JSON.stringify(next));
  else sessionStorage.removeItem(KEY);
}

async function send(path: string, method: string, body?: unknown): Promise<Response> {
  const headers: Record<string, string> = body === undefined ? {} : { "Content-Type": "application/json" };
  if (tokens) headers.Authorization = `Bearer ${tokens.accessToken}`;
  return fetch(`/api/v1${path}`, { method, headers, body: body === undefined ? undefined : JSON.stringify(body) });
}

/** Refresh tokens work once, so requests that fail together must share one refresh. */
function refresh(): Promise<boolean> {
  refreshing ??= (async () => {
    const response = await send("/auth/refresh", "POST", { refreshToken: tokens?.refreshToken });
    keep(response.ok ? await response.json() : null);
    return response.ok;
  })().finally(() => { refreshing = null; });
  return refreshing;
}

async function call<T>(path: string, method = "GET", body?: unknown): Promise<T> {
  let response = await send(path, method, body);
  if (response.status === 401 && tokens && !path.startsWith("/auth/") && (await refresh())) {
    response = await send(path, method, body);
  }
  if (response.status === 429) throw new Error("You've reached the rate limit. Wait a few seconds and try again.");
  if (!response.ok) {
    const problem = await response.json().catch(() => null);
    throw new Error(problem?.detail ?? (response.status === 401 ? "Sign in again to continue." : `The server answered ${response.status}.`));
  }
  const text = await response.text();
  return (text ? JSON.parse(text) : undefined) as T;
}

export const liveApi: Api = {
  demo: false,
  signedIn: () => tokens !== null,
  signIn: async (email, password) => keep(await call<Tokens>("/auth/login", "POST", { email, password })),
  register: async (email, password) => {
    await call("/auth/register", "POST", { email, password });
    await liveApi.signIn(email, password);
  },
  signOut: async () => {
    await call("/auth/logout", "POST", { refreshToken: tokens?.refreshToken }).catch(() => {});
    keep(null);
  },
  list: async () => (await call<{ data: JobSummary[] }>("/jobs?limit=100")).data,
  get: (jobId) => call<JobDetail>(`/jobs/${jobId}`),
  submit: async (jobType, priority, payload) =>
    (await call<{ jobId: string }>("/jobs", "POST", { jobType, priority, payload })).jobId,
  cancel: (jobId) => call(`/jobs/${jobId}`, "DELETE"),
  subscribe: (onEvent, onState) => {
    const client = new Client({
      brokerURL: `${location.protocol === "https:" ? "wss" : "ws"}://${location.host}/ws`,
      reconnectDelay: 3_000,
      beforeConnect: (current) => { current.connectHeaders = { Authorization: `Bearer ${tokens?.accessToken}` }; },
      onConnect: () => {
        client.subscribe("/user/queue/jobs", (message) => onEvent(JSON.parse(message.body) as JobEvent));
        onState(true);
      },
      // The usual cause is an expired token. The client reconnects with the new one.
      onStompError: () => { if (tokens) void refresh(); },
      onWebSocketClose: () => onState(false),
    });
    client.activate();
    return () => void client.deactivate();
  },
};
