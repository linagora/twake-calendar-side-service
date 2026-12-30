import importlib.util
import json
from pathlib import Path
import tempfile
import socket
import shutil
import subprocess
import unittest
from unittest.mock import patch

SPEC = importlib.util.spec_from_file_location('evidence', Path(__file__).parents[1] / 'scripts/evidence.py')
evidence = importlib.util.module_from_spec(SPEC)
SPEC.loader.exec_module(evidence)


class EvidenceTest(unittest.TestCase):
    def test_source_snapshot_detects_added_deleted_and_changed_files(self):
        with tempfile.TemporaryDirectory() as temp:
            root = Path(temp)
            for name in ('source-A', 'source-B', 'scripts'):
                (root / name).mkdir()
            source = root / 'source-A/Test.java'
            source.write_text('first')
            original = evidence.sources(root)
            source.write_text('changed')
            self.assertNotEqual(original, evidence.sources(root))
            source.unlink()
            self.assertNotEqual(original, evidence.sources(root))
            source.write_text('first')
            (root / 'source-B/Added.java').write_text('added')
            self.assertNotEqual(original, evidence.sources(root))

    def test_metadata_and_symlinks_are_rejected(self):
        with tempfile.TemporaryDirectory() as temp:
            root = Path(temp)
            (root / 'source-A').mkdir()
            file = root / 'source-A/._Test.java'
            file.touch()
            with self.assertRaises(ValueError):
                evidence.sources(root)
            file.unlink()
            file.symlink_to('/etc/hosts')
            with self.assertRaises(ValueError):
                evidence.sources(root)

    def test_gate_rejects_four_copies_of_the_same_configuration(self):
        with tempfile.TemporaryDirectory() as temp:
            root = Path(temp)
            for i in range(4):
                folder = root / 'results' / str(i)
                folder.mkdir(parents=True)
                (folder / 'rate-20.json').write_text(json.dumps({
                    'variant': 'A', 'copies': 1, 'passing': True, 'result': {'errors': 0, 'dropped': 0}}))
            with self.assertRaises(ValueError):
                evidence.validate_gate(root)

    def test_gate_accepts_all_four_unique_passing_cases(self):
        with tempfile.TemporaryDirectory() as temp:
            root = Path(temp)
            for variant in ('A', 'B'):
                for copies in (1, 10):
                    folder = root / 'results' / (variant + str(copies))
                    folder.mkdir(parents=True)
                    (folder / 'rate-20.json').write_text(json.dumps({
                        'variant': variant, 'copies': copies, 'passing': True,
                        'result': {'errors': 0, 'dropped': 0}}))
            evidence.validate_gate(root)

    def test_stop_does_not_signal_a_reused_pid(self):
        with tempfile.TemporaryDirectory() as temp:
            root = Path(temp)
            evidence.atomic(root / 'controller.json', {'pid': 123, 'start': 'old-start'})
            with patch.object(evidence.os, 'pidfd_open', return_value=17), \
                 patch.object(evidence.os, 'close'), \
                 patch.object(Path, 'read_bytes', return_value=b'bash\0'), \
                 patch.object(Path, 'read_text', side_effect=[json.dumps({'pid': 123, 'start': 'old-start'}), '123 (bash) ' + ' '.join(['0'] * 20)]), \
                 patch.object(evidence.signal, 'pidfd_send_signal') as send:
                with self.assertRaises(ValueError):
                    evidence.stop_pid(root, 'controller.json', 'campaign.sh')
                send.assert_not_called()


@unittest.skipUnless(socket.gethostname().split('.')[0] == 'lenovo', 'Worker-only shell checks')
class LauncherTest(unittest.TestCase):
    def fixture(self, root):
        scripts = Path(__file__).parents[1] / 'scripts'
        shutil.copytree(scripts, root / 'scripts', ignore=shutil.ignore_patterns('__pycache__'))
        for name in ('source-A', 'source-B'):
            (root / name).mkdir()
        evidence.atomic(root / 'source-manifest.json', evidence.sources(root))

    def test_check_only_starts_no_controller_observer_or_workload(self):
        with tempfile.TemporaryDirectory(prefix='issue1783-test-', dir='/home/tungtv/workplace/2CALENDAR/.codex-test-runs') as temp:
            root = Path(temp)
            self.fixture(root)
            result = subprocess.run(['bash', str(root / 'scripts/nohup-start.sh'), '--check', str(root)], capture_output=True)
            self.assertEqual(result.returncode, 0, result.stderr)
            self.assertFalse(any((root / name).exists() for name in ('controller.json', 'observer.json', 'results', 'attempts')))

    def test_start_respects_user_stopped_marker(self):
        with tempfile.TemporaryDirectory(prefix='issue1783-test-', dir='/home/tungtv/workplace/2CALENDAR/.codex-test-runs') as temp:
            root = Path(temp)
            self.fixture(root)
            (root / 'USER_STOPPED').touch()
            result = subprocess.run(['bash', str(root / 'scripts/nohup-start.sh'), '--start', str(root)], capture_output=True)
            self.assertNotEqual(result.returncode, 0)
            self.assertFalse((root / 'controller.json').exists())
