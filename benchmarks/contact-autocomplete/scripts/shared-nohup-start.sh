#!/usr/bin/env bash
# Check or submit the shared-index campaign. --start is intentionally explicit.
set -Eeuo pipefail
source "$(dirname "${BASH_SOURCE[0]}")/common.sh"
MODE=${1:---check}
resolve_root "${2:?usage: shared-nohup-start.sh --check|--start ROOT}"
[ "$(hostname -s)" = lenovo ]
exec 8>"$R/launch.lock"
flock -n 8 || { echo 'Launcher already active'; exit 1; }
/usr/bin/python3 "$R/scripts/evidence.py" verify-source "$R"
case "$MODE" in
 --check)
  echo 'Shared-index source verified. Check-only, nothing started.'
  exit 0
  ;;
 --start)
  check_stop
  [ ! -d "$R/results" ] || { echo 'Existing results require a new shared-index root'; exit 1; }
  ;;
 *) echo 'Expected --check or --start'; exit 2 ;;
esac
mkdir -p "$R/attempts"
ATTEMPT=$(mktemp -d "$R/attempts/shared-launch-XXXXXXXX")
nohup bash "$R/scripts/shared-campaign.sh" "$R" "$ATTEMPT" >> "$ATTEMPT/controller.log" 2>&1 < /dev/null 8>&- &
PID=$!
/usr/bin/python3 "$R/scripts/evidence.py" receipt "$R" controller.json "$PID"
printf '%s\n' "$ATTEMPT" > "$R/current-attempt"
nohup bash "$R/scripts/observe.sh" "$R" >> "$R/observer.log" 2>&1 < /dev/null 8>&- &
/usr/bin/python3 "$R/scripts/evidence.py" receipt "$R" observer.json "$!"
echo "Shared-index controller submitted pid=$PID, attempt=$ATTEMPT"
