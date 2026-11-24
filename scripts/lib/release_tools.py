"""Local checks, packages, and verified evidence for a ScholarChain release."""

import argparse
from contextlib import contextmanager
import fcntl
import hashlib
import json
import os
from pathlib import Path, PurePosixPath
import re
import stat
import struct
import subprocess
import sys
from tempfile import TemporaryDirectory
from zipfile import is_zipfile
import zlib


ROOT = Path(__file__).resolve().parents[2]
COURSE = "infra/terraform/environments/course"
COMMIT = r"[0-9a-f]{40}"
SHA256 = r"[0-9a-f]{64}"
RUN_ID = r"[a-z0-9][a-z0-9-]{0,47}"
IMAGE_DIGEST = rf"sha256:{SHA256}"
DOCKER_PLATFORM = "linux/arm64"
CONTROL_JSON = (".agents/models.json", ".claude/settings.json", ".codex/hooks.json",
                ".mcp.json")
JSON_SCHEMA = "https://json-schema.org/draft/2020-12/schema"
BUILD_TARGET = Path("target")
DURABLE_TARGET = Path("scripts/target")
RELEASE_CHECK_SCHEMA = Path(__file__).with_name("release_schema_check.py")
RELEASE_WRAPPERS = ("scripts/archive-evidence.sh", "scripts/check.sh", "scripts/package.sh",
                    "scripts/smoke-test.sh")
JARS = {"hadoop": "jobs", "entityResolution": "jobs", "sparkAnalytics": "jobs",
        "services": "services"}
MANIFEST = "archive-manifest.json"
OUTCOMES = {"succeeded", "failed", "not-started"}
FILE_LIMIT = 64 * 1024 * 1024
ARCHIVE_LIMIT = 256 * 1024 * 1024
INDEX_LIMIT = 512 * 1024
ARTIFACT_LIMIT = 512
PNG_HEADER = b"\x89PNG\r\n\x1a\n"
PNG_MODES = {0: (1, {1, 2, 4, 8, 16}), 2: (3, {8, 16}), 3: (1, {1, 2, 4, 8}),
             4: (2, {8, 16}), 6: (4, {8, 16})}
PNG_PASSES = ((0, 0, 8, 8), (4, 0, 8, 8), (0, 4, 4, 8), (2, 0, 4, 4),
              (0, 2, 2, 4), (1, 0, 2, 2), (0, 1, 1, 2))
ARTIFACT_TYPES = {
    "test-report": {".json", ".xml", ".log", ".txt"},
    "plan-checksum": {".json", ".sha256"},
    "image-digests": {".json", ".sha256"},
    "run-manifest": {".json", ".jsonl", ".ndjson"},
    "cloudwatch-metrics": {".json", ".csv"},
    "experiment-output": {".json", ".jsonl", ".ndjson", ".csv", ".txt", ".png"},
    "release-metadata": {".json"},
    "dashboard-definition": {".json"},
    "dashboard-screenshot": {".png"},
}
DASHBOARDS = {"dashboard-definition", "dashboard-screenshot"}
SENSITIVE_PATH = re.compile(
    r"(^|[./_-])(?:tfstate|tfplan|tfvars|credentials?|secrets?|passwd|password|token|"
    r"id_rsa|id_ed25519)(?=$|[./_-])", re.IGNORECASE,
)


class ReleaseError(RuntimeError):
    """A release check or evidence precondition failed."""


def require(condition, message):
    if not condition:
        raise ReleaseError(message)


def matches(pattern, value):
    return isinstance(value, str) and re.fullmatch(pattern, value) is not None


def step(message):
    print(f"==> release: {message}", file=sys.stderr, flush=True)


def run(args, *, timeout=60, env=None, capture=False):
    """Run a trusted tool without shell interpolation or printing captured data."""
    try:
        result = subprocess.run(args, cwd=ROOT, env=env, check=False, stdin=subprocess.DEVNULL,
                                text=True, capture_output=capture, timeout=timeout)
    except subprocess.TimeoutExpired:
        raise ReleaseError(f"{args[0]} timed out after {timeout}s") from None
    except OSError:
        raise ReleaseError(f"could not start {args[0]}") from None
    require(result.returncode == 0, f"{args[0]} exited {result.returncode}")
    return result.stdout.rstrip("\n") if capture else ""


