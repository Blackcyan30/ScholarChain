#!/usr/bin/env python3
"""Bounded DBLP subset producer (stream filter). Owner: dataset-engineer.

Reads the pinned DBLP release (gzip or plain XML) from stdin, copies the prolog and the
first N complete work records in stream order to stdout, closes the document with
</dblp>, and writes a producer manifest (JSON) to --manifest-out. It never opens the
network and never writes the XML to disk; fetch-dblp-subset.sh pipes it between curl and
`aws s3 cp -` inside a cloud job.

Subset rule (manifest dblp.subset_rule.bounded_producer): the first N complete records
whose element is a work (article, inproceedings, proceedings, book, incollection,
phdthesis, mastersthesis) in stream order, plus every complete non-work record (data,
www, person) that precedes the Nth work. A record cut by the end of input is dropped.
Records are copied byte for byte (entities such as &ouml; stay as written; the DOCTYPE
is kept verbatim and no DTD or entity is ever loaded or expanded here). Each record is
followed by one newline. Needs Python 3.7 or newer (from __future__ annotations); stdlib only.

Exit status: 0 done; 2 input ended or closed before N works (unless --allow-short);
3 malformed or oversized input (a record start inside a record, a record above
--max-record-bytes); 64 usage error.
"""
from __future__ import annotations

import argparse
import hashlib
import json
import re
import sys
import zlib
from typing import BinaryIO

WORK_ELEMENTS = frozenset(
    ["article", "inproceedings", "proceedings", "book", "incollection", "phdthesis",
     "mastersthesis"])
# Same list as DblpXmlInputFormat.DefaultRecordElements (Hadoop reader).
RECORD_ELEMENTS = WORK_ELEMENTS | {"www", "person", "data"}
# Named bounds count works with a 2% margin above the floors they serve (100,000 and
# 250,000), because Hadoop rejects some records (see the manifest, Q-DBLP-4 notes).
BOUNDS = {"integrated-100k": 102_000, "burst-250k": 255_000}
MANIFEST_FIELDS = ("snapshot_label", "source_uri", "source_sha256", "subset_rule", "works",
                   "records", "bytes", "sha256", "s3_key")
DEFAULT_MAX_RECORD_BYTES = 16 * 1024 * 1024  # as the Hadoop reader
CHUNK = 1 << 20

_START = re.compile(rb"<([A-Za-z_:][^\s/>]*)((?:\"[^\"]*\"|'[^']*'|[^>\"'])*)>")
_END = re.compile(rb"</([^\s>]+)\s*>")


class Malformed(Exception):
    pass


def input_chunks(src: BinaryIO, chunk: int = CHUNK):
    """Yield decompressed bytes; gzip is detected by its magic, multi-member allowed."""
    first = src.read(chunk)
    while first and len(first) < 2:  # the magic needs two bytes, whatever the chunk size
        more = src.read(chunk)
        if not more:
            break
        first += more
    if not first:
        return
    if first[:2] != b"\x1f\x8b":
        yield first
        data = src.read(chunk)
        while data:
            yield data
            data = src.read(chunk)
        return
    d = zlib.decompressobj(16 + zlib.MAX_WBITS)
    data = first
    while data:
        while data:
            out = d.decompress(data)
            if out:
                yield out
            if d.eof:
                data = d.unused_data
                if data[:2] == b"\x1f\x8b":
                    d = zlib.decompressobj(16 + zlib.MAX_WBITS)
                else:
                    data = b""  # trailing zero padding after the last member
                    break
            else:
                data = b""
        data = src.read(chunk)


def _skip_markup(buf: bytes, i: int):
    """Comment, CDATA or PI at buf[i:]; return the end index, None if incomplete, or -1
    when buf[i:] is none of them."""
    for opener, closer in ((b"<!--", b"-->"), (b"<![CDATA[", b"]]>"), (b"<?", b"?>")):
        if buf.startswith(opener, i):
            j = buf.find(closer, i + len(opener))
            return None if j < 0 else j + len(closer)
        if opener.startswith(buf[i:i + len(opener)]) and len(buf) - i < len(opener):
            return None
    return -1


def scan_record(buf: bytes, pos: int):
    """buf[pos] is '<' of a record start tag. Return (name, end) with end just after the
    closing tag, or None when the record is not complete in buf."""
    m = _START.match(buf, pos)
    if not m:
        return None
    name = m.group(1)
    if m.group(2).endswith(b"/"):
        return name, m.end()
    depth = 1
    i = m.end()
    while True:
        j = buf.find(b"<", i)
        if j < 0:
            return None
        skipped = _skip_markup(buf, j)
        if skipped is None:
            return None
        if skipped != -1:
            i = skipped
            continue
        if buf.startswith(b"</", j):
            e = _END.match(buf, j)
            if not e:
                return None
            depth -= 1
            i = e.end()
            if depth == 0:
                return name, i
            continue
        s = _START.match(buf, j)
        if not s:
            return None
        if s.group(1).decode("latin-1") in RECORD_ELEMENTS:
            raise Malformed(f"record element <{s.group(1).decode('latin-1')}> starts "
                            f"inside an unclosed <{name.decode('latin-1')}> record")
        if not s.group(2).endswith(b"/"):
            depth += 1
        i = s.end()


