"""Serialize sbt across ScholarChain worktrees on this machine."""

from contextlib import contextmanager
import ctypes
import fcntl
from functools import lru_cache
import os
from pathlib import Path
import signal
import stat
import subprocess
import sys
import time


LOCK_PATH = Path("/tmp/scholarchain-sbt.lock")
CRITICAL_WAIT_SECONDS = 600


def say(message):
    print(f"==> locked-check: {message}", file=sys.stderr, flush=True)


def live(pid):
    try:
        os.kill(pid, 0)
    except ProcessLookupError:
        return False
    except PermissionError:
        return True
    # A zombie can still pass kill(pid, 0). Both Darwin and Linux ps report
    # that state with a leading Z. An unavailable or failed probe is inconclusive.
    try:
        status = subprocess.run(
            ["/bin/ps", "-o", "stat=", "-p", str(pid)],
            capture_output=True, text=True, timeout=1,
        )
    except (OSError, subprocess.TimeoutExpired):
        return True
    return status.returncode != 0 or not status.stdout.strip().startswith("Z")


@lru_cache(maxsize=1)
def mac_sysctl():
    read = ctypes.CDLL(None, use_errno=True).sysctlbyname
    read.argtypes = (
        ctypes.c_char_p, ctypes.c_void_p, ctypes.POINTER(ctypes.c_size_t),
        ctypes.c_void_p, ctypes.c_size_t,
    )
    read.restype = ctypes.c_int
    return read


def mac_memory_pressure():
    if sys.platform != "darwin":
        return "normal"
    # Read the kernel level in-process so starting another process cannot
    # consume the time left on the critical-pressure deadline.
    level = ctypes.c_int()
    size = ctypes.c_size_t(ctypes.sizeof(level))
    result = mac_sysctl()(
        b"kern.memorystatus_vm_pressure_level", ctypes.byref(level), ctypes.byref(size),
        None, 0,
    )
    if result != 0:
        error = ctypes.get_errno()
        raise OSError(error, f"reading macOS memory pressure: {os.strerror(error)}")
    levels = {1: "normal", 2: "warn", 4: "critical"}
    if size.value != ctypes.sizeof(level) or level.value not in levels:
        raise ValueError(f"invalid macOS memory pressure level: {level.value}")
    return levels[level.value]


class BuildQueue:
    def __init__(self, path, state, guard, lease):
        self.path = path
        self.state = state
        self.guard = guard
        self.lease = lease
        self.ticket = None
        self.acquired = False

    @contextmanager
    def coordinated(self):
        fcntl.flock(self.guard, fcntl.LOCK_EX)
        try:
            yield
        finally:
            fcntl.flock(self.guard, fcntl.LOCK_UN)

    def waiters(self):
        waiting = []
        for path in sorted(self.state.glob("ticket-*")):
            pid = int(path.name.rsplit("-", 1)[1])
            if live(pid):
                waiting.append(path)
            else:
                path.unlink()
        return waiting

    def enqueue(self):
        with self.coordinated():
            waiting = self.waiters()
            number = int(waiting[-1].name.split("-")[1]) + 1 if waiting else 1
            pid = os.getpid()
            self.ticket = self.state / f"ticket-{number:020}-{pid}"
            self.ticket.write_text(f"{pid}\n")

    def try_claim(self):
        try:
            fcntl.flock(self.lease, fcntl.LOCK_EX | fcntl.LOCK_NB)
        except BlockingIOError:
            return False
        try:
            if not self.clear_dead_holder():
                return False
            # Publish the PID atomically. The old mkdir-based lock also excludes this.
            try:
                os.link(self.ticket, self.path)
            except FileExistsError:
                return False
            self.acquired = True
            self.ticket.unlink()
            return True
        finally:
            if not self.acquired:
                fcntl.flock(self.lease, fcntl.LOCK_UN)

    def clear_dead_holder(self):
        try:
            metadata = self.path.lstat()
        except FileNotFoundError:
            return True
        if metadata.st_uid != os.geteuid():
            return False
        if stat.S_ISDIR(metadata.st_mode):
            # An older mkdir lock without a recorded PID cannot be reclaimed safely.
            marker = self.path / "pid"
        else:
            marker = self.path
        try:
            if not stat.S_ISREG(marker.lstat().st_mode):
                return False
            pid = int(marker.read_text())
        except (FileNotFoundError, ValueError):
            return False
        if pid <= 0 or live(pid):
            return False
        if marker != self.path:
            if list(self.path.iterdir()) != [marker]:
                return False
            marker.unlink()
            self.path.rmdir()
        else:
            marker.unlink()
        say(f"cleared stale lock (pid {pid})")
        return True

    def release(self):
        with self.coordinated():
            if self.ticket is not None:
                self.ticket.unlink(missing_ok=True)
            if self.acquired:
                self.path.unlink()
        # Closing the descriptor releases the kernel lease once the build exits.


