# TaskForge

[![CI](https://github.com/Aspect022/TaskForge/actions/workflows/ci.yml/badge.svg)](https://github.com/Aspect022/TaskForge/actions/workflows/ci.yml)

A distributed job processing platform in Java 21 and Spring Boot 4. Clients submit slow work over REST, workers run it in the background through Kafka, and results come back live over WebSocket.

[![Watch the demo](docs/cover.webp)](https://github.com/Aspect022/TaskForge/releases/tag/demo-video)

![Jobs moving through the gateway, outbox, Kafka and workers](docs/images/how-it-works.png)

The website in [`Frontend`](Frontend) has two parts: a diagram you can break to see how jobs recover, and a console to submit, follow and cancel jobs.

## How it works

```mermaid
flowchart LR
    Client -->|REST| Gateway[API Gateway]
    Client <-->|WebSocket| Gateway
    Gateway --> Auth[Auth Service]
    Gateway --> Jobs[Job Service]
    Gateway <--> WS[WebSocket Service]
    Auth --> PG[(PostgreSQL)]
    Auth --> Redis[(Redis)]
    Gateway --> Redis
    Jobs -->|job + outbox row, one transaction| PG
    Jobs -->|outbox publisher| Kafka{{Kafka}}
    Kafka -->|high / normal / low| Worker[Worker Service]
    Worker --> PG
    Worker -->|status events| Kafka
    Kafka --> WS
```

1. The gateway checks the JWT, applies rate limits and tells the services who the user is.
2. The job service saves the job and an outbox row in the same transaction, so an accepted job is never lost.
3. The outbox publisher sends it to the Kafka topic for its priority.
4. A worker claims the job, runs it and stores the result.
5. Every status change is pushed to the job's owner.

## What happens when things go wrong

| Problem | Behaviour |
|---|---|
| Kafka is down | Jobs wait in the outbox and are published when it returns |
| The same message arrives twice | Only the first can claim the job |
| A job fails | Retried up to 3 times, waiting 5 s, 10 s, then 20 s |
| Retries run out, or the payload is invalid | Marked `FAILED` and sent to `job.dlq` |
| A job hangs | Stopped after 5 minutes, then retried |
| A worker crashes mid-job | Another worker picks the job up once its timeout has passed |
| The user cancels a running job | The worker notices within a second and stops it |

A job can run more than once if a worker dies after doing the work but before saving the result.

## Run it

You need Docker.

```bash
git clone https://github.com/Aspect022/TaskForge.git
cd TaskForge
docker compose up -d --build --wait
bash scripts/smoke-test.sh   # needs curl and jq
```

| What | Where |
|---|---|
| Website | http://localhost:3000 |
| API | http://localhost:8080 |
| Emails sent by jobs (Mailpit) | http://localhost:8025 |
| Metrics (Prometheus) | http://localhost:9090 |

The compose file is for local development. Set your own passwords and signing keys before you host it anywhere.

## Try the website without a backend

```bash
cd Frontend
npm install
npm run dev
```

This runs in demo mode: a simulation in the browser follows the backend's rules with shorter waits. To host it on Vercel, import the repo and set the root directory to `Frontend`. The compose setup builds it in live mode, where the console uses the real API.

## Try the API

```bash
API=http://localhost:8080/api/v1

curl -X POST $API/auth/register -H 'Content-Type: application/json' \
  -d '{"email":"me@example.com","password":"a-long-password"}'

TOKEN=$(curl -s -X POST $API/auth/login -H 'Content-Type: application/json' \
  -d '{"email":"me@example.com","password":"a-long-password"}' | jq -r .accessToken)

curl -X POST $API/jobs -H "Authorization: Bearer $TOKEN" -H 'Content-Type: application/json' \
  -d '{"jobType":"DATA_EXPORT","priority":"HIGH","payload":{"rows":[{"city":"Pune","orders":3}]}}'

curl $API/jobs -H "Authorization: Bearer $TOKEN"
```

| Method | Path | |
|---|---|---|
| `POST` | `/api/v1/auth/register`, `/login`, `/refresh`, `/logout` | Accounts and tokens |
| `POST` | `/api/v1/jobs` | Submit a job |
| `GET` | `/api/v1/jobs` | List your jobs, with `status`, `jobType`, `priority`, `after` and `limit` filters |
| `GET` | `/api/v1/jobs/{id}` | Job details and result |
| `DELETE` | `/api/v1/jobs/{id}` | Cancel a job |

For live updates, open a STOMP connection to `ws://localhost:8080/ws`, send `Authorization: Bearer <token>` in the `CONNECT` frame and subscribe to `/user/queue/jobs`.

## Job types

| Type | Payload | Result |
|---|---|---|
| `DATA_EXPORT` | `{"rows": [{...}]}` | CSV |
| `REPORT_GENERATION` | `{"title": "...", "rows": [{...}]}` | Markdown summary of the numeric columns |
| `EMAIL_DISPATCH` | `{"to": "...", "subject": "...", "body": "..."}` | Sends the email |
| `WEBHOOK_CALL` | `{"url": "...", "body": {...}}` | POSTs to hosts listed in `WEBHOOK_ALLOWED_HOSTS` |

`IMAGE_PROCESSING` and `CUSTOM_SCRIPT` are accepted by the API but have no executor yet, so they fail with a clear message. To add a type, implement [`JobExecutor`](Backend/worker-service/src/main/java/com/taskforge/workerservice/executor/JobExecutor.java).

## Services

| Service | Port | Responsibility |
|---|---:|---|
| `api-gateway` | 8080 | JWT checks, logout enforcement, rate limits, routing |
| `auth-service` | 8081 | Accounts, RS256 tokens, refresh rotation, JWKS |
| `job-service` | 8082 | Job API, state machine, outbox publisher |
| `worker-service` | 8083 | Runs jobs, retries, dead letters, crash recovery |
| `websocket-service` | 8084 | Live status updates |

Only the gateway is reachable from outside. The job service trusts the gateway's `X-User-Id` header, so never expose it directly.

## Tests

Each service has its own suite and needs no running infrastructure (Kafka is embedded, H2 stands in for PostgreSQL):

```bash
cd Backend/worker-service
./mvnw test
```

The website has its own: `cd Frontend && npm test`.

CI also builds the whole stack with Docker Compose, runs real jobs through it with [`scripts/smoke-test.sh`](scripts/smoke-test.sh), then signs up and runs a job in the website.

The original design is in [TaskForge_PRD.md](TaskForge_PRD.md). Grafana dashboards, distributed tracing and an admin API are still on that list.

## License

[MIT](LICENSE)
