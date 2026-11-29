"""Unit tests for datasets/scripts/dblp_subset.py (standard library only, offline).

Run: python3 -B -m unittest discover -s tests/module-unit/datasets -p 'test_dblp_subset.py'
"""
import gzip
import hashlib
import io
import json
import pathlib
import subprocess
import sys
import tempfile
import unittest
import xml.etree.ElementTree as ET

ROOT = pathlib.Path(__file__).resolve().parents[3]
sys.path.insert(0, str(ROOT / "datasets" / "scripts"))
import dblp_subset as ds  # noqa: E402

SAMPLE = ROOT / "datasets" / "samples" / "dblp" / "dblp-sample.xml"
PROLOG = (b'<?xml version="1.0" encoding="ISO-8859-1"?>\n'
          b'<!DOCTYPE dblp SYSTEM "dblp-2023-06-28.dtd">\n<dblp>\n')


def art(i, extra=b""):
    return (b'<article mdate="2020-01-01" key="journals/x/A%d"><author>J\xf6rg &ouml; %d</author>'
            b'<title>T %d</title>%s</article>' % (i, i, i, extra))


def stream(works=0, extra=(), tail=b"</dblp>\n", sep=b""):
    return PROLOG + sep.join([art(i) for i in range(works)] + list(extra)) + tail


def parseable(out):
    """Drop the DOCTYPE line and the DTD entity, as the Hadoop parser does, then parse."""
    return ET.fromstring(out.replace(b"&ouml;", b"&#246;").replace(
        b'<!DOCTYPE dblp SYSTEM "dblp-2023-06-28.dtd">\n', b""))


def run(data, n, **kw):
    out = io.BytesIO()
    counts = ds.produce(io.BytesIO(data), out, n, **kw)
    return out.getvalue(), counts


class ProducerTests(unittest.TestCase):
    def test_stops_at_n_and_closes_document(self):
        out, c = run(stream(10), 4)
        self.assertEqual((c["works"], c["records"], c["complete"]), (4, 4, True))
        self.assertTrue(out.endswith(b"</article>\n</dblp>\n"))
        self.assertEqual(out.count(b"<article"), 4)

    def test_well_formed_with_dtd_entities_declared_away(self):
        out, _ = run(stream(5), 3)
        # ElementTree does not load the DTD; swap the entity the way the Hadoop parser does.
        root = parseable(out)
        self.assertEqual(len(root), 3)

    def test_entities_and_doctype_kept_verbatim(self):
        out, _ = run(stream(2), 2)
        self.assertIn(b"&ouml;", out)
        self.assertIn(b'<!DOCTYPE dblp SYSTEM "dblp-2023-06-28.dtd">', out)
        self.assertIn(b"J\xf6rg", out)  # ISO-8859-1 bytes are not re-encoded
        self.assertTrue(out.startswith(b'<?xml version="1.0" encoding="ISO-8859-1"?>'))

    def test_internal_subset_doctype_survives(self):
        data = stream(2).replace(b'SYSTEM "dblp-2023-06-28.dtd">',
                                 b'[<!ENTITY a "b">]>')
        out, c = run(data, 2)
        self.assertIn(b'[<!ENTITY a "b">]>', out)  # copied, never expanded here
        self.assertEqual(c["works"], 2)

    def test_truncated_last_record_dropped(self):
        for cut in (5, 30, len(art(2)) - 3, len(art(2)) - 1):
            data = stream(2, extra=[art(2)[:cut]], tail=b"")
            out, c = run(data, 10)
            self.assertEqual(c["works"], 2, cut)
            self.assertFalse(c["complete"])
            self.assertNotIn(b"A2", out)
            self.assertTrue(out.endswith(b"</dblp>\n"))
            parseable(out)

    def test_short_stream_reports_incomplete(self):
        _, c = run(stream(3), 10)
        self.assertEqual((c["works"], c["complete"]), (3, False))

    def test_non_work_records_counted_as_records_not_works(self):
        extra = [b'<data key="data/1/X"><title>d</title></data>',
                 b'<www key="homepages/a"><title>h</title></www>',
                 b'<person key="homepages/b"/>']
        out, c = run(stream(0, extra=extra + [art(7)]), 1)
        self.assertEqual((c["works"], c["records"]), (1, 4))
        self.assertIn(b"homepages/a", out)

    def test_records_after_nth_work_are_not_copied(self):
        out, c = run(stream(3, extra=[b'<data key="data/9/Z"/>']), 3)
        self.assertEqual(c["records"], 3)
        self.assertNotIn(b"data/9/Z", out)

    def test_chunk_boundaries_do_not_matter(self):
        data = gzip.compress(stream(40, extra=[
            b'<!-- c --><proceedings key="c/p"><title>P</title></proceedings>']))
        whole = run(data, 25)
        real = ds.input_chunks
        try:
            for size in (1, 7, 64):
                ds.input_chunks = lambda src, chunk=size: real(src, chunk)
                self.assertEqual(run(data, 25), whole)
        finally:
            ds.input_chunks = real

    def test_gzip_and_plain_agree(self):
        data = stream(8)
        self.assertEqual(run(gzip.compress(data), 5), run(data, 5))

    def test_multi_member_gzip(self):
        data = stream(8)
        mid = len(data) // 2
        gz = gzip.compress(data[:mid]) + gzip.compress(data[mid:])
        self.assertEqual(run(gz, 5), run(data, 5))

    def test_nested_record_start_is_malformed(self):
        bad = stream(0, extra=[b'<article key="a"><title>x</title><article key="b"></article>'])
        with self.assertRaises(ds.Malformed):
            run(bad, 5)

    def test_oversized_record_is_malformed(self):
        with self.assertRaises(ds.Malformed):
            run(stream(0, extra=[art(1, b"<note>" + b"x" * 5000 + b"</note>")]), 5,
                max_record_bytes=1000)

    def test_gt_inside_attribute_and_self_closing_record(self):
        extra = [b'<article key="a>b" mdate="1"><title>x</title></article>',
                 b'<book key="c"/>']
        out, c = run(stream(0, extra=extra), 2)
        self.assertEqual(c["works"], 2)
        self.assertIn(b'key="a>b"', out)

    def test_missing_root_is_malformed(self):
        with self.assertRaises(ds.Malformed):
            run(b"<?xml version='1.0'?>", 1)

    def test_deterministic(self):
        self.assertEqual(run(stream(30), 20), run(stream(30), 20))


