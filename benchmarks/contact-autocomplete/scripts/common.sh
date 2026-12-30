#!/usr/bin/env bash
set -Eeuo pipefail
umask 077
resolve_root() {
 R=$(realpath -e "${1:?experiment root}")
 [[ "$R" =~ ^/home/tungtv/workplace/2CALENDAR/\.codex-test-runs/[a-zA-Z0-9_-]+$ ]] || { echo 'Invalid experiment root' >&2; return 1; }
 C=issue1783-$(basename "$R")
 UNIT=$C-java
}
check_stop() {
 [ ! -e "$R/USER_STOPPED" ] || { echo 'Stopped by user. Explicit --resume is required.' >&2; return 1; }
}
owned_container() {
 local owner
 owner=$(timeout 15 docker inspect -f '{{index .Config.Labels "issue1783.root"}}' "$C") || return 1
 [ "$owner" = "$R" ] || { echo 'Container ownership mismatch' >&2; return 1; }
}
