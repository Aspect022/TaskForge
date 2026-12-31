#!/usr/bin/env bash
# Runs real jobs through the whole stack. Start it first: docker compose up -d --build --wait
set -euo pipefail

API=${API:-http://localhost:8080/api/v1}
MAILPIT=${MAILPIT:-http://localhost:8025}
EMAIL="smoke-$(date +%s)-$RANDOM@example.com"
PASSWORD="smoke-test-password"

fail() { echo "FAILED: $*" >&2; exit 1; }
status() { curl -s -o /dev/null -w '%{http_code}' "$@"; }
expect() { [ "$2" = "$3" ] || fail "$1: expected $2 but got $3"; echo "ok: $1"; }
post() { curl -sf -H 'Content-Type: application/json' "$@"; }

run_job() { # type, payload -> prints the finished job
  local id job state
  id=$(post -H "Authorization: Bearer $TOKEN" "$API/jobs" -d "{\"jobType\":\"$1\",\"priority\":\"HIGH\",\"payload\":$2}" | jq -r .jobId)
  for _ in $(seq 30); do
    job=$(curl -sf -H "Authorization: Bearer $TOKEN" "$API/jobs/$id")
    state=$(jq -r .status <<<"$job")
    case $state in COMPLETED | FAILED) echo "$job"; return ;; esac
    sleep 1
  done
  fail "$1 job $id is still $state"
}

expect "jobs need a token" 401 "$(status -H 'X-User-Id: 00000000-0000-0000-0000-000000000001' "$API/jobs")"

post "$API/auth/register" -d "{\"email\":\"$EMAIL\",\"password\":\"$PASSWORD\"}" >/dev/null
TOKENS=$(post "$API/auth/login" -d "{\"email\":\"$EMAIL\",\"password\":\"$PASSWORD\"}")
TOKEN=$(jq -r .accessToken <<<"$TOKENS")

JOB=$(run_job DATA_EXPORT '{"rows":[{"city":"Pune","orders":3}]}')
expect "data export finishes" COMPLETED "$(jq -r .status <<<"$JOB")"
expect "data export output" $'city,orders\r\nPune,3\r' "$(jq -r .result.output <<<"$JOB")"

JOB=$(run_job EMAIL_DISPATCH "{\"to\":\"$EMAIL\",\"subject\":\"Hello\",\"body\":\"From TaskForge\"}")
expect "email job finishes" COMPLETED "$(jq -r .status <<<"$JOB")"
expect "email arrives" 1 "$(curl -sf "$MAILPIT/api/v1/search?query=to:$EMAIL" | jq .messages_count)"

JOB=$(run_job DATA_EXPORT '{"wrong":true}')
expect "bad payload fails without retries" "FAILED 1" "$(jq -r '"\(.status) \(.attemptCount)"' <<<"$JOB")"

post "$API/auth/logout" -H "Authorization: Bearer $TOKEN" -d "{\"refreshToken\":\"$(jq -r .refreshToken <<<"$TOKENS")\"}" >/dev/null
expect "token stops working after logout" 401 "$(status -H "Authorization: Bearer $TOKEN" "$API/jobs")"
echo "All smoke tests passed"
