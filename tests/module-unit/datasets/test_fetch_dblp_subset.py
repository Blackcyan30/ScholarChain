"""Offline tests for datasets/scripts/fetch-dblp-subset.sh with stub curl and aws.

The stubs sit first on PATH in a temporary directory; no network, no AWS. The fake object
store is a folder, the call log is a file, so the tests can assert order and content.
Run: python3 -B -m unittest discover -s tests/module-unit/datasets -p 'test_fetch_dblp_subset.py'
"""
import base64
import gzip
import hashlib
import json
import os
import pathlib
import subprocess
import tempfile
import unittest

ROOT = pathlib.Path(__file__).resolve().parents[3]
SCRIPT = ROOT / "datasets" / "scripts" / "fetch-dblp-subset.sh"
RELEASE_URL = "https://drops.dagstuhl.de/storage/artifacts/dblp/xml/2026/dblp-2026-11-01.xml.gz"
PINNED_S3 = "s3://bkt/dblp/snapshot_date=2026-11-01/dblp-2026-11-01.xml.gz"
DEST = "s3://bkt/dblp-subset/snapshot_date=2026-11-01/integrated-100k"
XML_KEY = "dblp-subset/snapshot_date=2026-11-01/integrated-100k/dblp-2026-11-01.integrated-100k.xml"

CURL = """#!/usr/bin/env bash
echo "curl $*" >> "$STUB_LOG"
cat "$STUB_FIXTURE"
exit "${STUB_CURL_RC:-0}"
"""

AWS = r"""#!/usr/bin/env bash
echo "aws $*" >> "$STUB_LOG"
path() { printf '%s/%s' "$STUB_STORE" "$(printf '%s' "${1#s3://}" | tr '/=' '__')"; }
case "$1 $2" in
  "s3 cp")
    if [[ "$4" == "-" ]]; then cat "$(path "$3")"
    elif [[ "$3" == "-" ]]; then echo "multipart stream upload is forbidden" >&2; exit 98
    else cp "$3" "$(path "$4")"; fi ;;
  "s3api put-object")
    [[ -n "${STUB_PUT_FAIL:-}" && "$*" != *manifest.json* ]] && exit 1
    [[ -n "${STUB_MANIFEST_FAIL:-}" && "$*" == *manifest.json* ]] && exit 1
    key=""; body=""; sha=""; inm=""
    while [[ $# -gt 0 ]]; do
      case "$1" in --key) key="$2" ;; --body) body="$2" ;; --checksum-sha256) sha="$2" ;; --if-none-match) inm="$2" ;; esac
      shift
    done
    if [[ "$key" == dblp-subset/* && "$inm" != "*" ]]; then
      echo "AccessDenied: dblp-subset/* writes need If-None-Match *" >&2; exit 97
    fi
    cp "$body" "$(path "s3://bkt/$key")"
    printf '%s' "$sha" > "$(path "s3://bkt/$key").sha" ;;
  "s3api head-object")
    bucket="$4"; key="$6"
    if [[ "$key" == *.xml.gz ]]; then echo "${STUB_SRC_SIZE:-1116142729}"
    elif [[ "$*" == *--checksum-mode* ]]; then
      f="$(path "s3://$bucket/$key")"
      printf '%s\t%s\t%s\n' "${STUB_HEAD_SUM:-$(cat "$f.sha")}" "${STUB_HEAD_TYPE:-FULL_OBJECT}" "$(wc -c < "$f" | tr -d ' ')"
    else wc -c < "$(path "s3://$bucket/$key")" | tr -d ' '; fi ;;
  *) echo "unexpected aws call: $*" >&2; exit 99 ;;
esac
"""


def work(i):
    return b'<article key="journals/x/A%d"><author>A</author><title>T %d</title></article>\n' % (i, i)


def dblp_gz(works):
    body = b"".join(work(i) for i in range(works))
    prolog = (b'<?xml version="1.0" encoding="ISO-8859-1"?>\n'
              b'<!DOCTYPE dblp SYSTEM "dblp-2023-06-28.dtd">\n<dblp>\n')
    return gzip.compress(prolog + body + b"</dblp>\n", 1)


