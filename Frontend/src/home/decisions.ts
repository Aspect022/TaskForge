export interface Decision {
  question: string;
  answer: string;
  file: string;
  code: string;
}

const JOB = "Backend/job-service/src/main";
const WORKER = "Backend/worker-service/src/main/java/com/taskforge/workerservice";
const GATEWAY = "Backend/api-gateway/src/main/java/com/taskforge/gateway";

export const DECISIONS: Decision[] = [
  {
    question: "What if Kafka is down when a job arrives?",
    answer: "The job and a note to publish it are saved in one database transaction. Either both exist or neither does. A publisher sends the note to Kafka and marks it done only after Kafka confirms.",
    file: `${JOB}/java/com/taskforge/jobservice/service/OutboxPublisher.java`,
    code: `for (Pending pending : sent) {
  try {
    pending.result().get(SEND_TIMEOUT_SECONDS, TimeUnit.SECONDS);
    pending.event().setPublishedAt(Instant.now());
  } ...
}`,
  },
  {
    question: "What if the same message arrives twice?",
    answer: "Kafka can deliver a message more than once. A worker has to claim the job first, and only a queued job can be claimed. The second copy updates zero rows and is dropped.",
    file: `${WORKER}/job/JobStore.java`,
    code: `update jobs
set status = 'PROCESSING',
    attempt_count = attempt_count + 1
where id = :id
  and status = 'QUEUED'`,
  },
  {
    question: "What if a worker dies in the middle of a job?",
    answer: "Its jobs stay marked as processing. Every minute, workers look for jobs that have been running for longer than any job is allowed to, and put them back in the queue.",
    file: `${WORKER}/job/JobProcessor.java`,
    code: `Instant cutoff = Instant.now()
    .minus(properties.jobTimeout()).minusSeconds(60);

for (ClaimedJob job : store.findAbandoned(cutoff)) {
  handleFailure(job, "Worker stopped responding", false, Instant.now());
}`,
  },
  {
    question: "What if that worker was only slow?",
    answer: "Every update names the attempt it belongs to. If a slow worker wakes up after the job was handed to another one, its result matches no row, so it can't overwrite the newer attempt.",
    file: `${WORKER}/job/JobStore.java`,
    code: `update jobs
set status = :status, ...
where id = :id
  and status = 'PROCESSING'
  and attempt_count = :attempt`,
  },
  {
    question: "What if several publishers run at once?",
    answer: "Each one locks the rows it takes and skips rows that are already locked. You can add instances without sending jobs twice and without a leader election.",
    file: `${JOB}/java/com/taskforge/jobservice/repository/OutboxEventRepository.java`,
    code: `@Lock(LockModeType.PESSIMISTIC_WRITE)
@QueryHints(@QueryHint(
    name = "jakarta.persistence.lock.timeout",
    value = "-2")) // SKIP LOCKED
List<OutboxEvent> lockPublishable(Instant now, Limit limit);`,
  },
  {
    question: "What if someone pretends to be another user?",
    answer: "Services behind the gateway trust its user header. The gateway deletes any copy the client sent and writes its own from the verified token, so the header can't be forged.",
    file: `${GATEWAY}/UserContextFilter.java`,
    code: `exchange.getRequest().mutate().headers(headers -> {
  headers.remove(USER_ID);
  headers.remove(USER_ROLE);
  headers.set(CORRELATION_ID, correlationId);
})`,
  },
];
