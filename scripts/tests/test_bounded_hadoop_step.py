"""Exercise the EMR primary launcher with local command doubles."""

import base64
import hashlib
import json
import os
from pathlib import Path
import subprocess
import sys
from tempfile import TemporaryDirectory
import unittest


LAUNCHER = Path(__file__).resolve().parents[1] / "lib/run_bounded_hadoop_step.sh"
REVISION = "c" * 40
SAMPLE_SHA = "60070d172bf81e6afc44d8d1678e8a2ccb330a1713764cac1c21dca37c06a30f"
ACCOUNT = "123456789012"


class BoundedHadoopStepTest(unittest.TestCase):
    def setUp(self):
        tmp = TemporaryDirectory()
        self.addCleanup(tmp.cleanup)
        self.root = Path(tmp.name)
        self.bin = self.root / "bin"
        self.bin.mkdir()
        self.artifacts = self.root / "artifacts"
        self.artifacts.mkdir()
        self.python_fixture = self.artifacts / "bounded_hadoop_publication.py"
        self.python_fixture.write_text(
            "from pathlib import Path\nimport json, os, sys\n"
            "assert Path(__file__).with_name('phase12_ops.py').is_file()\n"
            "args = dict(zip(sys.argv[2::2], sys.argv[3::2]))\n"
            "result = Path(args['--result-file'])\n"
            "assert json.loads(result.read_text()) == {'fixture': True}\n"
            "assert result.is_absolute() and 'hdfs' not in str(result)\n"
            "Path(os.environ['SC_WORK'], 'publish.json').write_text(json.dumps(sys.argv[1:]))\n",
            encoding="utf-8",
        )
        (self.artifacts / "phase12_ops.py").write_text("helper = True\n", encoding="utf-8")
        (self.artifacts / "hadoop.jar").write_bytes(b"pinned JAR")
        self.make_command("aws", '''
import os, sys, shutil
from pathlib import Path
args = sys.argv[1:]
def value(flag):
    return args[args.index(flag) + 1]
assert 's3api' in args and value('--region') == 'us-east-2'
assert value('--expected-bucket-owner') == '123456789012'
key = value('--key')
if 'head-object' in args:
    # Only the exact object named by the signed input may be inspected.
    assert value('--bucket') == 'fixture-raw'
    assert key == os.environ['SC_SOURCE_KEY'], key
    Path(os.environ['SC_WORK'], 'head.json').write_text(key)
    assert value('--checksum-mode') == 'ENABLED' and value('--query') == '[ContentLength,ChecksumType,ChecksumSHA256]'
    print('\\t'.join([os.environ.get('SC_STAGED_BYTES', '12587'),
                      os.environ.get('SC_STAGED_TYPE', 'FULL_OBJECT'),
                      os.environ['SC_STAGED_SHA']]))
    raise SystemExit(0)
assert 'get-object' in args and value('--bucket') == 'fixture-artifact'
assert key.startswith('releases/' + 'c' * 40 + '/jobs/')
shutil.copyfile(Path(os.environ['SC_WORK']) / 'artifacts' / key.split('/')[-1], args[-1])
''')
        self.make_command("hadoop", '''
import json, os, sys
from pathlib import Path
args = sys.argv[1:]
assert args[0] == 'jar' and Path(args[1]).read_bytes() == b'pinned JAR'
assert args[2] == 'scholarchain.hadoop.graphoutput.BoundedDblpGraphPipeline'
Path(os.environ['SC_WORK'], 'driver.json').write_text(json.dumps(args[3:]))
if os.environ.get('SC_FAIL_HADOOP'):
    raise SystemExit(11)
fields = dict(zip(args[3::2], args[4::2]))
result = Path(fields['--result-file'])
assert not result.exists()
result.write_text('{"fixture":true}')
''')
        self.make_command("timeout", '''
import os, sys
assert sys.argv[1].startswith('--kill-after=')
with open(os.path.join(os.environ['SC_WORK'], 'timeouts.log'), 'a') as log:
    log.write(sys.argv[2] + '\\n')
os.execvp(sys.argv[3], sys.argv[3:])
''')
        self.env = {
            **os.environ, "PATH": str(self.bin) + os.pathsep + os.environ["PATH"],
            "SC_WORK": tmp.name, "SC_SOURCE_KEY": "bounded/dblp/sample/dblp-sample.xml",
        }

    def make_command(self, name, content):
        entry = self.bin / name
        entry.write_text(f"#!{sys.executable}\n{content}", encoding="utf-8")
        entry.chmod(0o700)

    def launch(self, *, corrupt=None, fail_driver=False, key="bounded/dblp/sample/dblp-sample.xml",
               source=SAMPLE_SHA, label="sample", sizes=("12587", "12587", "0"),
               tail=("2147483648", "8192", "360", "150"), staged=None, staged_type=None,
               staged_sha=None):
        def digest(name):
            raw = hashlib.sha256((self.artifacts / name).read_bytes()).digest()
            return base64.b64encode(bytes(32) if corrupt == name else raw).decode()

        return subprocess.run([
            "bash", str(LAUNCHER), "fixture-artifact", "fixture-curated", ACCOUNT, REVISION,
            "hadoop.jar", digest("hadoop.jar"), digest("bounded_hadoop_publication.py"),
            digest("phase12_ops.py"), "fixture-raw", key, source, label, *sizes, *tail,
            "sample-run",
        ], env={**self.env, "SC_SOURCE_KEY": key,
                "SC_STAGED_SHA": staged_sha or base64.b64encode(bytes.fromhex(source)).decode(),
                **({"SC_STAGED_BYTES": staged} if staged else {}),
                **({"SC_STAGED_TYPE": staged_type} if staged_type else {}),
                **({"SC_FAIL_HADOOP": "1"} if fail_driver else {})},
            capture_output=True, text=True, timeout=12)

    def test_launcher_passes_verified_revision_paths_and_source_pin(self):
        result = self.launch()
        self.assertEqual(result.returncode, 0, result.stderr)
        driver = json.loads((self.root / "driver.json").read_text())
        args = dict(zip(driver[::2], driver[1::2]))
        self.assertEqual(args["--source-sha256"], SAMPLE_SHA)
        self.assertEqual(args["--input"], "s3://fixture-raw/bounded/dblp/sample/dblp-sample.xml")
        self.assertEqual(args["--output-base"], "hdfs:///tmp/scholarchain/sample-run/hadoop")
        self.assertEqual(args["--code-version"], REVISION)
        self.assertEqual(args["--max-input-bytes"], "12587")
        publish = json.loads((self.root / "publish.json").read_text())
        self.assertEqual(publish[0], "publish")
        self.assertIn("sample-run", publish)
        flags = dict(zip(publish[1::2], publish[2::2]))
        self.assertEqual(flags["--source-sha256"], SAMPLE_SHA)
        self.assertEqual((flags["--max-bytes"], flags["--max-objects"]), ("2147483648", "8192"))

    def test_larger_signed_input_reads_only_its_exact_key_and_run_size_timeouts(self):
        key = "dblp-subset/snapshot_date=2026-11-01/integrated-100k/dblp-2026-11-01.integrated-100k.xml"
        larger = "ab" * 32
        result = self.launch(key=key, source=larger, label="dblp-integrated-100k",
                             sizes=("73400320", "104857600", "100000"),
                             tail=("2147483648", "8192", "10400", "600"), staged="73400320")
        self.assertEqual(result.returncode, 0, result.stderr)
        self.assertEqual((self.root / "head.json").read_text(), key)
        driver = json.loads((self.root / "driver.json").read_text())
        args = dict(zip(driver[::2], driver[1::2]))
        self.assertEqual(args["--input"], "s3://fixture-raw/" + key)
        self.assertEqual(args["--source-sha256"], larger)
        # Hadoop's default limit is 64 MiB; the signed size (73400320) is passed explicitly.
        self.assertEqual(args["--max-input-bytes"], "73400320")
        flags = json.loads((self.root / "publish.json").read_text())
        flags = dict(zip(flags[1::2], flags[2::2]))
        self.assertEqual((flags["--source-sha256"], flags["--min-accepted-works"]), (larger, "100000"))
        durations = (self.root / "timeouts.log").read_text().split()
        self.assertEqual(durations[-2:], ["10400s", "600s"])

    def test_staged_input_over_its_bound_or_differing_from_the_signed_size_is_refused(self):
        for staged in ("12588", "104857601", "0", "not-a-number"):
            with self.subTest(staged=staged):
                result = self.launch(sizes=("12587", "12587", "0"), staged=staged)
                self.assertNotEqual(result.returncode, 0)
                self.assertIn("Staged input size", result.stderr)
                self.assertFalse((self.root / "driver.json").exists())
        oversize = self.launch(sizes=("104857601", "104857600", "0"), staged="104857601")
        self.assertNotEqual(oversize.returncode, 0)
        self.assertFalse((self.root / "driver.json").exists())

    def test_staged_object_needs_a_full_object_sha256_equal_to_the_signed_digest(self):
        key = "dblp-subset/snapshot_date=2026-11-01/integrated-100k/dblp-2026-11-01.integrated-100k.xml"
        larger = "ab" * 32
        sizes = ("73400320", "104857600", "100000")
        tail = ("2147483648", "8192", "3560", "600")
        for name, change, message in (
            ("composite upload", {"staged_type": "COMPOSITE"}, "FULL_OBJECT"),
            ("no checksum", {"staged_type": "None", "staged_sha": "None"}, "FULL_OBJECT"),
            ("other digest", {"staged_sha": base64.b64encode(bytes(32)).decode()}, "differs from the signed"),
        ):
            with self.subTest(name):
                result = self.launch(key=key, source=larger, label="dblp-integrated-100k",
                                     sizes=sizes, tail=tail, staged="73400320", **change)
                self.assertEqual(result.returncode, 1, result.stderr)
                self.assertIn("==> Staged input", result.stderr)
                self.assertIn(message, result.stderr)
                self.assertFalse((self.root / "driver.json").exists())

    def test_input_bounds_above_hadoops_512_mib_ceiling_are_refused_before_aws(self):
        for sizes in (("536870913", "536870913", "100"), ("100", "536870913", "100")):
            with self.subTest(sizes=sizes):
                result = self.launch(sizes=sizes)
                self.assertEqual(result.returncode, 2)
                self.assertFalse((self.root / "head.json").exists())
        edge = self.launch(sizes=("536870912", "536870912", "100"), staged="536870912")
        self.assertEqual(edge.returncode, 0, edge.stderr)
        args = json.loads((self.root / "driver.json").read_text())
        self.assertEqual(dict(zip(args[::2], args[1::2]))["--max-input-bytes"], "536870912")

    def test_prefix_or_traversal_keys_are_refused_before_any_aws_call(self):
        base = "dblp-subset/snapshot_date=2026-11-01/integrated-100k/dblp-2026-11-01.integrated-100k"
        for key in ("dblp-subset/snapshot_date=2026-11-01/", "dblp-subset/../raw.xml",
                    "dblp-subset/*.xml", base + ".manifest.json", base + ".xml.staging",
                    base + ".xml.gz"):
            with self.subTest(key=key):
                result = self.launch(key=key)
                self.assertEqual(result.returncode, 2)
                self.assertFalse((self.root / "head.json").exists())

    def test_launcher_refuses_each_changed_release_object_before_driver(self):
        for name in ("hadoop.jar", "bounded_hadoop_publication.py", "phase12_ops.py"):
            with self.subTest(name=name):
                result = self.launch(corrupt=name)
                self.assertNotEqual(result.returncode, 0)
                self.assertIn("SHA-256", result.stderr)
                self.assertFalse((self.root / "driver.json").exists())
                self.assertFalse((self.root / "publish.json").exists())

    def test_launcher_does_not_publish_after_driver_failure(self):
        result = self.launch(fail_driver=True)
        self.assertEqual(result.returncode, 11, result.stderr)
        self.assertFalse((self.root / "publish.json").exists())
