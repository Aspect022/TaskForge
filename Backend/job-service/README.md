# TaskForge Job Service

Spring Boot 4 job management service for TaskForge.

## Responsibilities

- Submit jobs for authenticated users.
- List jobs with filters.
- Retrieve full job detail.
- Cancel jobs when the state machine allows it.
- Persist job state and results.
- Write outbox events in the same transaction and publish them to Kafka.

## Endpoints

All endpoints expect a gateway-provided `X-User-Id` header.

| Method | Path | Description |
|---|---|---|
| `POST` | `/api/v1/jobs` | Submit a job |
| `GET` | `/api/v1/jobs` | List jobs for the current user |
| `GET` | `/api/v1/jobs/{jobId}` | Get job detail |
| `DELETE` | `/api/v1/jobs/{jobId}` | Cancel a job |

## Job Submission Example

```json
{
  "jobType": "DATA_EXPORT",
  "priority": "HIGH",
  "payload": {
    "rows": [{ "city": "Pune", "orders": 3 }]
  }
}
```

Supported job types:

- `DATA_EXPORT`
- `REPORT_GENERATION`
- `EMAIL_DISPATCH`
- `IMAGE_PROCESSING`
- `WEBHOOK_CALL`
- `CUSTOM_SCRIPT`

Supported priorities:

- `LOW`
- `NORMAL`
- `HIGH`

## State Machine

Valid transitions:

- `PENDING -> QUEUED`
- `PENDING -> CANCELLED`
- `QUEUED -> PROCESSING`
- `QUEUED -> CANCELLED`
- `PROCESSING -> COMPLETED`
- `PROCESSING -> FAILED`
- `PROCESSING -> CANCELLED`
- `FAILED -> QUEUED`

Terminal states:

- `COMPLETED`
- `CANCELLED`

## Configuration

The service defaults to port `8082`.

Important environment-backed properties:

| Property | Default |
|---|---|
| `SERVER_PORT` | `8082` |
| `SPRING_DATASOURCE_URL` | `jdbc:postgresql://localhost:5432/taskforge` |
| `SPRING_DATASOURCE_USERNAME` | `taskforge` |
| `SPRING_DATASOURCE_PASSWORD` | `taskforge` |
| `REDIS_HOST` | `localhost` |
| `REDIS_PORT` | `6379` |
| `KAFKA_BOOTSTRAP_SERVERS` | `localhost:9092` |
| `JOB_PAYLOAD_MAX_BYTES` | `1048576` |

## Database

Flyway creates:

- `jobs`
- `job_results`
- `outbox`

Job submission writes a `JOB_SUBMITTED` outbox row in the same transaction as the job. `OutboxPublisher` sends rows to `job.high`, `job.normal` or `job.low` and marks them published once Kafka has acknowledged them. Several instances can run at once.

## Tests

```powershell
mvn test
```

## Current Limitations

- The service trusts `X-User-Id`, so it must only be reachable through the API gateway.
- JSON payloads are stored as serialized JSON text.
