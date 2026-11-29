import json
import os
from pathlib import Path
import signal
import subprocess
import sys
import tempfile
import time
import unittest


LIBRARY = Path(__file__).resolve().parents[1] / "lib" / "locked_check.py"
DRIVER = """
import ctypes
import errno
from pathlib import Path
import runpy
import subprocess
import sys
from types import SimpleNamespace
from unittest.mock import patch

library, fixture, *args = sys.argv[1:]
root = Path(fixture)
runner = runpy.run_path(library)
clock_path = root / 'clock'
start_time = 1234.5


class FixtureClock:
    def monotonic(self):
        return float(clock_path.read_text())

    def sleep(self, delay):
        now = self.monotonic() + delay
        clock_path.write_text(str(now))
        if now - start_time > 600:
            raise AssertionError('memory wait exceeded 600 seconds')


def pressure(timeout=5):
    relief = root / 'relief-after'
    if args[0] == 'probe-timeout' and float(clock_path.read_text()) - start_time == 7:
        raise subprocess.TimeoutExpired('sysctl', timeout)
    if relief.exists() and float(clock_path.read_text()) - start_time >= float(relief.read_text()):
        return 'warn'
    return (root / 'pressure').read_text().strip()


def run(probe, interval):
    return runner['run'](args, root, root / 'sbt.lock', probe, poll_interval=interval)


if clock_path.exists():
    runner['run'].__globals__['time'] = FixtureClock()

if args[0].startswith('native-'):
    native_level = {'native-cutoff': 4, 'native-invalid': 3, 'native-missing': None}[args[0]]
    real_run = subprocess.run

    def run_with_spawn_delay(command, *positional, **options):
        if command[0] != '/usr/sbin/sysctl':
            return real_run(command, *positional, **options)
        if native_level is None:
            raise subprocess.CalledProcessError(1, command)
        if clock_path.exists() and float(clock_path.read_text()) - start_time >= 598:
            clock_path.write_text(str(float(clock_path.read_text()) + 3 + options['timeout']))
            raise subprocess.TimeoutExpired(command, options['timeout'])
        return subprocess.CompletedProcess(command, 0, stdout=f'{native_level}\\n')

    def sysctlbyname(_name, buffer, _size, _new, _new_size):
        if native_level is None:
            ctypes.set_errno(errno.ENOENT)
            return -1
        ctypes.cast(buffer, ctypes.POINTER(ctypes.c_int)).contents.value = native_level
        return 0

    with patch.object(sys, 'platform', 'darwin'), \\
            patch.object(subprocess, 'run', run_with_spawn_delay), \\
            patch.object(ctypes, 'CDLL', return_value=SimpleNamespace(sysctlbyname=sysctlbyname)):
        status = run(runner['mac_memory_pressure'], 13)
else:
    status = run(pressure, 7 if clock_path.exists() else 0.025)
raise SystemExit(status)
"""
FAKE_SBT = """#!/usr/bin/env python3
import json
import os
from pathlib import Path
import signal
import sys
import time

root = Path.cwd()
name = sys.argv[1]
if name == 'quitting':
    signal.signal(signal.SIGQUIT, signal.SIG_IGN)
with (root / 'starts').open('a') as stream:
    stream.write(name + '\\n')
(root / ('arguments-' + name)).write_text(json.dumps(sys.argv[2:]))
(root / ('toolchain-' + name)).write_text(os.environ['QUEUE_TEST_TOOLCHAIN'])
while (root / ('pause-' + name)).exists():
    time.sleep(0.01)
raise SystemExit(23 if name == 'failed' else 0)
"""


