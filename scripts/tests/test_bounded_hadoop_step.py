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
assert ('s3api' in args and 'get-object' in args and value('--region') == 'us-east-2')
assert value('--bucket') == 'fixture-artifact'
assert value('--expected-bucket-owner') == '123456789012'
key = value('--key')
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
os.execvp(sys.argv[3], sys.argv[3:])
''')
        self.env = {
            **os.environ, "PATH": str(self.bin) + os.pathsep + os.environ["PATH"],
            "SC_WORK": tmp.name,
        }

    def make_command(self, name, content):
        entry = self.bin / name
        entry.write_text(f"#!{sys.executable}\n{content}", encoding="utf-8")
        entry.chmod(0o700)

    def launch(self, *, corrupt=None, fail_driver=False):
        def digest(name):
            raw = hashlib.sha256((self.artifacts / name).read_bytes()).digest()
            return base64.b64encode(bytes(32) if corrupt == name else raw).decode()

        return subprocess.run([
            "bash", str(LAUNCHER), "fixture-artifact", "fixture-curated", ACCOUNT, REVISION,
            "hadoop.jar", digest("hadoop.jar"), digest("bounded_hadoop_publication.py"),
            digest("phase12_ops.py"), "fixture-raw", "bounded/dblp/sample/dblp-sample.xml",
            SAMPLE_SHA, "sample", "sample-run",
        ], env={**self.env, **({"SC_FAIL_HADOOP": "1"} if fail_driver else {})},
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
        publish = json.loads((self.root / "publish.json").read_text())
        self.assertEqual(publish[0], "publish")
        self.assertIn("sample-run", publish)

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