def git_environment():
    return {key: value for key, value in os.environ.items() if not key.startswith("GIT_")}


def git(args):
    return run(["git", *args], env=git_environment(), capture=True)


def json_object(data, label):
    def unique(pairs):
        result = dict(pairs)
        if len(result) != len(pairs):
            raise ValueError("duplicate key")
        return result

    def invalid_number(_):
        raise ValueError("non-finite number")

    try:
        value = json.loads(data, object_pairs_hook=unique, parse_constant=invalid_number)
    except (TypeError, ValueError, RecursionError):
        raise ReleaseError(f"invalid JSON in {label}") from None
    require(isinstance(value, dict), f"expected an object in {label}")
    return value


def encode_json(document):
    return (json.dumps(document, indent=2, sort_keys=True, ensure_ascii=True) + "\n").encode()


def terraform_check(terraform, env):
    config = (ROOT / COURSE / "versions.tf").read_text(encoding="utf-8")
    versions = re.findall(r'^\s*required_version\s*=\s*"= (\d+\.\d+\.\d+)"\s*$', config, re.M)
    require(len(versions) == 1, "expected an exact Terraform version pin")
    version = json_object(run([terraform, "version", "-json"], env=env, capture=True),
                          "Terraform version").get("terraform_version")
    require(version == versions[0], f"Terraform {versions[0]} is required")
    run([terraform, "fmt", "-check", "-recursive", "infra/terraform"], env=env)
    # Fresh working data prevents an earlier live backend initialization being reused.
    with TemporaryDirectory(prefix="scholarchain-tf-check-") as work:
        offline = {**env, "TF_DATA_DIR": work}
        course = [terraform, f"-chdir={COURSE}"]
        run(course + ["init", "-backend=false", "-input=false", "-lockfile=readonly",
                      "-no-color"], env=offline, timeout=240)
        run(course + ["validate", "-no-color"], env=offline, timeout=120)


def check(terraform, clean):
    step("validate agent files and generated adapters")
    run(["bash", ".claude/hooks/validate-agent-files.sh"], timeout=180)
    run(["bash", ".agents/render.sh", "--check"], timeout=90)
    for path in CONTROL_JSON:
        json_object((ROOT / path).read_bytes(), path)

    step("check tracked shell syntax and published JSON schemas")
    tracked = git(["ls-files", "-z", "--", "*.sh", ".agents/githooks/pre-commit"])
    for path in sorted(set(filter(None, tracked.split("\0"))).union(RELEASE_WRAPPERS)):
        run(["bash", "-n", "--", path])
    schemas = sorted((ROOT / "prompts/schemas").glob("*.json"))
    schemas += sorted((ROOT / "modules/entity-resolution/src/main/resources").rglob("*.schema.json"))
    require(schemas, "no published JSON schemas found")
    run(["uv", "run", "--no-project", "--no-python-downloads", "--script",
         str(RELEASE_CHECK_SCHEMA), *(str(path.relative_to(ROOT)) for path in schemas)],
        env={**git_environment(), "PYTHONDONTWRITEBYTECODE": "1"}, timeout=180)

    step("validate pinned Terraform without a backend")
    environment = {key: os.environ[key] for key in os.environ
                   if not key.startswith(("AWS_", "TF_CLI_ARGS", "TF_VAR_"))
                   and key not in {"TF_DATA_DIR", "TF_WORKSPACE"}}
    environment.update(TF_IN_AUTOMATION="1", TF_INPUT="0")
    terraform_check(terraform, environment)

    step("run offline operations tests")
    scratch = ROOT / BUILD_TARGET
    require(not scratch.is_symlink(), "check scratch directory must not be a symbolic link")
    scratch.mkdir(exist_ok=True)
    run(["python3", "-B", "-m", "unittest", "discover", "-s", "scripts/tests"], timeout=300,
        env={**environment, "SC_TERRAFORM": terraform, "SC_RUN_SPARK_REPLAY": "0"})
    step("run Scala format, compile, tests, and wire contracts through the build queue")
    tasks = ["clean", "check"] if clean else ["check"]
    run(["bash", "scripts/locked-check.sh", *tasks], timeout=2400)
    step("offline check passed")