def run(args, root, lock_path, pressure, poll_interval=5):
    state = lock_path.with_name(f"{lock_path.name}.queue")
    state.mkdir(mode=0o700, exist_ok=True)
    metadata = state.lstat()
    if not stat.S_ISDIR(metadata.st_mode) or metadata.st_uid != os.geteuid():
        raise ValueError(f"unexpected queue directory: {state}")

    child = None
    received = 0

    def handle_signal(number, _frame):
        nonlocal received
        received = number
        if child is not None:
            try:
                # A JVM handles SIGQUIT with a thread dump and keeps running.
                build_signal = signal.SIGTERM if number == signal.SIGQUIT else number
                os.killpg(child.pid, build_signal)
            except ProcessLookupError:
                pass

    for number in (signal.SIGINT, signal.SIGTERM, signal.SIGHUP, signal.SIGQUIT):
        signal.signal(number, handle_signal)

    # These two files stay in place so every caller locks the same inodes.
    with (state / "guard").open("a") as guard, (state / "lease").open("a") as lease:
        queue = BuildQueue(lock_path, state, guard, lease)
        try:
            queue.enqueue()
            last_position = None
            while not received:
                with queue.coordinated():
                    position = queue.waiters().index(queue.ticket) + 1
                    if position != last_position:
                        say(f"queue position {position}")
                        last_position = position
                    if position == 1 and queue.try_claim():
                        break
                time.sleep(poll_interval)
            deadline = None
            while not received:
                if deadline is not None and time.monotonic() >= deadline:
                    say("memory critical for 10 min, running anyway")
                    break
                try:
                    level = pressure()
                except (TimeoutError, subprocess.TimeoutExpired):
                    if deadline is None:
                        raise
                    level = "critical"
                if level != "critical":
                    break
                if deadline is None:
                    deadline = time.monotonic() + CRITICAL_WAIT_SECONDS
                    say("waiting for memory pressure: critical")
                remaining = deadline - time.monotonic()
                if remaining > 0 and not received:
                    time.sleep(min(poll_interval, remaining))
            if received:
                return 128 + received

            say(f"build slot acquired (pid {os.getpid()})")
            # The child also keeps the lease if the queue process is killed.
            child = subprocess.Popen(
                ["bash", "-e", "-c", 'source toolchain/env.sh\nexec sbt "$@"',
                 "locked-check", *args],
                cwd=root, start_new_session=True, pass_fds=(lease.fileno(),),
            )
            if received:
                handle_signal(received, None)
            status = child.wait()
            return 128 + received if received else (128 - status if status < 0 else status)
        finally:
            queue.release()


if __name__ == "__main__":
    try:
        root = Path(__file__).resolve().parents[2]
        status = run(sys.argv[1:], root, LOCK_PATH, mac_memory_pressure)
    except (OSError, subprocess.SubprocessError, ValueError) as error:
        say(str(error))
        status = 1
    raise SystemExit(status)
