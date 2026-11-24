"""Run the clean release package against local collaboration smoke stand-ins."""

import argparse
import hashlib
import os
from pathlib import Path
import re
import signal
import subprocess
import sys
from tempfile import TemporaryDirectory, TemporaryFile
from time import monotonic, sleep
from zipfile import is_zipfile

if __package__:
    from . import release_tools as release
else:
    sys.path.insert(0, str(Path(__file__).resolve().parent))
    import release_tools as release


PACKAGED_SMOKE = Path("tests/module-unit/services/packaged_smoke.py")
HARNESS_TIMEOUT = 180
TERMINATION_GRACE = 1
CANCELLATION_SIGNALS = (signal.SIGINT, signal.SIGTERM)
QUERY_PROOF = (r"^query: verified claim, matching evidence (evidence:[0-9a-f]{32}), "
               r"idempotent replay$")


class HarnessCancelled(Exception):
    def __init__(self, signum):
        self.signum = signal.Signals(signum)


def pinned_java():
    pins = (release.ROOT / "toolchain/versions.env").read_text(encoding="utf-8")
    versions = re.findall(r"^JDK_VERSION=(\d+(?:\.\d+){3,4})$", pins, re.M)
    release.require(len(versions) == 1, "expected exactly one pinned Corretto version")
    java_home = Path(os.environ.get("JAVA_HOME", "")).resolve()
    java = java_home / "bin/java"
    release.require(java.is_file() and java.resolve() == java and os.access(java, os.X_OK),
                    "install the pinned Corretto JDK")
    metadata = release.limited_bytes(java_home / "release", 32768).decode("utf-8")
    release.require(re.findall(r'^IMPLEMENTOR_VERSION="([^"]+)"$', metadata, re.M)
                    == [f"Corretto-{versions[0]}"], "install the pinned Corretto JDK")
    return java, versions[0]


def package_service(revision, jars_only):
    directory = revision + ("-jars-only" if jars_only else "")
    path = release.path_below_target(release.ROOT / release.DURABLE_TARGET / "release" / directory,
                                     durable=True)
    data = release.limited_bytes(path / "package.json")
    manifest = release.json_object(data, "release package manifest")
    release.require(set(manifest) == {"schemaVersion", "commit", "jars", "image"}
                    and type(manifest["schemaVersion"]) is int and manifest["schemaVersion"] == 1
                    and manifest["commit"] == revision, "package manifest commit or schema mismatch")
    image = manifest["image"]
    release.require(image is None if jars_only else isinstance(image, dict)
                    and image.get("tag") == f"scholarchain-services:{revision}"
                    and image.get("platform") == release.DOCKER_PLATFORM
                    and release.matches(release.IMAGE_DIGEST, image.get("configDigest")),
                    "package manifest does not match the requested package mode")
    jars = manifest["jars"]
    release.require(isinstance(jars, list) and len(jars) == len(release.JARS)
                    and all(isinstance(entry, dict) and isinstance(entry.get("component"), str)
                            for entry in jars)
                    and {entry["component"] for entry in jars} == set(release.JARS),
                    "package manifest has an invalid assembly set")
    entry = next(entry for entry in jars if entry["component"] == "services")
    release.require(set(entry) == {"component", "path", "bytes", "sha256"}
                    and release.matches(r"services/services-[a-zA-Z0-9_.-]+\.jar", entry["path"])
                    and type(entry["bytes"]) is int and 0 < entry["bytes"] <= release.ARCHIVE_LIMIT
                    and release.matches(release.SHA256, entry["sha256"]),
                    "package manifest has an invalid services entry")
    return path / entry["path"], entry, hashlib.sha256(data).hexdigest()


def receipt_destination(revision, requested, default):
    directory = release.ROOT / release.DURABLE_TARGET / "smoke" / revision
    path = requested or directory / default
    if not path.is_absolute():
        path = release.ROOT / path
    path = release.path_below_target(path, durable=True)
    release.require(path.parent == directory and release.matches(r"[a-z0-9][a-z0-9-]*\.json", path.name),
                    "smoke receipt must be a JSON file in scripts/target/smoke/<commit>/")
    release.require(not path.exists(), "smoke receipt already exists")
    return path


def publish_receipt(destination, document):
    destination.parent.mkdir(parents=True, exist_ok=True)
    with TemporaryDirectory(prefix=".receipt-", dir=destination.parent) as temporary:
        staged = Path(temporary) / destination.name
        content = release.encode_json(document)
        staged.write_bytes(content)
        try:
            os.link(staged, destination)
        except FileExistsError:
            raise release.ReleaseError("smoke receipt already exists") from None
    release.require(release.limited_bytes(destination) == content, "smoke receipt readback differs")
    release.step(f"verified smoke receipt {destination.relative_to(release.ROOT)}")
    return document


def harness_exited(process):
    # Observe termination without freeing the PID before group cleanup.
    state = os.waitid(os.P_PID, process.pid, os.WEXITED | os.WNOHANG | os.WNOWAIT)
    return state is not None and state.si_pid == process.pid