class SampleTests(unittest.TestCase):
    def test_committed_sample(self):
        out, c = run(SAMPLE.read_bytes(), 1000)
        # 24 works plus 1 data record, as manifest decision Q-DBLP-4 records.
        self.assertEqual((c["works"], c["records"], c["complete"]), (24, 25, False))
        self.assertEqual(out.count(b" key="), 25)
        self.assertIn(b"&quot;", out)

    def test_sample_comes_back_byte_for_byte(self):
        data = SAMPLE.read_bytes()
        out, c = run(data, 1000)
        self.assertEqual(out, data)
        self.assertEqual(c["sha256"], hashlib.sha256(data).hexdigest())
        self.assertEqual(c["bytes"], len(data))

    def test_sample_prefix_of_five(self):
        out, c = run(SAMPLE.read_bytes(), 5)
        self.assertEqual(c["works"], 5)
        self.assertTrue(out.endswith(b"</dblp>\n"))


class CliTests(unittest.TestCase):
    def test_manifest_fields_and_checksum(self):
        with tempfile.TemporaryDirectory() as d:
            man = pathlib.Path(d) / "m.json"
            p = subprocess.run(
                [sys.executable, "-I", "-B", str(ROOT / "datasets/scripts/dblp_subset.py"),
                 "--max-works", "3", "--source-uri", "https://example.invalid/x.gz",
                 "--s3-key", "dblp-subset/k.xml", "--manifest-out", str(man)],
                input=gzip.compress(stream(9)), capture_output=True, check=True)
            m = json.loads(man.read_text())
            self.assertEqual(tuple(m), ds.MANIFEST_FIELDS)
            self.assertEqual(m["snapshot_label"], "2026-11-01")
            self.assertEqual(m["source_uri"], "https://example.invalid/x.gz")
            self.assertTrue(m["source_sha256"].startswith("UNVERIFIED"))
            self.assertEqual(m["subset_rule"], "custom-3")
            self.assertEqual((m["works"], m["records"]), (3, 3))
            self.assertEqual(m["bytes"], len(p.stdout))
            self.assertEqual(m["sha256"], hashlib.sha256(p.stdout).hexdigest())
            self.assertEqual(m["s3_key"], "dblp-subset/k.xml")

    def test_named_bounds(self):
        # Floors 100,000 and 250,000 (spec) plus a 2% margin for Hadoop rejects.
        self.assertEqual(ds.BOUNDS, {"integrated-100k": 102000, "burst-250k": 255000})
        self.assertEqual(ds.BOUNDS["integrated-100k"], 100000 * 102 // 100)
        self.assertEqual(ds.BOUNDS["burst-250k"], 250000 * 102 // 100)

    def test_no_walrus_for_python_37(self):
        self.assertNotIn(":=", (ROOT / "datasets/scripts/dblp_subset.py").read_text())

    def test_short_input_exit_codes(self):
        with tempfile.TemporaryDirectory() as d:
            base = [sys.executable, "-I", "-B", str(ROOT / "datasets/scripts/dblp_subset.py"),
                    "--bound", "integrated-100k", "--source-uri", "u", "--s3-key", "k",
                    "--manifest-out", str(pathlib.Path(d) / "m.json")]
            self.assertEqual(subprocess.run(base, input=stream(3), capture_output=True).returncode, 2)
            self.assertEqual(subprocess.run(base + ["--allow-short"], input=stream(3),
                                            capture_output=True).returncode, 0)
            self.assertEqual(subprocess.run(base, input=b"<x/>", capture_output=True).returncode, 3)

    def test_usage_errors(self):
        r = subprocess.run([sys.executable, "-I", "-B", str(ROOT / "datasets/scripts/dblp_subset.py"),
                            "--source-uri", "u", "--s3-key", "k", "--manifest-out", "m"],
                           input=b"", capture_output=True)
        self.assertEqual(r.returncode, 64)


if __name__ == "__main__":
    unittest.main()
