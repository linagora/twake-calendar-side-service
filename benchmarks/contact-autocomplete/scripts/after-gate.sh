#!/usr/bin/env bash
# Validation only. Starting a campaign remains an explicit launcher action.
set -euo pipefail
G=$(realpath -e "${1:?gate root}")
/usr/bin/python3 "$G/scripts/evidence.py" gate "$G"
echo 'Four gate cases passed. No workload or observer started.'
