#!/usr/bin/env bash
# Reads finalized JSON only. Generates local CSV/HTML without starting services.
set -Eeuo pipefail
source "$(dirname "${BASH_SOURCE[0]}")/common.sh"
resolve_root "${1:?experiment root}"
/usr/bin/python3 - "$R" <<'PY'
import csv, html, json, sys
from pathlib import Path
root=Path(sys.argv[1])
rows=[]
for path in sorted(root.glob('results/*/rate-*.json')):
    r=json.loads(path.read_text()); m=r['result']
    rows.append([r['variant'],r['copies'],r['rate'],r['repetition'],r['status'],
                 m['serviceP95Micros']/1000,m['serviceP99Micros']/1000,
                 m['p95Micros']/1000,m['p99Micros']/1000,m['achievedRequestsPerSecond'],
                 m['errors'],m['dropped'],r['meanFill'],r['attempt']])
headers=['Variant','Copies','RPS','Repetition','Status','Service p95 ms','Service p99 ms',
         'Scheduled p95 ms','Scheduled p99 ms','Achieved RPS','Errors','Dropped','Conditional fill','Attempt']
with (root/'summary.csv').open('w', newline='') as stream:
    writer=csv.writer(stream);writer.writerow(headers);writer.writerows(rows)
chart_rows=[]
for row in rows:
    chart_rows.append({'variant':row[0], 'copies':row[1], 'rate':row[2],
                       'p95':row[5], 'p99':row[6], 'fill':row[12],
                       'rps':row[9], 'errors':row[10], 'dropped':row[11]})
template=(Path(__file__).with_name('dashboard-template.html')).read_text()
(root/'index.html').write_text(template.replace('__BENCHMARK_ROWS__', json.dumps(chart_rows, ensure_ascii=False)))
print(f'{len(rows)} finalized stages. Reports saved under {root}')
PY
