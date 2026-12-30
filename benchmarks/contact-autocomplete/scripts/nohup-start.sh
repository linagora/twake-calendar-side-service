#!/usr/bin/env bash
set -Eeuo pipefail
source "$(dirname "${BASH_SOURCE[0]}")/common.sh"
MODE=${1:---check}
resolve_root "${2:?usage: nohup-start.sh --check|--start|--resume ROOT}"
[ "$(hostname -s)" = lenovo ]
exec 8>"$R/launch.lock"
flock -n 8 || { echo 'Launcher already active'; exit 1; }
flock -n "$R/campaign.lock" true || { echo 'Campaign already active'; exit 1; }
/usr/bin/python3 "$R/scripts/evidence.py" verify-source "$R"
case "$MODE" in
 --check) echo 'Source verified. Check-only, nothing started.'; exit 0 ;;
 --start) check_stop; [ ! -d "$R/results" ] || { echo 'Existing results require --resume'; exit 1; } ;;
 --resume) rm -f "$R/USER_STOPPED" ;;
 *) echo 'Expected --check, --start or --resume'; exit 2 ;;
esac
# Source/profile/runtime verification is repeated by the controller under its lock.
mkdir -p "$R/attempts"
ATTEMPT=$(mktemp -d "$R/attempts/launch-XXXXXXXX")
nohup bash "$R/scripts/campaign.sh" "$R" "$ATTEMPT" >> "$ATTEMPT/controller.log" 2>&1 < /dev/null 8>&- &
PID=$!
/usr/bin/python3 "$R/scripts/evidence.py" receipt "$R" controller.json "$PID"
printf '%s\n' "$ATTEMPT" > "$R/current-attempt"
nohup bash "$R/scripts/observe.sh" "$R" >> "$R/observer.log" 2>&1 < /dev/null 8>&- &
/usr/bin/python3 "$R/scripts/evidence.py" receipt "$R" observer.json "$!"
echo "Controller submitted pid=$PID, attempt=$ATTEMPT"