class LockedCheckTest(unittest.TestCase):
    def setUp(self):
        if not LIBRARY.is_file():
            self.fail("C23 queue runner is missing")
        fixture = tempfile.TemporaryDirectory()
        self.addCleanup(fixture.cleanup)
        self.root = Path(fixture.name)
        self.lock = self.root / "sbt.lock"
        self.pressure = self.root / "pressure"
        self.pressure.write_text("normal")
        toolchain = self.root / "toolchain"
        toolchain.mkdir()
        (toolchain / "env.sh").write_text(
            'export PATH="${PWD}/bin:${PATH}"\nexport QUEUE_TEST_TOOLCHAIN=sourced\n'
        )
        bin_dir = self.root / "bin"
        bin_dir.mkdir()
        fake_sbt = bin_dir / "sbt"
        fake_sbt.write_text(FAKE_SBT)
        fake_sbt.chmod(0o700)

    def start(self, name, *args):
        with (self.root / f"log-{name}").open("w") as log:
            process = subprocess.Popen(
                [sys.executable, "-B", "-c", DRIVER, LIBRARY, self.root, name, *args],
                stdout=log,
                stderr=subprocess.STDOUT,
                start_new_session=True,
            )
        self.addCleanup(self.stop, process)
        return process

    def stop(self, process):
        if process.poll() is None:
            process.terminate()
            try:
                process.wait(timeout=5)
            except subprocess.TimeoutExpired:
                process.kill()
                process.wait(timeout=5)

    def log(self, name):
        return (self.root / f"log-{name}").read_text()

    def starts(self):
        path = self.root / "starts"
        return path.read_text().splitlines() if path.exists() else []

    def await_condition(self, condition, name):
        deadline = time.monotonic() + 5
        while time.monotonic() < deadline:
            if condition():
                return
            time.sleep(0.01)
        self.fail(f"timed out waiting for {name}: {self.log(name)}")

    def test_waiters_show_position_and_start_in_fifo_order(self):
        pause = self.root / "pause-first"
        pause.touch()
        first = self.start("first")
        self.await_condition(lambda: self.starts() == ["first"], "first")
        self.assertEqual(first.pid, int(self.lock.read_text()))

        second = self.start("second")
        self.await_condition(lambda: "position 1" in self.log("second"), "second")
        third = self.start("third")
        self.await_condition(lambda: "position 2" in self.log("third"), "third")
        self.assertEqual(["first"], self.starts())

        pause.unlink()
        for process in (first, second, third):
            self.assertEqual(0, process.wait(timeout=5))
        self.assertEqual(["first", "second", "third"], self.starts())
        self.assertFalse(self.lock.exists())

    def test_clears_a_lock_from_a_dead_holder(self):
        dead = subprocess.Popen([sys.executable, "-c", "pass"])
        self.assertEqual(0, dead.wait(timeout=5))
        self.lock.write_text(f"{dead.pid}\n")

        process = self.start("after-stale-lock")
        self.assertEqual(0, process.wait(timeout=5), self.log("after-stale-lock"))
        self.assertIn("cleared stale lock", self.log("after-stale-lock"))
        self.assertEqual(["after-stale-lock"], self.starts())
        self.assertFalse(self.lock.exists())

    def test_warning_starts_immediately(self):
        self.pressure.write_text("warn")
        clock = self.root / "clock"
        clock.write_text("1234.5")
        process = self.start("warn")

        self.assertEqual(0, process.wait(timeout=5), self.log("warn"))
        self.assertEqual(["warn"], self.starts())
        self.assertEqual(1234.5, float(clock.read_text()))
        self.assertNotIn("waiting for memory pressure", self.log("warn"))
        self.assertFalse(self.lock.exists())

    def test_persistent_critical_pressure_starts_at_the_absolute_deadline(self):
        self.pressure.write_text("critical")
        clock = self.root / "clock"
        clock.write_text("1234.5")
        process = self.start("critical")

        self.assertEqual(0, process.wait(timeout=5), self.log("critical"))
        self.assertEqual(["critical"], self.starts())
        self.assertEqual(1834.5, float(clock.read_text()))
        self.assertIn("waiting for memory pressure: critical", self.log("critical"))
        self.assertIn("memory critical for 10 min, running anyway", self.log("critical"))
        self.assertFalse(self.lock.exists())

    def test_critical_pressure_can_clear_before_the_deadline(self):
        self.pressure.write_text("critical")
        clock = self.root / "clock"
        clock.write_text("1234.5")
        (self.root / "relief-after").write_text("21")
        process = self.start("relieved")

        self.assertEqual(0, process.wait(timeout=5), self.log("relieved"))
        self.assertEqual(["relieved"], self.starts())
        self.assertEqual(1255.5, float(clock.read_text()))
        self.assertIn("waiting for memory pressure: critical", self.log("relieved"))
        self.assertNotIn("running anyway", self.log("relieved"))
        self.assertFalse(self.lock.exists())

    def test_probe_timeout_during_critical_wait_preserves_the_deadline(self):
        self.pressure.write_text("critical")
        clock = self.root / "clock"
        clock.write_text("1234.5")
        process = self.start("probe-timeout")

        self.assertEqual(0, process.wait(timeout=5), self.log("probe-timeout"))
        self.assertEqual(["probe-timeout"], self.starts())
        self.assertEqual(1834.5, float(clock.read_text()))
        self.assertEqual(1, self.log("probe-timeout").count(
            "memory critical for 10 min, running anyway"
        ))
        self.assertFalse(self.lock.exists())

    def test_macos_probe_does_not_spawn_past_the_critical_deadline(self):
        clock = self.root / "clock"
        clock.write_text("1234.5")
        process = self.start("native-cutoff")

        self.assertEqual(0, process.wait(timeout=5), self.log("native-cutoff"))
        self.assertEqual(["native-cutoff"], self.starts())
        self.assertEqual(1834.5, float(clock.read_text()))
        self.assertIn("memory critical for 10 min, running anyway", self.log("native-cutoff"))
        self.assertFalse(self.lock.exists())

    def test_unavailable_or_invalid_initial_pressure_prevents_build(self):
        for name in ("native-missing", "native-invalid"):
            with self.subTest(name=name):
                process = self.start(name)
                self.assertEqual(1, process.wait(timeout=5), self.log(name))
                self.assertEqual([], self.starts())
                self.assertFalse(self.lock.exists())

    def test_term_during_critical_wait_releases_without_starting(self):
        self.pressure.write_text("critical")
        process = self.start("stopped")
        self.await_condition(lambda: "waiting for memory pressure: critical" in self.log("stopped"),
                             "stopped")

        process.terminate()
        self.assertEqual(128 + signal.SIGTERM, process.wait(timeout=5), self.log("stopped"))
        self.assertEqual([], self.starts())
        self.assertNotIn("running anyway", self.log("stopped"))
        self.assertFalse(self.lock.exists())

    def test_returns_sbt_status_and_releases_after_failure(self):
        args = ["-Dsbt.task.cpus=1", "core/testOnly *Example"]
        failed = self.start("failed", *args)
        self.assertEqual(23, failed.wait(timeout=5), self.log("failed"))
        self.assertEqual(args, json.loads((self.root / "arguments-failed").read_text()))
        self.assertEqual("sourced", (self.root / "toolchain-failed").read_text())
        self.assertFalse(self.lock.exists())

        next_process = self.start("after-failure")
        self.assertEqual(0, next_process.wait(timeout=5), self.log("after-failure"))
        self.assertEqual(["failed", "after-failure"], self.starts())

    def test_removes_a_killed_waiter_and_releases_on_term(self):
        (self.root / "pause-first").touch()
        first = self.start("first")
        self.await_condition(lambda: self.starts() == ["first"], "first")
        dropped = self.start("dropped")
        self.await_condition(lambda: "position 1" in self.log("dropped"), "dropped")
        next_process = self.start("next")
        self.await_condition(lambda: "position 2" in self.log("next"), "next")

        dropped.kill()
        self.assertEqual(-signal.SIGKILL, dropped.wait(timeout=5))
        self.await_condition(lambda: "position 1" in self.log("next"), "next")
        first.terminate()
        self.assertEqual(128 + signal.SIGTERM, first.wait(timeout=5))
        self.assertEqual(0, next_process.wait(timeout=5), self.log("next"))
        self.assertEqual(["first", "next"], self.starts())
        self.assertFalse(self.lock.exists())

    def test_keeps_the_lease_while_a_killed_holders_build_is_live(self):
        pause = self.root / "pause-first"
        pause.touch()
        self.addCleanup(pause.unlink, missing_ok=True)
        first = self.start("first")
        self.await_condition(lambda: self.starts() == ["first"], "first")
        first.kill()
        self.assertEqual(-signal.SIGKILL, first.wait(timeout=5))

        next_process = self.start("next")
        self.await_condition(lambda: "position 1" in self.log("next"), "next")
        self.assertEqual(["first"], self.starts())
        self.assertEqual(first.pid, int(self.lock.read_text()))

        pause.unlink()
        self.assertEqual(0, next_process.wait(timeout=5), self.log("next"))
        self.assertIn("cleared stale lock", self.log("next"))
        self.assertEqual(["first", "next"], self.starts())
        self.assertFalse(self.lock.exists())

    def test_quit_terminates_the_build_before_releasing_its_slot(self):
        pause = self.root / "pause-quitting"
        pause.touch()
        self.addCleanup(pause.unlink, missing_ok=True)
        first = self.start("quitting")
        self.await_condition(lambda: self.starts() == ["quitting"], "quitting")
        next_process = self.start("next")
        self.await_condition(lambda: "position 1" in self.log("next"), "next")

        first.send_signal(signal.SIGQUIT)
        self.assertEqual(128 + signal.SIGQUIT, first.wait(timeout=5))
        self.assertEqual(0, next_process.wait(timeout=5), self.log("next"))
        self.assertEqual(["quitting", "next"], self.starts())
        self.assertTrue(pause.exists())
        self.assertFalse(self.lock.exists())

    def test_removes_an_exited_waiter_before_its_parent_reaps_it(self):
        pause = self.root / "pause-first"
        pause.touch()
        first = self.start("first")
        self.await_condition(lambda: self.starts() == ["first"], "first")
        dropped = self.start("dropped")
        self.await_condition(lambda: "position 1" in self.log("dropped"), "dropped")
        next_process = self.start("next")
        self.await_condition(lambda: "position 2" in self.log("next"), "next")

        dropped.kill()
        os.waitid(os.P_PID, dropped.pid, os.WEXITED | os.WNOWAIT)
        pause.unlink()
        self.assertEqual(0, first.wait(timeout=5))
        self.await_condition(lambda: "position 1" in self.log("next"), "next")
        self.assertEqual(0, next_process.wait(timeout=5), self.log("next"))
        self.assertEqual(-signal.SIGKILL, dropped.wait(timeout=5))
        self.assertEqual(["first", "next"], self.starts())


if __name__ == "__main__":
    unittest.main()
