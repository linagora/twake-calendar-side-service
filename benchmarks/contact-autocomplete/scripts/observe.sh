#!/usr/bin/env bash
set -Eeuo pipefail
source "$(dirname "${BASH_SOURCE[0]}")/common.sh"
resolve_root "${1:?experiment root}"
exec 8>"$R/observer.lock"
flock -n 8 || exit 0
while true; do
 sleep 300
 [ ! -e "$R/USER_STOPPED" ] || exit 0
 {
  date -Is
  cat "$R/status" 2>/dev/null || true
  find "$R/results" -name '*.json' -type f 2>/dev/null | wc -l || true
  free -h
  df -h "$R"
  timeout 15 docker stats --no-stream --format '{{.Name}} {{.CPUPerc}} {{.MemUsage}}' "$C" 2>/dev/null || true
 } >> "$R/checks-5min.log" 2>&1
 grep -qE '^(completed|failed|stopped)' "$R/status" 2>/dev/null && exit 0
 if flock -n "$R/campaign.lock" true; then
  printf 'failed controller disappeared %s\n' "$(date -Is)" > "$R/status"
  exit 1
 fi
done