def clean_commit():
    require(Path(git(["rev-parse", "--show-toplevel"])) == ROOT,
            "Git top-level must match the release script checkout")
    require(not git(["status", "--porcelain", "--untracked-files=all"]),
            "dirty working tree")
    revision = git(["rev-parse", "HEAD"])
    require(matches(COMMIT, revision), "expected a full Git commit SHA")
    return revision


def path_below_target(path, *, durable=False):
    targets = (DURABLE_TARGET,) if durable else (BUILD_TARGET, DURABLE_TARGET)
    absolute = Path(os.path.abspath(path))
    require(any(absolute.is_relative_to(ROOT / target) and absolute != ROOT / target
                for target in targets), "expected a dedicated release or build output path")
    require(absolute.resolve() == absolute and not absolute.is_symlink(),
            "target path must not traverse symbolic links")
    return absolute


@contextmanager
def local_file(path):
    require(path.resolve() == path and not path.is_symlink(), "expected a regular file")
    try:
        descriptor = os.open(path, os.O_RDONLY | os.O_NOFOLLOW | os.O_NONBLOCK)
    except OSError:
        raise ReleaseError(f"cannot open local file: {path.name}") from None
    with os.fdopen(descriptor, "rb") as source:
        require(stat.S_ISREG(os.fstat(source.fileno()).st_mode), "expected a regular file")
        yield source


def limited_bytes(path, maximum=INDEX_LIMIT):
    with local_file(path) as source:
        data = source.read(maximum + 1)
    require(len(data) <= maximum, f"local file exceeds size limit: {path.name}")
    return data


def inventory_file(path, destination=None, maximum=FILE_LIMIT):
    with local_file(path) as source:
        if destination is None:
            return copy_digest(source, None, maximum, path.name)
        destination.parent.mkdir(parents=True, exist_ok=True)
        with destination.open("xb") as output:
            return copy_digest(source, output, maximum, path.name)


def copy_digest(source, output, maximum, label):
    digest = hashlib.sha256()
    size = 0
    for block in iter(lambda: source.read(1024 * 1024), b""):
        size += len(block)
        require(size <= maximum, f"local file exceeds size limit: {label}")
        digest.update(block)
        if output is not None:
            output.write(block)
    return {"sha256": digest.hexdigest(), "bytes": size}


def docker_preflight():
    if host := os.environ.get("DOCKER_HOST"):
        require(host.startswith("unix:///"), "package requires a local Docker daemon")
    context = run(["docker", "context", "inspect"], capture=True)
    try:
        current = json.loads(context)[0]
        name = current["Name"]
        endpoint = current["Endpoints"]["docker"]["Host"]
    except (ValueError, TypeError, KeyError, IndexError):
        raise ReleaseError("could not identify the local Docker context") from None
    require(matches(r"[a-zA-Z0-9_.-]+", name) and isinstance(endpoint, str)
            and endpoint.startswith("unix:///"),
            "package requires a local Docker daemon")
    run(["docker", "info", "--format", "{{.ServerVersion}}"], timeout=30, capture=True)
    run(["docker", "buildx", "version"], timeout=30, capture=True)
    builder = run(["docker", "buildx", "inspect", name], capture=True)
    require(re.search(r"^Driver:\s+docker\s*$", builder, re.M) and
            re.findall(r"^Endpoint:\s+([^\s]+)\s*$", builder, re.M) == [name],
            "package needs the Docker builder tied to the local daemon")
    return name


