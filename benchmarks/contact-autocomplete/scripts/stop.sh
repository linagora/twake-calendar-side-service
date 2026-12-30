#!/usr/bin/env bash
set -Eeuo pipefail
source "$(dirname "${BASH_SOURCE[0]}")/common.sh"
resolve_root "${1:?experiment root}"
touch "$R/USER_STOPPED"
/usr/bin/python3 "$R/scripts/evidence.py" stop "$R"
timeout 30 systemctl --user stop "$UNIT-build.scope" 2>/dev/null || true
# Stopping the scope unblocks a bash controller waiting for foreground systemd-run.
if owned_container 2>/dev/null; then
 timeout 30 systemctl --user stop "$UNIT.scope" 2>/dev/null || true
fi
# The controller handles scoped teardown. A missing controller is a recovery case.
if ! timeout 40 flock "$R/campaign.lock" true; then
 echo 'Controller has not released its lock. Inspect before recovery.' >&2; exit 1
fi
printf 'stopped-by-user %s\n' "$(date -Is)" > "$R/status"