class FetchScriptTests(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        cls.big = dblp_gz(103000)    # above the 102,000 bound: the producer stops early
        cls.short = dblp_gz(50)

    def setUp(self):
        self.tmp = tempfile.TemporaryDirectory()
        t = pathlib.Path(self.tmp.name)
        self.stubs, self.store = t / "bin", t / "store"
        self.stubs.mkdir(); self.store.mkdir()
        for name, body in (("curl", CURL), ("aws", AWS)):
            f = self.stubs / name
            f.write_text(body); f.chmod(0o755)
        self.log = t / "calls.log"; self.log.write_text("")
        self.fixture = t / "fixture.gz"; self.fixture.write_bytes(self.big)
        self.scratch = t / "scratch"; self.scratch.mkdir()
        self.env = {**os.environ, "SCHOLARCHAIN_SCRATCH_DIR": str(self.scratch), "PATH": f"{self.stubs}:{os.environ['PATH']}",
                    "RAW_BUCKET": "bkt", "SCHOLARCHAIN_CLOUD_JOB": "1",
                    "STUB_LOG": str(self.log), "STUB_STORE": str(self.store),
                    "STUB_FIXTURE": str(self.fixture)}
        self.addCleanup(self.tmp.cleanup)

    def run_script(self, *args, **env):
        e = {**self.env, **env}
        for k in [k for k, v in e.items() if v is None]:
            del e[k]
        return subprocess.run(["bash", str(SCRIPT), *args], env=e, capture_output=True,
                              text=True, timeout=120)

    def calls(self):
        return self.log.read_text().splitlines()

    def obj(self, key):
        return self.store / f"bkt_{key}".replace("/", "_").replace("=", "_")

    def assert_nothing_promoted(self):
        self.assertFalse(any("manifest.json" in c for c in self.calls()))

    # refusals -------------------------------------------------------------------------

    def test_dry_run_is_default_and_fetches_nothing(self):
        r = self.run_script()
        self.assertEqual(r.returncode, 0)
        self.assertIn("102000", r.stdout)
        self.assertEqual(self.calls(), [])

    def test_refuses_without_bound(self):
        r = self.run_script("--run")
        self.assertNotEqual(r.returncode, 0)
        self.assertIn("--run needs --bound", r.stderr)

    def test_refuses_unknown_bound(self):
        r = self.run_script("--run", "--bound", "huge")
        self.assertNotEqual(r.returncode, 0)
        self.assertEqual(self.calls(), [])

    def test_refuses_outside_cloud_job(self):
        r = self.run_script("--run", "--bound", "integrated-100k", SCHOLARCHAIN_CLOUD_JOB=None)
        self.assertNotEqual(r.returncode, 0)
        self.assertIn("cloud job", r.stderr)
        self.assertEqual(self.calls(), [])

    def test_refuses_local_dest_and_foreign_bucket(self):
        for dest in ("/tmp/out", "s3://other/x/"):
            r = self.run_script("--run", "--bound", "integrated-100k", "--dest", dest)
            self.assertNotEqual(r.returncode, 0, dest)
            self.assertEqual(self.calls(), [], dest)

    def test_refuses_unpinned_sources(self):
        for src in ("https://evil.example/dblp.xml.gz", "s3://bkt/other.xml.gz",
                    "http://drops.dagstuhl.de/x"):
            r = self.run_script("--run", "--bound", "integrated-100k", "--source", src)
            self.assertNotEqual(r.returncode, 0, src)
            self.assertIn("--source must be the pinned", r.stderr)
            self.assertEqual(self.calls(), [], src)

    def test_refuses_pinned_s3_copy_of_wrong_size(self):
        self.obj("dblp/snapshot_date=2026-11-01/dblp-2026-11-01.xml.gz").write_bytes(self.big)
        r = self.run_script("--run", "--bound", "integrated-100k", "--source", PINNED_S3,
                            STUB_SRC_SIZE="12345")
        self.assertNotEqual(r.returncode, 0)
        self.assertIn("pinned release is 1116142729", r.stderr)
        self.assertFalse(any("s3 cp" in c for c in self.calls()))

    # success --------------------------------------------------------------------------

    def check_success(self, r):
        self.assertEqual(r.returncode, 0, r.stderr)
        xml = self.obj(XML_KEY).read_bytes()
        man = json.loads(self.obj(XML_KEY[:-4] + ".manifest.json").read_text())
        self.assertEqual(man["works"], 102000)
        self.assertEqual(man["bytes"], len(xml))
        self.assertEqual(man["sha256"], hashlib.sha256(xml).hexdigest())
        self.assertEqual(man["subset_rule"], "integrated-100k")
        self.assertEqual(xml.count(b"<article "), 102000)
        calls = self.calls()
        # order: one put-object to the final key, head-object, and the manifest last of all
        last = calls[-1]
        self.assertTrue(last.startswith("aws s3api put-object "), last)
        self.assertIn("--key " + XML_KEY[:-4] + ".manifest.json", last)
        self.assertIn("--if-none-match *", last)
        self.assertIn("--checksum-algorithm SHA256", last)
        self.assertIn("head-object", calls[-2])
        self.assertIn("--checksum-mode ENABLED", calls[-2])
        put = calls[-3]
        self.assertIn("aws s3api put-object", put)
        self.assertIn("--checksum-algorithm SHA256", put)
        self.assertIn("--if-none-match *", put)
        self.assertIn("--key " + XML_KEY, put)
        b64 = base64.b64encode(hashlib.sha256(xml).digest()).decode()
        self.assertIn("--checksum-sha256 " + b64, put)
        self.assertEqual(self.obj(XML_KEY + ".sha").read_text(), b64)
        self.assertFalse(any(".staging" in c or "s3 mv" in c or "s3 rm" in c for c in calls))
        self.assertEqual(sum("put-object" in c for c in calls), 2)
        self.assertEqual(list(self.scratch.iterdir()), [])   # scratch file removed

    def test_https_run_ignores_reader_exit_on_early_stop(self):
        # curl cut by the producer closing the pipe ends non-zero; the run must still pass.
        r = self.run_script("--run", "--bound", "integrated-100k", STUB_CURL_RC="23")
        self.check_success(r)

    def test_curl_has_stall_and_total_time_limits(self):
        self.check_success(self.run_script("--run", "--bound", "integrated-100k"))
        curl = next(c for c in self.calls() if c.startswith("curl "))
        self.assertIn("--speed-limit 10240", curl)
        self.assertIn("--speed-time 120", curl)
        self.assertIn("--max-time 1800", curl)
        self.assertTrue(curl.endswith(RELEASE_URL))

    def test_pinned_s3_source_with_right_size(self):
        self.obj("dblp/snapshot_date=2026-11-01/dblp-2026-11-01.xml.gz").write_bytes(self.big)
        r = self.run_script("--run", "--bound", "integrated-100k", "--source", PINNED_S3)
        self.check_success(r)
        self.assertFalse(any(c.startswith("curl ") for c in self.calls()))

    # failures write nothing and leave no scratch file -----------------------------------

    def assert_clean_failure(self, r):
        self.assertNotEqual(r.returncode, 0)
        self.assert_nothing_promoted()
        self.assertEqual(list(self.scratch.iterdir()), [])

    def test_short_input_uploads_nothing(self):
        self.fixture.write_bytes(self.short)
        r = self.run_script("--run", "--bound", "integrated-100k")
        self.assert_clean_failure(r)
        self.assertIn("nothing written to S3", r.stderr)
        self.assertFalse(any("put-object" in c for c in self.calls()))

    def test_put_failure_writes_no_manifest(self):
        r = self.run_script("--run", "--bound", "integrated-100k", STUB_PUT_FAIL="1")
        self.assert_clean_failure(r)
        self.assertIn("put-object", r.stderr)

    def test_manifest_failure_after_xml_names_key_and_remedy(self):
        r = self.run_script("--run", "--bound", "integrated-100k", STUB_MANIFEST_FAIL="1")
        self.assertNotEqual(r.returncode, 0)
        self.assertIn(XML_KEY, r.stderr)
        self.assertIn("new snapshot label", r.stderr)
        self.assertIn("human-only cleanup", r.stderr)
        self.assertTrue(self.obj(XML_KEY).exists())

    def test_non_full_object_checksum_type_writes_no_manifest(self):
        r = self.run_script("--run", "--bound", "integrated-100k", STUB_HEAD_TYPE="COMPOSITE")
        self.assert_clean_failure(r)
        self.assertIn("head-object returned", r.stderr)

    def test_checksum_mismatch_writes_no_manifest(self):
        r = self.run_script("--run", "--bound", "integrated-100k", STUB_HEAD_SUM="AAAA")
        self.assert_clean_failure(r)

    def test_output_above_scratch_cap_is_refused(self):
        r = self.run_script("--run", "--bound", "integrated-100k",
                            SCHOLARCHAIN_SUBSET_MAX_BYTES="1000")
        self.assert_clean_failure(r)
        self.assertIn("exceeds 1000 bytes", r.stderr)
        self.assertFalse(any("put-object" in c for c in self.calls()))

    def test_bound_above_single_put_limit_is_refused(self):
        r = self.run_script("--run", "--bound", "integrated-100k",
                            SCHOLARCHAIN_SUBSET_MAX_BYTES=str(5 * 1024**3 + 1))
        self.assert_clean_failure(r)
        self.assertIn("5 GiB single PutObject limit", r.stderr)
        self.assertEqual([c for c in self.calls() if c.startswith("curl")], [])

    def test_each_bound_is_its_accepted_floor_plus_two_percent(self):
        import re
        text = (ROOT / "datasets" / "dataset-manifest.yaml").read_text()
        block = text[text.index("        bounds:\n"):]
        bounds = dict(re.findall(r"^ {10}([a-z]+-\d+k): (\d+)$", block.split("bound_margin")[0], re.M))
        floors = dict(re.findall(r"^ {10}([a-z]+-\d+k): (\d+)$",
                                 block.split("accepted_floors:")[1].split("\n        ")[0] + "\n"
                                 if False else block.split("accepted_floors:\n")[1], re.M))
        self.assertEqual(bounds, {"integrated-100k": "102000", "burst-250k": "255000"})
        self.assertEqual({k: floors[k] for k in bounds}, {"integrated-100k": "100000", "burst-250k": "250000"})
        for name, works in bounds.items():
            self.assertGreaterEqual(int(works), int(floors[name]) * 1.02, name)
        script = SCRIPT.read_text()
        for name, works in bounds.items():
            self.assertIn(f"{name}) works={works};", script)


if __name__ == "__main__":
    unittest.main()