def image_package(staging, service_jar, revision, builder):
    tag = f"scholarchain-services:{revision}"
    metadata = staging / "build-metadata.json"
    context = staging / "docker"
    timestamp = git(["show", "-s", "--format=%ct", revision])
    require(matches(r"[0-9]{1,10}", timestamp), "invalid release commit timestamp")
    for source, name in ((ROOT / "docker/services/Dockerfile", "Dockerfile"),
                         (service_jar, "app.jar")):
        path = context / name
        inventory_file(source, path)
        os.utime(path, (int(timestamp), int(timestamp)))
    run(["docker", "buildx", "build", "--builder", builder, "--load", "--platform", DOCKER_PLATFORM, "--network",
         "none", "--provenance=false", "--sbom=false", "--metadata-file", str(metadata),
         "--build-arg", f"SOURCE_DATE_EPOCH={timestamp}",
         "--label", f"org.opencontainers.image.revision={revision}", "--tag", tag, str(context)],
        timeout=900)
    built = json_object(limited_bytes(metadata), "image build metadata")
    config = built.get("containerimage.config.digest")
    manifest = built.get("containerimage.digest")
    require(matches(IMAGE_DIGEST, config), "image build did not emit a configuration digest")
    inspected = run(["docker", "image", "inspect", tag], capture=True)
    try:
        image = json.loads(inspected)[0]
        require(image["Os"] == "linux" and image["Architecture"] == "arm64",
                "published Docker image is not Linux ARM64")
        require(image["Id"] == config, "published Docker image has a different configuration digest")
    except (ValueError, TypeError, KeyError, IndexError):
        raise ReleaseError("invalid local Docker image inspection") from None
    # The Docker exporter can report the image configuration ID as both digests.
    repo_digests = image.get("RepoDigests") or []
    require(isinstance(repo_digests, list), "invalid local Docker image repository digests")
    descriptor = image.get("Descriptor") or {}
    require(isinstance(descriptor, dict), "invalid local Docker image descriptor")
    manifest_media_types = {"application/vnd.oci.image.manifest.v1+json",
                            "application/vnd.docker.distribution.manifest.v2+json"}
    verified_manifest = (matches(IMAGE_DIGEST, manifest) and manifest != config and (
        descriptor.get("digest") == manifest and descriptor.get("mediaType") in manifest_media_types
        or any(f"{name}@{manifest}" in repo_digests for name in (
            "scholarchain-services", "docker.io/library/scholarchain-services",
        ))
    ))
    return {"tag": tag, "platform": DOCKER_PLATFORM, "configDigest": config,
            "manifestDigest": manifest if verified_manifest else None}


def package(jars_only):
    revision = clean_commit()
    path = ROOT / DURABLE_TARGET / "release" / (revision + ("-jars-only" if jars_only else ""))
    destination = path_below_target(path, durable=True)
    destination.parent.mkdir(parents=True, exist_ok=True)
    with (destination.parent / ".package.lock").open("ab") as lock:
        fcntl.flock(lock, fcntl.LOCK_EX)
        require(not destination.exists(), "release package already exists")
        builder = None
        if not jars_only:
            step("check the local Docker daemon and buildx")
            builder = docker_preflight()
        step("build Hadoop, entity resolution, Spark, and services assemblies")
        run(["bash", "scripts/locked-check.sh", "packageJobs", "services/assembly"],
            env=git_environment(), timeout=2400)
        require(clean_commit() == revision, "Git revision changed during the build")
        with TemporaryDirectory(prefix=".package-", dir=destination.parent) as temporary:
            staging = Path(temporary)
            published = staging / "release"
            artifacts = []
            for name, folder in JARS.items():
                candidates = sorted((ROOT / BUILD_TARGET / folder).glob(f"{name}-*.jar"))
                require(len(candidates) == 1, f"expected one {name} assembly; clean and retry")
                source = candidates[0]
                path = Path(folder) / source.name
                record = inventory_file(source, published / path, maximum=ARCHIVE_LIMIT)
                require(is_zipfile(published / path), f"invalid {name} JAR")
                artifacts.append({"component": name, "path": path.as_posix(), **record})
                if name == "services":
                    service_jar = published / path
            image = None
            if builder is not None:
                step("build and verify the Linux ARM64 image")
                image = image_package(staging, service_jar, revision, builder)
            require(clean_commit() == revision, "Git revision changed before publishing package")
            document = {"schemaVersion": 1, "commit": revision, "jars": artifacts, "image": image}
            (published / "package.json").write_bytes(encode_json(document))
            published.rename(destination)
    step(f"package verified at {destination.relative_to(ROOT)}")
    return destination


