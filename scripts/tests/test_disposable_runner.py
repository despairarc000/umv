"""No ADB device or network: check CI sequencing and the headless boot observer."""
import os
from pathlib import Path
import subprocess
import tempfile
import unittest

ROOT = Path(__file__).resolve().parents[2]
RUN = ROOT / "scripts/ci/android-device.sh"

class DisposableRunnerTests(unittest.TestCase):
    def test_artifact_after_verified_binary_before_independent_runtime_gate(self):
        y = (ROOT / ".github/workflows/android.yml").read_text()
        self.assertLess(y.index("Verify QA APK package"), y.index("name: umv-debug-apk"))
        self.assertLess(y.index("name: umv-debug-apk"), y.index("Disposable emulator instrumentation"))
        self.assertIn("run: bash scripts/ci/android-device.sh", y)
        self.assertIn("python3 scripts/verify-device-results.py", RUN.read_text())

    def test_synthetic_healthy_and_early_exit_with_diagnostics(self):
        with tempfile.TemporaryDirectory() as td:
            wd = Path(td)
            adb = wd / "adb"
            adb.write_text("#!/bin/sh\n[ \"$*\" = '-s emulator-5554 shell getprop sys.boot_completed' ] || exit 1\nprintf '1\\r\\n'\n")
            adb.chmod(0o700)
            log = wd / "startup.log"
            log.write_text("synthetic launcher failure")
            env = dict(os.environ, PATH=td + ":" + os.environ["PATH"])
            for pid, ok in ((str(os.getpid()), True), ("2147483647", False)):
                out = subprocess.run(["bash", "-c", 'source "$1"; wait_for_android "$2" emulator-5554 "$3" 3',
                    "test", str(RUN), pid, str(log)], capture_output=True, text=True, env=env, timeout=6)
                self.assertEqual(out.returncode == 0, ok)
                if not ok: self.assertIn("synthetic launcher failure", out.stderr)

    def test_cannot_run_on_personal_device(self):
        out = subprocess.run(["bash", str(RUN)], env=dict(os.environ, GITHUB_ACTIONS="false"), capture_output=True, text=True)
        self.assertEqual(out.returncode, 2)
        self.assertIn("restricted", out.stderr)