def signal_group(process, sig):
    try:
        os.killpg(process.pid, sig)
        return True
    except ProcessLookupError:
        return False
    except PermissionError:
        # Darwin reports EPERM for a group containing only an exited, unreaped leader.
        if sys.platform != "darwin" or not harness_exited(process):
            raise
        return False


def stop_harness(process, *, graceful):
    # Signal the private group while its unreaped leader still reserves the group ID.
    try:
        if graceful and signal_group(process, signal.SIGTERM):
            sleep(TERMINATION_GRACE)
    finally:
        signal_group(process, signal.SIGKILL)
        try:
            process.wait(timeout=5)
        except subprocess.TimeoutExpired:
            raise release.ReleaseError("packaged smoke harness could not be reaped") from None


def await_harness(process):
    expires = monotonic() + HARNESS_TIMEOUT
    while not harness_exited(process):
        remaining = expires - monotonic()
        release.require(remaining > 0, f"packaged smoke timed out after {HARNESS_TIMEOUT}s")
        sleep(min(remaining, 0.05))


def run_harness(java, jar):
    command = [sys.executable, "-I", "-B", str(release.ROOT / PACKAGED_SMOKE),
               "--java", str(java), "--jar", str(jar)]
    cancelled = None
    waiting = False
    previous = {}

    def cancel(signum, _):
        nonlocal cancelled, waiting
        if cancelled is None:
            cancelled = HarnessCancelled(signum)
        if waiting:
            waiting = False
            raise cancelled

    try:
        for sig in CANCELLATION_SIGNALS:
            previous[sig] = signal.signal(sig, cancel)
        with TemporaryFile() as output:
            if cancelled is not None:
                raise cancelled
            # During creation and cleanup, record signals without interrupting those operations.
            process = subprocess.Popen(
                command, cwd=release.ROOT, start_new_session=True, stdin=subprocess.DEVNULL,
                stdout=output, stderr=subprocess.DEVNULL,
                env={"PATH": os.defpath, "NO_PROXY": "127.0.0.1,localhost"},
            )
            exited = False
            try:
                try:
                    waiting = True
                    if cancelled is not None:
                        raise cancelled
                    await_harness(process)
                    exited = True
                finally:
                    waiting = False
            finally:
                stop_harness(process, graceful=not exited or cancelled is not None)
            if cancelled is not None:
                raise cancelled
            release.require(process.returncode == 0, f"packaged smoke exited {process.returncode}")
            output.seek(0)
            result = output.read(release.INDEX_LIMIT + 1)
            release.require(len(result) <= release.INDEX_LIMIT, "packaged smoke output is oversized")
            return result.decode("utf-8")
    finally:
        mask = signal.pthread_sigmask(signal.SIG_BLOCK, CANCELLATION_SIGNALS)
        try:
            for sig, handler in previous.items():
                signal.signal(sig, handler)
        finally:
            signal.pthread_sigmask(signal.SIG_SETMASK, mask)


def offline(args):
    revision = release.clean_commit()
    destination = receipt_destination(revision, args.receipt, "offline-smoke.json")
    jar, entry, manifest_sha = package_service(revision, args.jars_only)
    java, jdk_version = pinned_java()
    release.step("run packaged collaboration smoke with loopback stand-ins")
    with TemporaryDirectory(prefix="scholarchain-offline-smoke-") as temporary:
        copy = Path(temporary) / jar.name
        actual = release.inventory_file(jar, copy, maximum=release.ARCHIVE_LIMIT)
        release.require(actual == {"sha256": entry["sha256"], "bytes": entry["bytes"]}
                        and is_zipfile(copy), "services assembly differs from the package manifest")
        output = run_harness(java, copy)
    evidence = re.findall(QUERY_PROOF, output, re.M)
    release.require(len(evidence) == 1, "packaged smoke did not report exactly one verified evidence ID")
    release.require(release.clean_commit() == revision, "Git revision changed during offline smoke")
    return publish_receipt(destination, {
        "schemaVersion": 1, "commit": revision, "mode": "offline-local-stand-ins",
        "packageManifestSha256": manifest_sha, "serviceJarSha256": actual["sha256"],
        "jdkVersion": jdk_version, "evidenceId": evidence[0], "status": "succeeded",
    })


def main(argv=None):
    parser = argparse.ArgumentParser(prog="bash scripts/smoke-test.sh --offline",
                                     description="Test the clean checkout's local service package.")
    parser.add_argument("--jars-only", action="store_true", help="use the JAR-only package")
    parser.add_argument("--receipt", type=Path, help="new JSON file under scripts/target/smoke/<commit>")
    args = parser.parse_args(argv)
    try:
        sys.stdout.write(release.encode_json(offline(args)).decode("ascii"))
    except HarnessCancelled as error:
        release.step(f"smoke cancelled by {error.signum.name}")
        return 128 + error.signum
    except (release.ReleaseError, OSError, UnicodeError) as error:
        reason = str(error) if isinstance(error, release.ReleaseError) else "local input/output failed"
        release.step(f"smoke failed: {reason}")
        return 1
    return 0


if __name__ == "__main__":
    sys.exit(main())
