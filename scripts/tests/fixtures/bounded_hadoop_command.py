"""Exact command doubles for the bounded Hadoop publisher's filesystem boundary."""

import base64
import hashlib
import json
import os
from pathlib import Path
import re
import shutil
import sys
from urllib.parse import urlsplit


ROOT = Path(os.environ["SC_FIXTURE_ROOT"])


def hadoop(args):
    _, action, *params = args
    assert args[0] == "fs"
    uri = urlsplit(params[-1] if action == "-stat" else params[0])
    assert uri.scheme == "hdfs" and uri.netloc in ("", "fixture-hdfs")
    source = ROOT / "hdfs" / uri.path.lstrip("/")
    if action == "-stat":
        assert params[0] == "%b"
        print(source.stat().st_size)
    elif action == "-get":
        assert len(params) == 2
        shutil.copyfile(source, params[1])
    else:
        raise AssertionError(action)


def aws(args):
    service = args.index("s3api")
    action = args[service + 1]
    args = args[service + 2:]

    def value(flag):
        return args[args.index(flag) + 1]

    assert value("--expected-bucket-owner") == "123456789012"
    assert value("--bucket") == "fixture-curated"
    bucket = ROOT / "s3/fixture-curated"
    if action == "list-objects-v2":
        prefix = value("--prefix")
        assert prefix == "pipeline-work/fixture/hadoop/"
        keys = sorted(p.relative_to(bucket).as_posix()
                      for p in (bucket / prefix).rglob("*") if p.is_file())
        assert "--no-paginate" in args and "--max-keys" not in args
        limit = 1000
        print(json.dumps({"IsTruncated": len(keys) > limit, "KeyCount": min(len(keys), limit),
                          "Contents": [{"Key": key} for key in keys[:limit]]}))
        return
    key = value("--key")
    assert re.fullmatch(r"pipeline-work/fixture/hadoop/[a-zA-Z0-9._/-]+", key)
    path = bucket / key
    if action == "put-object":
        assert value("--if-none-match") == "*"
        assert value("--server-side-encryption") == "AES256"
        body = Path(value("--body")).read_bytes()
        checksum = base64.b64encode(hashlib.sha256(body).digest()).decode()
        assert value("--checksum-sha256") == checksum
        path.parent.mkdir(parents=True, exist_ok=True)
        with path.open("xb") as output:
            output.write(body)
        with (ROOT / "puts").open("a") as log:
            log.write(key + "\n")
        print(json.dumps({"ChecksumSHA256": checksum}))
        return
    body = path.read_bytes()
    etag = '"' + hashlib.sha256(body).hexdigest()[:32] + '"'
    if action == "get-object":
        assert value("--if-match") == etag
        Path(args[-1]).write_bytes(body)
    else:
        assert action == "head-object"
    print(json.dumps({"ContentLength": len(body), "ETag": etag}))


{"aws": aws, "hadoop": hadoop}[sys.argv[1]](sys.argv[2:])
