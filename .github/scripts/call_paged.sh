#!/usr/bin/env bash
# Calls one of ai-service's paged /internal job endpoints until it reports no more
# pages. Each call handles one page of users and returns next_cursor; we pass it back
# as ?after=... until it's null. Every job is idempotent (deterministic ids), so the
# retries below can never double-write.
#
# Usage: call_paged.sh <endpoint path> [max pages]
# Env:   AI_SERVICE_URL, REPORT_CRON_SECRET
set -uo pipefail

path="$1"
max_pages="${2:-500}"

# Render's free plan sleeps when idle and takes up to ~a minute to wake; wake it with a
# cheap request first so the first real page doesn't spend its timeout on that.
curl -sS --max-time 180 --retry 3 --retry-delay 10 --retry-all-errors \
  -o /dev/null "$AI_SERVICE_URL/health" || echo "warning: /health did not answer, trying anyway"

cursor=""
any_failed=0
for ((page = 1; page <= max_pages; page++)); do
  url="$AI_SERVICE_URL$path"
  [ -n "$cursor" ] && url="$url?after=$cursor"

  status=0
  curl -sS -X POST "$url" \
    -H "X-Cron-Secret: $REPORT_CRON_SECRET" \
    --max-time 120 \
    --retry 2 --retry-delay 15 --retry-all-errors \
    --fail-with-body \
    -o response.json || status=$?
  echo "page $page:"
  cat response.json 2>/dev/null || true
  echo
  # Without a successful response there's no next_cursor to continue from.
  [ "$status" -eq 0 ] || exit "$status"

  # Per-user failures come back inside a 200 response: keep going through the
  # remaining pages, but make the run red at the end.
  jq -e '.failed | length == 0' response.json > /dev/null || any_failed=1

  cursor="$(jq -r '.next_cursor // empty' response.json)"
  if [ -z "$cursor" ]; then
    exit "$any_failed"
  fi
done

echo "stopped after $max_pages pages without reaching the end"
exit 1
