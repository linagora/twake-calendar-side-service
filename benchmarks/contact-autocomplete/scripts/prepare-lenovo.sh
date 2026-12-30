#!/usr/bin/env bash
# Export source and caches only. Never starts a workload, observer or schedule.
set -euo pipefail
ROOT=$(git rev-parse --show-toplevel)
cd "$ROOT"
case "$(git branch --show-current)" in
 feat/issue-1783-collapse|test/issue-1783-collapse-benchmark) ;;
 *) echo 'Run preparation from the Issue 1783 benchmark branch' >&2; exit 1 ;;
esac
R=${1:?remote experiment root}
[[ "$R" =~ ^/home/tungtv/workplace/2CALENDAR/\.codex-test-runs/[a-zA-Z0-9_-]+$ ]] || { echo 'Invalid root'; exit 1; }
BASE=b94d5f7bb76d3883f6ac62ce29583ca99c3a2dc9
[ "$(git rev-parse test/issue-1783-benchmark-current)" = "$BASE" ]
ssh -o BatchMode=yes -o ConnectTimeout=10 lenovo "test ! -e '$R' && mkdir -p '$R/source-A' '$R/source-B' '$R/scripts'"
git archive "$BASE" | ssh lenovo "tar -x -C '$R/source-A'"
# Python tarfile excludes macOS xattrs and includes current tracked/untracked source, without target or submodule contents.
python3 - <<'PY' | ssh lenovo "tar -x -C '$R/source-B'"
import subprocess, sys, tarfile
from pathlib import Path
paths=subprocess.check_output(['git','ls-files','-z','--cached','--others','--exclude-standard']).split(b'\0')
with tarfile.open(fileobj=sys.stdout.buffer, mode='w|') as archive:
    for name in sorted(set(p.decode() for p in paths if p)):
        path=Path(name)
        if 'target' in path.parts or 'tmail-backend' in path.parts or path.name.startswith('._'):
            continue
        if path.is_symlink():
            raise ValueError('Source symlink requires explicit handling: '+name)
        if path.is_file():
            archive.add(path, arcname=name, recursive=False)
PY
rsync -az --exclude=target --exclude='._*' benchmarks/ lenovo:"$R/source-A/benchmarks/"
rsync -az --exclude=target --exclude='._*' benchmarks/contact-autocomplete/scripts/ lenovo:"$R/scripts/"
ssh lenovo "cp -a --reflink=auto ~/.m2/repository '$R/m2-A' && cp -a --reflink=auto '$R/m2-A' '$R/m2-B'; test -z \"\$(find '$R/m2-A' '$R/m2-B' -type l -print -quit)\""
printf 'A=%s\nB-head=%s\nB-working-tree-hashes=source-manifest.json\n' "$BASE" "$(git rev-parse HEAD)" | ssh lenovo "cat > '$R/revisions.txt'"
ssh lenovo "/usr/bin/python3 '$R/scripts/evidence.py' freeze-source '$R'; { hostname; java -version; mvn -version; docker version; df -h '$R'; free -h; lscpu -e=CPU,CORE; } > '$R/environment.txt' 2>&1; echo 'prepared-only' > '$R/status'"
echo "Prepared $R. Nothing started."