def produce(src: BinaryIO, out: BinaryIO, max_works: int,
            max_record_bytes: int = DEFAULT_MAX_RECORD_BYTES) -> dict:
    """Stream src to out; return counters and the output digest. Raises Malformed."""
    sha = hashlib.sha256()
    nbytes = 0

    def emit(b: bytes) -> None:
        nonlocal nbytes
        out.write(b)
        sha.update(b)
        nbytes += len(b)

    buf = b""
    pos = 0
    in_root = False
    closed = False  # saw </dblp> in the input
    works = records = 0
    chunks = input_chunks(src)
    eof = False
    while works < max_works and not closed:
        advanced = False
        lt = buf.find(b"<", pos)
        if lt >= 0:
            skipped = _skip_markup(buf, lt)
            if skipped is None:
                pass
            elif skipped != -1:
                if not in_root:
                    emit(buf[pos:skipped])
                pos = skipped
                advanced = True
            elif buf.startswith(b"<!", lt):  # DOCTYPE, possibly with an internal subset
                depth, i, end = 0, lt + 2, None
                while i < len(buf):
                    c = buf[i]
                    if c == 0x5B:
                        depth += 1
                    elif c == 0x5D:
                        depth -= 1
                    elif c == 0x3E and depth <= 0:
                        end = i + 1
                        break
                    i += 1
                if end is not None:
                    emit(buf[pos:end] if not in_root else b"")
                    pos = end
                    advanced = True
            elif buf.startswith(b"</", lt):
                e = _END.match(buf, lt)
                if e:
                    if e.group(1) != b"dblp":
                        raise Malformed(f"unexpected end tag </{e.group(1).decode('latin-1')}>")
                    closed = True
                    pos = e.end()
                    advanced = True
            elif not in_root:
                m = _START.match(buf, lt)
                if m:
                    if m.group(1) != b"dblp":
                        raise Malformed("root element is not <dblp>")
                    emit(buf[pos:m.end()] + b"\n")
                    in_root = True
                    pos = m.end()
                    advanced = True
            else:
                rec = scan_record(buf, lt)
                if rec is not None:
                    name, end = rec
                    if name.decode("latin-1") not in RECORD_ELEMENTS:
                        raise Malformed(f"unknown top-level element <{name.decode('latin-1')}>")
                    if end - lt > max_record_bytes:
                        raise Malformed(f"record above {max_record_bytes} bytes")
                    emit(buf[lt:end] + b"\n")
                    records += 1
                    if name.decode("latin-1") in WORK_ELEMENTS:
                        works += 1
                    pos = end
                    advanced = True
                elif len(buf) - lt > max_record_bytes:
                    raise Malformed(f"record above {max_record_bytes} bytes")
        else:
            if not in_root:
                emit(buf[pos:])  # prolog whitespace, kept so chunk size never matters
            pos = len(buf)  # between records, text is dropped
        if advanced:
            continue
        if eof:
            break  # truncated tail: dropped
        try:
            data = next(chunks)
        except StopIteration:
            eof = True
            continue
        buf = buf[pos:] + data
        pos = 0
        # compact is implicit: the consumed prefix is dropped on every refill
    if not in_root:
        raise Malformed("no <dblp> root element found")
    emit(b"</dblp>\n")
    return {"works": works, "records": records, "bytes": nbytes,
            "sha256": sha.hexdigest(), "complete": works >= max_works}


def build_manifest(counts: dict, *, snapshot_label: str, source_uri: str,
                   source_sha256: str, subset_rule: str, s3_key: str) -> dict:
    return {"snapshot_label": snapshot_label, "source_uri": source_uri,
            "source_sha256": source_sha256, "subset_rule": subset_rule,
            "works": counts["works"], "records": counts["records"],
            "bytes": counts["bytes"], "sha256": counts["sha256"], "s3_key": s3_key}


def main(argv=None, stdin=None, stdout=None) -> int:
    ap = argparse.ArgumentParser(description=__doc__.split("\n")[0])
    ap.add_argument("--bound", choices=sorted(BOUNDS), help="named bound (sets --max-works)")
    ap.add_argument("--max-works", type=int, help="explicit N, only for tests and samples")
    ap.add_argument("--snapshot-label", default="2026-11-01")
    ap.add_argument("--source-uri", required=True)
    ap.add_argument("--source-sha256", default="UNVERIFIED: not published for the release")
    ap.add_argument("--s3-key", required=True)
    ap.add_argument("--manifest-out", required=True, help="small JSON file, not the corpus")
    ap.add_argument("--max-record-bytes", type=int, default=DEFAULT_MAX_RECORD_BYTES)
    ap.add_argument("--allow-short", action="store_true",
                    help="exit 0 when the input holds fewer than N works")
    try:
        a = ap.parse_args(argv)
    except SystemExit as e:
        return 64 if e.code else 0
    if (a.bound is None) == (a.max_works is None):
        print("give exactly one of --bound and --max-works", file=sys.stderr)
        return 64
    n = BOUNDS[a.bound] if a.bound else a.max_works
    if n < 1:
        print("--max-works must be at least 1", file=sys.stderr)
        return 64
    rule = a.bound or f"custom-{n}"
    src = stdin if stdin is not None else sys.stdin.buffer
    out = stdout if stdout is not None else sys.stdout.buffer
    try:
        counts = produce(src, out, n, a.max_record_bytes)
    except (Malformed, zlib.error) as e:
        print(f"dblp_subset: malformed input: {e}", file=sys.stderr)
        return 3
    out.flush()
    manifest = build_manifest(counts, snapshot_label=a.snapshot_label,
                              source_uri=a.source_uri, source_sha256=a.source_sha256,
                              subset_rule=rule, s3_key=a.s3_key)
    with open(a.manifest_out, "w", encoding="utf-8") as f:
        json.dump(manifest, f, indent=2)
        f.write("\n")
    print(f"dblp_subset: {counts['works']} works, {counts['records']} records, "
          f"{counts['bytes']} bytes, sha256 {counts['sha256']}", file=sys.stderr)
    if not counts["complete"] and not a.allow_short:
        print(f"dblp_subset: only {counts['works']} of {n} works before the end of input",
              file=sys.stderr)
        return 2
    return 0


if __name__ == "__main__":
    sys.exit(main())
