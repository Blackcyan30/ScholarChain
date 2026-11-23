"""P07-B1: bounded readback of four fixtures from an approved Phase 15 run."""

import argparse
import json
import os
from pathlib import Path
import re
import subprocess
import sys


REGION = "us-east-2"
REQUIRED = {
    "s3_bucket", "s3_key", "s3_hash_metadata_key", "s3_sha256",
    "dynamo_table", "dynamo_pk", "dynamo_sk",
    "dynamo_revision", "neptune_endpoint", "researcher_id", "vector_bucket",
    "vector_index", "vector_key", "text_hash", "text_s3_uri", "run_id",
}
INDEXES = {
    "researcher-profile-v1", "collaboration-community-v1", "paper-abstract-v1",
    "collaboration-path-v1", "topic-institution-summary-v1",
}


def load_fixtures(path):
    with path.open("rb") as stream:
        content = stream.read(16385)
    if len(content) > 16384:
        raise ValueError("fixture configuration exceeds 16 KiB")
    fixtures = json.loads(content)
    if not isinstance(fixtures, dict) or fixtures.keys() != REQUIRED:
        raise ValueError("configuration must contain exactly the documented fixture fields")
    revision = fixtures["dynamo_revision"]
    if type(revision) is not int or revision < 1:
        raise ValueError("dynamo_revision must be a positive integer")
    for field in REQUIRED - {"dynamo_revision"}:
        value = fixtures[field]
        if not isinstance(value, str) or not value.strip() or not value.isprintable():
            raise ValueError(f"{field} must be a nonblank printable string")
    for field in ("s3_sha256", "text_hash"):
        if not re.fullmatch(r"sha256:[a-f0-9]{64}", fixtures[field]):
            raise ValueError(f"{field} must be a prefixed SHA-256 digest")
    if not re.fullmatch(r"https://[a-z0-9.-]+\.us-east-2\.neptune\.amazonaws\.com:8182",
                        fixtures["neptune_endpoint"]):
        raise ValueError("neptune_endpoint must identify a us-east-2 Neptune endpoint on 8182")
    if fixtures["vector_index"] not in INDEXES:
        raise ValueError("unrecognized ScholarChain vector index")
    return fixtures


def read_fixtures(args, fixture):
    env = dict(os.environ, AWS_MAX_ATTEMPTS="1", AWS_RETRY_MODE="standard",
               AWS_IGNORE_CONFIGURED_ENDPOINT_URLS="true", AWS_PAGER="",
               AWS_EC2_METADATA_DISABLED="true")
    for key in ("AWS_ACCESS_KEY_ID", "AWS_SECRET_ACCESS_KEY", "AWS_SESSION_TOKEN",
                "AWS_SECURITY_TOKEN", "AWS_WEB_IDENTITY_TOKEN_FILE", "AWS_ROLE_ARN"):
        env.pop(key, None)
    command = [
        "aws", "--profile", args.profile, "--region", args.region, "--no-cli-pager",
        "--no-paginate", "--output", "json", "--cli-connect-timeout", str(args.timeout),
        "--cli-read-timeout", str(args.timeout),
    ]

    def read(service, operation, request, extra=()):
        result = subprocess.run(
            command + [service, operation, "--cli-input-json", json.dumps(request), *extra],
            env=env, capture_output=True, timeout=args.timeout,
        )
        if result.returncode:
            raise ValueError(f"{service} {operation} failed with exit {result.returncode}")
        return json.loads(result.stdout)

    object_head = read("s3api", "head-object", {
        "Bucket": fixture["s3_bucket"], "Key": fixture["s3_key"],
    })
    require(object_head.get("Metadata", {}).get(fixture["s3_hash_metadata_key"])
            == fixture["s3_sha256"],
            "ordinary S3 stored SHA-256 metadata mismatch")

    row = read("dynamodb", "get-item", {
        "TableName": fixture["dynamo_table"],
        "Key": {"pk": {"S": fixture["dynamo_pk"]}, "sk": {"S": fixture["dynamo_sk"]}},
        "ConsistentRead": True,
        "ProjectionExpression": "pk, sk, #revision",
        "ExpressionAttributeNames": {"#revision": "revision"},
    }).get("Item", {})
    require(row.get("pk") == {"S": fixture["dynamo_pk"]}
            and row.get("sk") == {"S": fixture["dynamo_sk"]}
            and row.get("revision") == {"N": str(fixture["dynamo_revision"])},
            "DynamoDB item key or revision mismatch")

    researchers = read("neptunedata", "execute-open-cypher-query", {
        "openCypherQuery": "MATCH (r:Researcher) WHERE id(r) = $id RETURN id(r) AS id LIMIT 1",
        "parameters": json.dumps({"id": fixture["researcher_id"]}),
    }, ("--endpoint-url", fixture["neptune_endpoint"]))
    require(researchers.get("results") == [{"id": fixture["researcher_id"]}],
            "Neptune researcher ID mismatch")

    vectors = read("s3vectors", "get-vectors", {
        "vectorBucketName": fixture["vector_bucket"], "indexName": fixture["vector_index"],
        "keys": [fixture["vector_key"]], "returnData": False, "returnMetadata": True,
    }).get("vectors", [])
    require(len(vectors) == 1 and vectors[0].get("key") == fixture["vector_key"],
            "S3 Vectors key mismatch")
    metadata = vectors[0].get("metadata") or {}
    require(metadata.get("textHash") == fixture["text_hash"]
            and metadata.get("textS3Uri") == fixture["text_s3_uri"]
            and metadata.get("runId") == fixture["run_id"],
            "S3 Vectors provenance metadata mismatch")


def require(condition, message):
    if not condition:
        raise ValueError(message)


def main():
    parser = argparse.ArgumentParser(description=__doc__, allow_abbrev=False)
    parser.add_argument("--enable-aws", action="store_true", required=True)
    parser.add_argument("--profile", required=True)
    parser.add_argument("--region", choices=[REGION], required=True)
    parser.add_argument("--config", type=Path, required=True)
    parser.add_argument("--timeout", type=int, required=True,
                        help="seconds per CLI operation, from 1 to 30")
    args = parser.parse_args()
    if not args.profile.strip():
        parser.error("an approved named AWS profile is required")
    if not 1 <= args.timeout <= 30:
        parser.error("--timeout must be between 1 and 30 seconds")
    try:
        read_fixtures(args, load_fixtures(args.config))
    except subprocess.TimeoutExpired:
        sys.exit("storage Phase 15 failed: CLI operation timed out")
    except (OSError, ValueError) as error:
        sys.exit(f"storage Phase 15 failed: {error}")
    print("PASS: four Phase 15 storage fixture readbacks")


if __name__ == "__main__":
    main()
