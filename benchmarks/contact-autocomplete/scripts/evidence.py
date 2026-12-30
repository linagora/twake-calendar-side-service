#!/usr/bin/env python3
"""Local evidence helpers. No Docker or workload execution."""
import hashlib
import json
import os
from pathlib import Path
import signal
import sys
import tempfile


def atomic(path, value):
    path = Path(path)
    with tempfile.NamedTemporaryFile(mode='w', dir=path.parent, delete=False) as stream:
        json.dump(value, stream, indent=2)
        stream.write('\n')
        stream.flush()
        os.fsync(stream.fileno())
        temporary = stream.name
    os.replace(temporary, path)


def digest(path):
    with Path(path).open('rb') as stream:
        return hashlib.file_digest(stream, 'sha256').hexdigest()


def sources(root):
    result = {}
    for variant in ('A', 'B'):
        base = root / ('source-' + variant)
        for path in sorted(base.rglob('*')):
            relative = path.relative_to(base)
            if 'target' in relative.parts or '__pycache__' in relative.parts or path.suffix == '.pyc':
                continue
            if path.is_symlink():
                raise ValueError('Unexpected source symlink ' + str(path))
            if path.is_file():
                if path.name.startswith('._'):
                    raise ValueError('AppleDouble metadata ' + str(path))
                result[str(path.relative_to(root))] = digest(path)
    for path in sorted((root / 'scripts').glob('*')):
        if path.is_file() and path.suffix in ('.py', '.sh'):
            result[str(path.relative_to(root))] = digest(path)
    return result


def runtime(root, variant):
    module = root / ('source-' + variant) / 'benchmarks/contact-autocomplete'
    entries = [module / 'target/classes'] + [Path(p) for p in (module / 'target/classpath.txt').read_text().strip().split(':')]
    result = {}
    for entry in entries:
        if not entry.exists():
            raise ValueError('Missing runtime entry ' + str(entry))
        for path in sorted(entry.rglob('*')) if entry.is_dir() else [entry]:
            if path.is_file():
                result[str(path)] = digest(path)
    result[str(module / 'target/classpath.txt')] = digest(module / 'target/classpath.txt')
    return result


def validate_gate(root):
    rows = [json.loads(p.read_text()) for p in root.glob('results/*/rate-*.json')]
    keys = {(r['variant'], r['copies']) for r in rows}
    if len(rows) != 4 or keys != {('A', 1), ('A', 10), ('B', 1), ('B', 10)}:
        raise ValueError('Require all four distinct gate configurations')
    if not all(r['passing'] and r['result']['errors'] == 0 and r['result']['dropped'] == 0 for r in rows):
        raise ValueError('Gate contains failed stages')


def stop_pid(root, filename, script):
    receipt = root / filename
    if not receipt.exists():
        return
    identity = json.loads(receipt.read_text())
    pid = identity['pid']
    try:
        fd = os.pidfd_open(pid)
    except ProcessLookupError:
        return
    try:
        args = Path(f'/proc/{pid}/cmdline').read_bytes().split(b'\0')
        start = Path(f'/proc/{pid}/stat').read_text().rsplit(')', 1)[1].split()[19]
        if start != identity['start'] or str(root / 'scripts' / script).encode() not in args or str(root).encode() not in args:
            raise ValueError('Process identity mismatch, refusing signal')
        signal.pidfd_send_signal(fd, signal.SIGTERM)
    finally:
        os.close(fd)


def main():
    command, directory, *extra = sys.argv[1:]
    root = Path(directory).resolve(strict=True)
    if command == 'freeze-source':
        atomic(root / 'source-manifest.json', sources(root))
    elif command == 'verify-source':
        if sources(root) != json.loads((root / 'source-manifest.json').read_text()):
            raise ValueError('Source or script drift, use a new experiment root')
    elif command in ('freeze-runtime', 'verify-runtime'):
        variant = extra[0]
        manifest = root / ('runtime-' + variant + '.json')
        if command == 'freeze-runtime':
            atomic(manifest, runtime(root, variant))
        elif runtime(root, variant) != json.loads(manifest.read_text()):
            raise ValueError('Runtime drift')
    elif command == 'receipt':
        pid = int(extra[1])
        start = Path(f'/proc/{pid}/stat').read_text().rsplit(')', 1)[1].split()[19]
        atomic(root / extra[0], {'pid': pid, 'start': start})
    elif command == 'stop':
        for filename, script in [('waiter.json', 'after-gate.sh'), ('observer.json', 'observe.sh'), ('controller.json', 'campaign.sh')]:
            stop_pid(root, filename, script)
    elif command == 'gate':
        validate_gate(root)
    elif command == 'compare-dependencies':
        def dependencies(variant):
            prefix = root / ('m2-' + variant)
            return {str(Path(p).relative_to(prefix)): digest(p)
                    for p in (root / ('source-' + variant) / 'benchmarks/contact-autocomplete/target/classpath.txt').read_text().strip().split(':')
                    if Path(p).name not in {'calendar-storage-opensearch-1.0.0-SNAPSHOT.jar', 'calendar-storage-api-1.0.0-SNAPSHOT.jar', 'calendar-api-1.0.0-SNAPSHOT.jar'}}
        if dependencies('A') != dependencies('B'):
            raise ValueError('Non-Calendar runtime dependencies differ between A and B')
    else:
        raise ValueError(command)


if __name__ == '__main__':
    main()
