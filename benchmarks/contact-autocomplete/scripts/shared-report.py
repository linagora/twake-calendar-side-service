#!/usr/bin/env python3
"""Render finalized shared-index results as a self-contained, Gatling-style report."""
import argparse
import csv
from datetime import datetime
import json
from pathlib import Path


def read_curve(path):
    points = []
    if path.exists():
        for line in path.read_text().splitlines():
            fields = line.split()
            if len(fields) == 4:
                try:
                    value, percentile = float(fields[0]), float(fields[1])
                except ValueError:
                    continue
                points.append([round(percentile * 100, 5), value / 1000])
    return points


def generate(root):
    manifest = json.loads((root / 'dataset-manifest.json').read_text())
    rows = []
    for path in sorted(root.glob('results/shared-*/*.json')):
        row = json.loads(path.read_text())
        histogram = root / 'attempts' / Path(row['attempt']).parent.name / Path(row['attempt']).name / path.stem
        row['curve'] = read_curve(histogram / 'service.hgrm')
        rows.append(row)
    if not rows:
        raise ValueError('No finalized shared-index results')
    identities = [(x['variant'], x['fanout'], x['rate'], x['repetition']) for x in rows]
    if len(set(identities)) != len(identities):
        raise ValueError('Duplicate finalized stage identities')
    headers = ['Variant', 'Collection fanout', 'RPS', 'Repetition', 'Status', 'Service p95 ms',
               'Service p99 ms', 'Achieved RPS', 'Conditional fill', 'Errors', 'Dropped']
    with (root / 'shared-summary.csv').open('w', newline='') as stream:
        writer = csv.writer(stream)
        writer.writerow(headers)
        for x in rows:
            m = x['result']
            writer.writerow([x['variant'], x['fanout'], x['rate'], x['repetition'], x['status'],
                             m['serviceP95Micros'] / 1000, m['serviceP99Micros'] / 1000,
                             m['achievedRequestsPerSecond'], x['meanFill'], m['errors'], m['dropped']])
    # Include only data used by the report. Do not embed the large collection catalogue.
    data = {'manifest': {k: v for k, v in manifest.items() if k != 'collections'},
            'rows': rows, 'status': (root / 'status').read_text().strip() if (root / 'status').exists() else 'unknown'}
    duration = {'seed': 'not available', 'campaign': 'not available'}
    starts = []
    for path in root.glob('attempts/*/provision/java.log'):
        for line in path.read_text().splitlines():
            if line.startswith('seed-start '):
                starts.append(datetime.fromisoformat(line.split(' ', 1)[1].replace('Z', '+00:00')))
    if starts:
        elapsed = (datetime.fromisoformat(manifest['createdAt'].replace('Z', '+00:00')) - min(starts)).total_seconds()
        duration['seed'] = f'{int(elapsed) // 60}m {int(elapsed) % 60:02d}s'
    stage_starts = []
    for path in root.glob('attempts/*/shared-*/java.log'):
        for line in path.read_text().splitlines():
            if line.startswith('stage-start '):
                stage_starts.append(datetime.fromisoformat(line.rsplit(' ', 1)[1].replace('Z', '+00:00')))
    if stage_starts and 'time=' in data['status']:
        end = datetime.fromisoformat(data['status'].split('time=', 1)[1])
        elapsed = (end - min(stage_starts)).total_seconds()
        duration['campaign'] = f'{int(elapsed) // 60}m {int(elapsed) % 60:02d}s'
    data['duration'] = duration
    template = Path(__file__).with_name('shared-report-template.html').read_text()
    encoded = json.dumps(data, ensure_ascii=False).replace('<', '\\u003c')
    destination = root / 'shared-index.html'
    destination.write_text(template.replace('__REPORT_DATA__', encoded))
    print(f'{len(rows)} finalized stages → {destination}')


if __name__ == '__main__':
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('root', type=Path)
    generate(parser.parse_args().root.resolve(strict=True))
