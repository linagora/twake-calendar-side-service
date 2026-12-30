#!/usr/bin/env bash
# Read-only report generation. Works on collected local artifacts and remote run roots.
set -Eeuo pipefail
SCRIPT_DIRECTORY=$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)
exec python3 "$SCRIPT_DIRECTORY/shared-report.py" "${1:?experiment root}"
