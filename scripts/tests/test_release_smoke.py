import hashlib
import json
import os
from pathlib import Path
import re
import shutil
import signal
import socket
import subprocess
import sys
from tempfile import TemporaryDirectory
from time import monotonic, sleep
from types import SimpleNamespace
import unittest
from unittest.mock import patch
from zipfile import ZipFile

from scripts.lib import release_smoke as smoke


SOURCE_ROOT = Path(__file__).resolve().parents[2]
EVIDENCE = "evidence:" + "1" * 32
ENTRIES = {"hadoop": "jobs", "entityResolution": "jobs", "sparkAnalytics": "jobs",
           "services": "services"}


class OfflineSmokeTest(unittest.TestCase):
    def setUp(self):
        temporary = TemporaryDirectory()
        self.addCleanup(temporary.cleanup)
        self.root = Path(temporary.name).resolve()
        self.env = {key: value for key, value in os.environ.items() if not key.startswith("GIT_")}
        self.env.update(SCHOLARCHAIN_TOOLS=str(self.root / "scripts/target/tools"),
                        SCHOLARCHAIN_SMOKE_BEARER_TOKEN="ignored-fixture-token",
                        HTTPS_PROXY="http://192.0.2.1", PYTHONOPTIMIZE="2")
        for name in ("scripts/smoke-test.sh", "scripts/lib/release_smoke.py",
                     "scripts/lib/release_tools.py",
                     "toolchain/env.sh", "toolchain/versions.env"):
            source = SOURCE_ROOT / name
            if source.is_file():
                (self.root / name).parent.mkdir(parents=True, exist_ok=True)
                shutil.copyfile(source, self.root / name)
        self.write(".gitignore", "scripts/target/\n")
        self.write("tests/module-unit/services/packaged_smoke.py", f'''\
from pathlib import Path
import os
import subprocess
import sys
from zipfile import ZipFile

assert sys.argv[1] == "--java" and Path(sys.argv[2]).name == "java"
assert sys.argv[3] == "--jar" and Path(sys.argv[4]).name == "services-example.jar"
assert "SCHOLARCHAIN_SMOKE_BEARER_TOKEN" not in os.environ and "HTTPS_PROXY" not in os.environ
with ZipFile(sys.argv[4]) as jar:
    mode = jar.read("fixture.txt")
if mode == b"hanging fixture":
    marker = Path(__file__).resolve().parents[3] / "scripts/target/hanging.json"
    program = """
import json
import os
from pathlib import Path
import signal
import socket
import sys
import time
from uuid import uuid4

signal.signal(signal.SIGTERM, signal.SIG_IGN)
with socket.socket() as listener:
    listener.bind(("127.0.0.1", 0))
    listener.listen()
    listener.settimeout(0.1)
    marker = Path(sys.argv[1])
    temporary = marker.with_suffix(".temporary")
    cleanup = uuid4().hex
    temporary.write_text(json.dumps([os.getppid(), listener.getsockname()[1], cleanup]))
    temporary.rename(marker)
    deadline = time.monotonic() + 12
    while time.monotonic() < deadline:
        try:
            peer, _ = listener.accept()
            with peer:
                peer.settimeout(0.1)
                if peer.recv(64) == cleanup.encode():
                    break
        except TimeoutError:
            pass
"""
    child = subprocess.Popen([sys.executable, "-I", "-B", "-c", program, str(marker)],
                             stdin=subprocess.DEVNULL, stdout=subprocess.DEVNULL,
                             stderr=subprocess.DEVNULL)
    child.wait()
assert mode == b"verified service fixture"
print("query: verified claim, matching evidence {EVIDENCE}, idempotent replay")
''')
        self.git("init", "--quiet")
        self.git("add", ".")
        tree = self.git("write-tree")
        self.commit = self.git("-c", "user.name=Fixture", "-c", "user.email=fixture@example.invalid",
                               "commit-tree", tree, "-m", "local smoke fixture")
        self.git("update-ref", "HEAD", self.commit)

        versions = (self.root / "toolchain/versions.env").read_text()
        pin = re.search(r"^JDK_VERSION=([\d.]+)$", versions, re.M)[1]
        jdk = Path(self.env["SCHOLARCHAIN_TOOLS"]) / f"jdk-{pin}"
        if os.uname().sysname == "Darwin":
            jdk /= "Contents/Home"
        self.jdk_release = self.write(jdk / "release", f'IMPLEMENTOR_VERSION="Corretto-{pin}"\n')
        java = self.write(jdk / "bin/java", "#!/usr/bin/env bash\nexit 0\n")
        java.chmod(0o700)

        self.package = self.root / "scripts/target/release" / f"{self.commit}-jars-only"
        self.manifest = self.package / "package.json"
        self.jar = self.package / "services/services-example.jar"
        self.jar.parent.mkdir(parents=True)
        self.write_jar(b"verified service fixture")
        self.package_metadata = {"schemaVersion": 1, "commit": self.commit, "image": None,
                                 "jars": [self.entry(component, folder)
                                          for component, folder in ENTRIES.items()]}
        self.save_manifest()
        self.receipt = self.root / "scripts/target/smoke" / self.commit / "offline-smoke.json"

    def git(self, *args):
        return subprocess.check_output(["git", *args], cwd=self.root, env=self.env, text=True).strip()

    def write(self, path, value):
        destination = self.root / path
        destination.parent.mkdir(parents=True, exist_ok=True)
        destination.write_text(value, encoding="utf-8")
        return destination

    def write_jar(self, data):
        with ZipFile(self.jar, "w") as jar:
            jar.writestr("fixture.txt", data)

    def entry(self, component, folder):
        data = self.jar.read_bytes()
        return {"component": component, "path": f"{folder}/{component}-example.jar",
                "bytes": len(data), "sha256": hashlib.sha256(data).hexdigest()}

    def save_manifest(self):
        self.manifest.write_text(json.dumps(self.package_metadata), encoding="utf-8")

    def hanging_harness(self):
        self.write_jar(b"hanging fixture")
        self.package_metadata["jars"][-1] = self.entry("services", "services")
        self.save_manifest()
        marker = self.root / "scripts/target/hanging.json"
        self.addCleanup(self.finish_fixture, marker)
        return marker

    @staticmethod
    def finish_fixture(marker):
        if marker.exists():
            _, port, cleanup = json.loads(marker.read_bytes())
            try:
                with socket.create_connection(("127.0.0.1", port), timeout=0.1) as peer:
                    peer.sendall(cleanup.encode())
            except OSError:
                pass

    def assert_child_stopped(self, port):
        with socket.socket() as probe:
            probe.settimeout(1)
            self.assertNotEqual(probe.connect_ex(("127.0.0.1", port)), 0,
                                "packaged harness left its child listening")

    def run_smoke(self, *args):
        return subprocess.run(["bash", "scripts/smoke-test.sh", "--offline", "--jars-only", *args],
                              cwd=self.root, env=self.env, capture_output=True, text=True, timeout=10)

    def test_runs_checked_out_fixture_with_verified_copy_and_writes_immutable_receipt(self):
        result = self.run_smoke()
        self.assertEqual(result.returncode, 0, result.stderr)
        checksum = hashlib.sha256(self.manifest.read_bytes()).hexdigest()
        self.assertEqual(json.loads(result.stdout), json.loads(self.receipt.read_bytes()))
        receipt = json.loads(self.receipt.read_bytes())
        self.assertEqual(receipt["commit"], self.commit)
        self.assertEqual(receipt["evidenceId"], EVIDENCE)
        self.assertEqual(receipt["packageManifestSha256"], checksum)
        self.assertEqual(receipt["serviceJarSha256"], hashlib.sha256(self.jar.read_bytes()).hexdigest())
        self.assertEqual(receipt["mode"], "offline-local-stand-ins")
        before = self.receipt.read_bytes()
        repeated = self.run_smoke()
        self.assertNotEqual(repeated.returncode, 0)
        self.assertIn("receipt already exists", repeated.stderr)
        self.assertEqual(self.receipt.read_bytes(), before)

    def test_rejects_manifest_from_a_different_commit(self):
        self.package_metadata["commit"] = "b" * 40
        self.save_manifest()
        result = self.run_smoke()
        self.assertNotEqual(result.returncode, 0)
        self.assertIn("package manifest commit", result.stderr)
        self.assertFalse(self.receipt.exists())

    def test_rejects_a_service_jar_changed_after_packaging(self):
        self.write_jar(b"tampered service fixture")
        result = self.run_smoke()
        self.assertNotEqual(result.returncode, 0)
        self.assertIn("services assembly differs", result.stderr)
        self.assertFalse(self.receipt.exists())

    def test_failing_harness_does_not_publish_a_receipt(self):
        self.write_jar(b"different, checksummed fixture")
        self.package_metadata["jars"][-1] = self.entry("services", "services")
        self.save_manifest()
        result = self.run_smoke()
        self.assertNotEqual(result.returncode, 0)
        self.assertIn("exited 1", result.stderr)
        self.assertFalse(self.receipt.exists())

    def test_harness_timeout_reaps_leader_stops_child_and_never_publishes_receipt(self):
        marker = self.hanging_harness()
        args = SimpleNamespace(receipt=None, jars_only=True)
        unrelated = subprocess.Popen([sys.executable, "-I", "-c", "import time; time.sleep(20)"],
                                     start_new_session=True)
        try:
            with (patch.object(smoke.release, "ROOT", self.root),
                  patch.object(smoke, "HARNESS_TIMEOUT", 1),
                  patch.dict(os.environ, JAVA_HOME=str(self.jdk_release.parent))):
                with self.assertRaisesRegex(smoke.release.ReleaseError, "timed out"):
                    smoke.offline(args)
            harness, port, _ = json.loads(marker.read_bytes())
            states = subprocess.run(["ps", "-p", str(harness), "-o", "stat="], capture_output=True,
                                    text=True, timeout=2)
            self.assertEqual(states.stdout, "")
            self.assert_child_stopped(port)
            self.assertIsNone(unrelated.poll())
            self.assertFalse(self.receipt.exists())
        finally:
            unrelated.terminate()
            unrelated.wait(timeout=5)

    def assert_cancellation_cleans_harness(self, sig):
        marker = self.hanging_harness()
        process = subprocess.Popen(
            ["bash", "scripts/smoke-test.sh", "--offline", "--jars-only"], cwd=self.root,
            env=self.env, stdout=subprocess.PIPE, stderr=subprocess.PIPE, text=True,
            start_new_session=True,
        )
        try:
            deadline = monotonic() + 5
            while not marker.exists() and monotonic() < deadline and process.poll() is None:
                sleep(0.025)
            self.assertTrue(marker.exists(), "fixture child did not reach its listening state")
            _, port, _ = json.loads(marker.read_bytes())
            process.send_signal(sig)
            sleep(0.05)
            process.send_signal(sig)
            output, errors = process.communicate(timeout=7)
            self.assert_child_stopped(port)
            self.assertEqual(process.returncode, 128 + sig, errors)
            self.assertIn(sig.name, errors)
            self.assertEqual(output, "")
            self.assertFalse(self.receipt.exists())
        finally:
            if process.poll() is None:
                process.kill()
                process.communicate(timeout=2)

    def test_sigterm_cancels_the_wrapper_and_stops_the_harness_group(self):
        self.assert_cancellation_cleans_harness(signal.SIGTERM)

    def test_sigint_cancels_the_wrapper_and_stops_the_harness_group(self):
        self.assert_cancellation_cleans_harness(signal.SIGINT)

    def test_cancellation_during_spawn_reaps_the_harness_and_restores_signal_handlers(self):
        self.hanging_harness()
        popen = subprocess.Popen
        launched = []
        handlers = tuple(signal.getsignal(sig) for sig in (signal.SIGINT, signal.SIGTERM))

        def launch(*args, **kwargs):
            process = popen(*args, **kwargs)
            launched.append(process)
            signal.raise_signal(signal.SIGTERM)
            return process

        with (patch.object(smoke.release, "ROOT", self.root),
              patch.object(smoke.subprocess, "Popen", side_effect=launch)):
            with self.assertRaises(smoke.HarnessCancelled) as interrupted:
                smoke.run_harness(self.jdk_release.parent / "bin/java", self.jar)
        self.assertEqual(interrupted.exception.signum, signal.SIGTERM)
        self.assertIsNotNone(launched[0].returncode)
        self.assertEqual(tuple(signal.getsignal(sig) for sig in (signal.SIGINT, signal.SIGTERM)),
                         handlers)

    def test_rejects_unpinned_jdk(self):
        self.jdk_release.write_text('IMPLEMENTOR_VERSION="AnotherJDK"\n', encoding="utf-8")
        result = self.run_smoke()
        self.assertNotEqual(result.returncode, 0)
        self.assertIn("pinned Corretto", result.stderr)
        self.assertFalse(self.receipt.exists())

    def test_rejects_untracked_source(self):
        self.write("local-source-draft.txt", "untracked\n")
        result = self.run_smoke()
        self.assertNotEqual(result.returncode, 0)
        self.assertIn("dirty working tree", result.stderr)
        self.assertFalse(self.receipt.exists())
