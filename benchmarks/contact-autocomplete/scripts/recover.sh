#!/usr/bin/env bash
# Scoped cleanup after a dead controller. Never starts measurements.
set -Eeuo pipefail
source "$(dirname "${BASH_SOURCE[0]}")/common.sh"
resolve_root "${1:?experiment root}"
exec 8>"$R/launch.lock"
flock -n 8 || { echo 'Launcher active'; exit 1; }
exec 9>"$R/campaign.lock"
flock -n 9 || { echo 'Controller or its children still hold the lock'; exit 1; }
for SCOPE in "$UNIT.scope" "$UNIT-build.scope"; do
 STATE=$(systemctl --user show "$SCOPE" -p ActiveState --value)
 [ "$STATE" = inactive ] || { echo "$SCOPE is $STATE. Stop it before recovery."; exit 1; }
done
# Fail on unavailable Docker rather than assuming resources are absent.
timeout 15 docker info >/dev/null
if timeout 15 docker container ls -a --format '{{.Names}}' | grep -Fxq "$C"; then
 owned_container
 D=$(mktemp -d "$R/recovery-XXXXXXXX")
 timeout 20 docker logs "$C" > "$D/opensearch.log" 2>&1 || true
 timeout 15 docker inspect "$C" > "$D/container.json"
 timeout 30 docker rm -f "$C" >/dev/null
fi
printf 'recovered-only %s\n' "$(date -Is)" > "$R/status"
echo 'Scoped recovery complete. No campaign started.'
