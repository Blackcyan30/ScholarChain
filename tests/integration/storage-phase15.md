# Phase 15 storage fixture readback

P07-B1 remains pending until the human approves the Phase 15 environment, named AWS
profile, and cost, and the bounded pipeline has produced fixtures in `us-east-2`.
Run from a host with network access to Neptune and AWS CLI read access to the four
configured resources.

```sh
python3 tests/integration/storage_phase15.py --enable-aws \
  --profile "$SCHOLARCHAIN_APPROVED_PROFILE" --region us-east-2 \
  --config "$SCHOLARCHAIN_STORAGE_FIXTURES" --timeout 15
```

The config is a JSON object with these fields from the approved run.
All fields are strings except the integer `dynamo_revision`.

| Fields | Fixture |
|---|---|
| `s3_bucket`, `s3_key`, `s3_hash_metadata_key`, `s3_sha256` | One versioned object |
| `dynamo_table`, `dynamo_pk`, `dynamo_sk`, `dynamo_revision` | One existing row |
| `neptune_endpoint`, `researcher_id` | One loaded researcher |
| `vector_bucket`, `vector_index`, `vector_key` | One published vector |
| `text_hash`, `text_s3_uri`, `run_id` | Expected vector provenance |

Use `sha256:` plus 64 lowercase hexadecimal digits for both digests.
Use the Neptune HTTPS data endpoint on port 8182.
Set the timeout between 1 and 30 seconds per command.
The runner checks S3 digest metadata, the DynamoDB row key and revision, the Neptune
researcher ID, and the vector key and text provenance.
It makes at most four read requests, with one attempt per request and no pagination.

P07-B5 remains pending for AWS documentation-backed service limits, Neptune CSV
conformance, verification of immutable artifact bytes, and durable load replay.
Those checks require the production verifier and submission ledger before running a
verified load under the approved Phase 15 plan.
