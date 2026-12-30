#!/usr/bin/env bash
set -Eeuo pipefail
source "$(dirname "${BASH_SOURCE[0]}")/common.sh"
resolve_root "${1:?experiment root}"
cat "$R/status"
[ ! -f "$R/current-attempt" ] || cat "$R/current-attempt"
find "$R/results" -name 'rate-*.json' -type f 2>/dev/null | wc -l || true