def artifact_path(value):
    require(isinstance(value, str) and 0 < len(value) <= 512, "unsafe artifact path")
    relative = PurePosixPath(value)
    require(relative.as_posix() == value and not relative.is_absolute() and
            all(matches(r"[A-Za-z0-9][A-Za-z0-9._=-]*", part) for part in relative.parts)
            and MANIFEST not in relative.parts and not SENSITIVE_PATH.search(value),
            "unsafe artifact path")
    return relative


def artifact_list(document, sealed=False):
    require(set(document) == {"schemaVersion", "commit", "runId", "outcome", "artifacts"}
            and type(document["schemaVersion"]) is int and document["schemaVersion"] == 1
            and matches(COMMIT, document["commit"]) and matches(RUN_ID, document["runId"])
            and isinstance(document["outcome"], str) and document["outcome"] in OUTCOMES,
            "invalid evidence identity")
    artifacts = document["artifacts"]
    require(isinstance(artifacts, list) and 0 < len(artifacts) <= ARTIFACT_LIMIT,
            "invalid number of selected evidence artifacts")
    paths, dashboards = set(), {}
    for entry in artifacts:
        require(isinstance(entry, dict) and isinstance(entry.get("kind"), str)
                and entry["kind"] in ARTIFACT_TYPES, "invalid evidence artifact kind")
        kind = entry["kind"]
        keys = {"kind", "path"} | ({"dashboard"} if kind in DASHBOARDS else set())
        require(set(entry) == keys | ({"bytes", "sha256"} if sealed else set()),
                "unexpected evidence artifact fields")
        path = artifact_path(entry["path"])
        require(path not in paths and path.suffix in ARTIFACT_TYPES[kind],
                "duplicate evidence path or unexpected artifact extension")
        paths.add(path)
        if sealed:
            require(matches(SHA256, entry["sha256"]) and type(entry["bytes"]) is int
                    and 0 < entry["bytes"] <= FILE_LIMIT, "invalid evidence file binding")
        if kind in DASHBOARDS:
            name = entry["dashboard"]
            require(matches(r"[A-Za-z0-9_-]{1,128}", name), "invalid dashboard name")
            pair = dashboards.setdefault(name, {})
            require(kind not in pair, "duplicate dashboard evidence")
            pair[kind] = entry
    require(len(dashboards) <= 3 and all(set(pair) == DASHBOARDS for pair in dashboards.values()),
            "expected a complete JSON and PNG dashboard pair for each of at most three dashboards")
    return sorted(artifacts, key=lambda entry: entry["path"]), dashboards


def png_geometry(payload):
    width, height, depth, color, compression, filter_method, interlace = struct.unpack(
        ">IIBBBBB", payload)
    require(0 < width <= 8192 and 0 < height <= 8192, "invalid PNG dashboard dimensions")
    require(color in PNG_MODES and compression == filter_method == 0 and interlace in (0, 1),
            "invalid PNG dashboard header")
    channels, allowed_depths = PNG_MODES[color]
    require(depth in allowed_depths, "invalid PNG dashboard depth")
    geometry = []
    for x0, y0, dx, dy in PNG_PASSES if interlace else ((0, 0, 1, 1),):
        columns, rows = (width - x0 + dx - 1) // dx, (height - y0 + dy - 1) // dy
        if columns > 0 and rows > 0:
            geometry.append((1 + (columns * channels * depth + 7) // 8, rows))
    return color, depth, geometry


def verify_png_scanlines(compressed, geometry):
    expected = sum(line_size * rows for line_size, rows in geometry)
    require(compressed and 0 < expected <= FILE_LIMIT, "invalid PNG dashboard image data size")
    decoder = zlib.decompressobj()
    try:
        pixels = decoder.decompress(compressed, expected + 1)
    except zlib.error:
        raise ReleaseError("invalid PNG dashboard image data compression") from None
    require(len(pixels) == expected and decoder.eof and not decoder.unused_data
            and not decoder.unconsumed_tail, "invalid PNG dashboard image data length")
    offset = 0
    for line_size, rows in geometry:
        end = offset + line_size * rows
        require(all(pixels[index] <= 4 for index in range(offset, end, line_size)),
                "invalid PNG dashboard image data filter")
        offset = end


def verify_png(file):
    with local_file(file) as image:
        require(image.read(8) == PNG_HEADER, "invalid PNG dashboard screenshot")
        chunks = set()
        compressed = bytearray()
        previous = None
        while True:
            header = image.read(8)
            require(len(header) == 8, "truncated PNG dashboard screenshot")
            length, kind = struct.unpack(">I4s", header)
            require(length <= FILE_LIMIT, "invalid PNG dashboard chunk size")
            payload, checksum = image.read(length), image.read(4)
            require(len(payload) == length and len(checksum) == 4 and
                    zlib.crc32(kind + payload) == struct.unpack(">I", checksum)[0],
                    "invalid PNG dashboard chunk")
            if not chunks:
                require(kind == b"IHDR" and length == 13, "invalid PNG dashboard header")
                color, depth, geometry = png_geometry(payload)
            elif kind == b"IHDR":
                raise ReleaseError("duplicate PNG dashboard header")
            if kind == b"PLTE":
                max_entries = 1 << depth if color == 3 else 256
                require(color not in (0, 4) and b"PLTE" not in chunks and b"IDAT" not in chunks
                        and length % 3 == 0 and 0 < length // 3 <= max_entries,
                        "invalid PNG dashboard palette")
            if kind == b"IDAT":
                require((b"IDAT" not in chunks or previous == b"IDAT")
                        and (color != 3 or b"PLTE" in chunks), "invalid PNG dashboard image data order")
                require(len(compressed) + length <= FILE_LIMIT, "invalid PNG dashboard image data size")
                compressed.extend(payload)
            if kind == b"IEND":
                require(length == 0 and b"IDAT" in chunks and not image.read(1),
                        "invalid PNG dashboard ending")
                verify_png_scanlines(compressed, geometry)
                return
            chunks.add(kind)
            previous = kind


def validate_artifact(file, entry):
    kind = entry["kind"]
    if kind == "dashboard-definition":
        body = json_object(limited_bytes(file), "dashboard definition")
        widgets = body.get("widgets")
        require(isinstance(widgets, list) and widgets and all(isinstance(x, dict) for x in widgets),
                "dashboard definition requires widgets")
        rows = 0
        for widget in widgets:
            if widget.get("type") == "metric":
                properties = widget.get("properties")
                require(isinstance(properties, dict) and isinstance(properties.get("metrics"), list),
                        "dashboard metric widget requires an explicit metric list")
                rows += len(properties["metrics"])
        require(rows <= 50, "dashboard exceeds 50 metric rows")
    if kind == "dashboard-screenshot":
        verify_png(file)
    if kind == "plan-checksum":
        data = limited_bytes(file, 4096)
        if file.suffix == ".json":
            summary = json_object(data, "plan checksum")
            require(set(summary) == {"planSha256"} and matches(SHA256, summary["planSha256"]),
                    "plan checksum must contain only the saved plan digest")
        else:
            require(re.fullmatch(rb"[0-9a-f]{64}\n?", data),
                    "plan checksum must contain only the saved plan digest")


def archive(source, specification, destination):
    source, destination = path_below_target(source), path_below_target(destination, durable=True)
    artifacts, _ = artifact_list(specification)
    expected = ROOT / DURABLE_TARGET / "evidence" / specification["commit"] / specification["runId"]
    require(destination == expected, "archive destination must match its Git SHA and run ID")
    require(source.is_dir() and not destination.is_relative_to(source)
            and not source.is_relative_to(destination) and not destination.exists(),
            "archive needs a reviewed staging directory and a new, separate destination")
    destination.parent.mkdir(parents=True, exist_ok=True)
    with TemporaryDirectory(prefix=".archive-", dir=destination.parent) as temporary:
        staging = Path(temporary)
        published = staging / "evidence"
        published.mkdir(mode=0o700)
        sealed = []
        remaining = ARCHIVE_LIMIT
        for entry in artifacts:
            relative = entry["path"]
            record = inventory_file(source / relative, published / relative,
                                    maximum=min(FILE_LIMIT, remaining))
            remaining -= record["bytes"]
            sealed.append({**entry, **record})
        index = encode_json({**specification, "artifacts": sealed})
        (published / MANIFEST).write_bytes(index)
        receipt = verify_archive(published, hashlib.sha256(index).hexdigest())
        with (destination.parent / ".archive.lock").open("ab") as lock:
            fcntl.flock(lock, fcntl.LOCK_EX)
            require(not destination.exists(), "archive destination already exists")
            published.rename(destination)
    return receipt


def verify_archive(directory, expected_sha256):
    directory = path_below_target(directory, durable=True)
    require(directory.is_dir(), "evidence archive directory is missing")
    index = limited_bytes(directory / MANIFEST)
    checksum = hashlib.sha256(index).hexdigest()
    require(expected_sha256 is None or expected_sha256 == checksum,
            "evidence manifest SHA-256 differs from the approved digest")
    document = json_object(index, "evidence manifest")
    artifacts, dashboards = artifact_list(document, sealed=True)
    files = {path.relative_to(directory).as_posix() for path in directory.rglob("*")
             if not path.is_dir() or path.is_symlink()}
    require(files == {MANIFEST, *(item["path"] for item in artifacts)},
            "evidence archive file set differs from the manifest")
    remaining = ARCHIVE_LIMIT
    for entry in artifacts:
        file = directory / entry["path"]
        observed = inventory_file(file, maximum=min(FILE_LIMIT, remaining))
        require(observed == {"bytes": entry["bytes"], "sha256": entry["sha256"]},
                "evidence file binding differs from the manifest")
        remaining -= observed["bytes"]
        validate_artifact(file, entry)
    return {"schemaVersion": 1, "commit": document["commit"], "runId": document["runId"],
            "outcome": document["outcome"], "manifestSha256": checksum, "dashboards": [
                {"name": name, "definitionSha256": pair["dashboard-definition"]["sha256"],
                 "screenshotSha256": pair["dashboard-screenshot"]["sha256"]}
                for name, pair in sorted(dashboards.items())
            ]}


def main(argv=None):
    parser = argparse.ArgumentParser(description=__doc__)
    commands = parser.add_subparsers(dest="command", required=True)
    checking = commands.add_parser("check", help="run the project's non-cloud release checks")
    checking.add_argument("--clean", action="store_true", help="clean Scala outputs before checking")
    checking.add_argument("--terraform", default=os.environ.get("SC_TERRAFORM") or "terraform")
    packaging = commands.add_parser("package", help="package a clean, exact Git revision")
    packaging.add_argument("--jars-only", action="store_true", help="create a non-deployable JAR-only package")
    archiving = commands.add_parser("archive", help="create or verify a local evidence archive")
    operations = archiving.add_subparsers(dest="operation", required=True)
    creating = operations.add_parser("create", help="copy the explicitly selected evidence files")
    for option in ("source", "spec", "output"):
        creating.add_argument(f"--{option}", type=Path, required=True)
    verifying = operations.add_parser("verify", help="check exact archive files and digests")
    verifying.add_argument("--archive", type=Path, required=True)
    verifying.add_argument("--expect-sha256", required=True)
    args = parser.parse_args(argv)
    try:
        if args.command == "check":
            check(args.terraform, args.clean)
        elif args.command == "package":
            package(args.jars_only)
        elif args.operation == "create":
            metadata = path_below_target(args.spec)
            specification = json_object(limited_bytes(metadata), "evidence selection")
            receipt = archive(args.source, specification, args.output)
            step("local evidence archived and verified")
            print(json.dumps(receipt, sort_keys=True))
        else:
            require(matches(SHA256, args.expect_sha256), "expected a SHA-256 digest")
            print(json.dumps(verify_archive(args.archive, args.expect_sha256), sort_keys=True))
    except (ReleaseError, OSError) as error:
        message = str(error) if isinstance(error, ReleaseError) else f"local I/O failed ({error.errno})"
        print(f"==> release: {message}", file=sys.stderr)
        return 1
    return 0


if __name__ == "__main__":
    sys.exit(main())
