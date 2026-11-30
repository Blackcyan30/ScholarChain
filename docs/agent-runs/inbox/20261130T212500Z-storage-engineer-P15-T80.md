HARNESS: claude-code
MODEL: sonnet (Sonnet 5.5), standard tier

STATUS: COMPLETE
OWNER: storage-engineer
WORK ORDER: P15-T80, locate and conditionally clear the Unknown Neptune claim (nothing run)

FILES CREATED: this report only
FILES MODIFIED: none
COMMANDS RUN: grep and sed reads only; nothing against AWS.
TEST RESULTS: not run (no source change)
VALIDATION RESULTS: n/a

## 1. The claim row
- Table: the ArtifactRegistry table, named `${name_prefix}-artifact-registry` (data.tf:8, foundation.tf:2 `name_prefix = "scholarchain-${var.environment}"`, environment "course"), so `scholarchain-course-artifact-registry`. This is inferred from Terraform; confirm with `aws dynamodb list-tables` before use.
- Key attributes (AwsDynamoPort.scala:27): `pk` (S) and `sk` (S).
  - `sk` = `neptune-load-submission-v1` (DynamoSubmissionLedger.scala KeyVersion).
  - `pk` = `neptune:<accountId>:us-east-2:<clusterResourceId>:<digest>`, where the prefix is `ledgerPrefix` (NeptuneLoadConfig.scala:26) and the digest is `sha256Hex(host + path)` of the manifest `artifactUri` without scheme (DynamoSubmissionLedger.scala validatedKey, ClusterLedger NeptuneLoadCommand.scala:257-261). Here account 762197749394 and cluster resource id cluster-6U7NUCR4HNG6LV22LBQAUYJ3EY (from the gate). So the pk starts with `neptune:762197749394:us-east-2:cluster-6U7NUCR4HNG6LV22LBQAUYJ3EY:`. I could not compute the 64-hex digest: it needs the exact artifactUri; scan below finds it.
- Other attributes: `payload` (S, JSON `{"manifest":{...},"state":"Unknown","loadId":[]}`; upickle writes the enum as a string), `revision` (N, an even number, 2 for a fresh Unknown), no `expiresAt`.

## 2. Read-only look (scan, small table, find the pk first)
```
aws dynamodb scan --table-name scholarchain-course-artifact-registry --filter-expression "begins_with(pk, :p) AND sk = :s" --expression-attribute-values '{":p":{"S":"neptune:762197749394:us-east-2:cluster-6U7NUCR4HNG6LV22LBQAUYJ3EY:"},":s":{"S":"neptune-load-submission-v1"}}' --profile scholarchain-project --region us-east-2 --no-cli-pager
```
Expect exactly one item whose payload names `run:c328ffc9a8715ef1457d82ae4bd7c4fb`, the export URI, `"state":"Unknown"`, and revision 2. Then, with the pk copied from it:
```
aws dynamodb get-item --table-name scholarchain-course-artifact-registry --key '{"pk":{"S":"<PK FROM SCAN>"},"sk":{"S":"neptune-load-submission-v1"}}' --consistent-read --profile scholarchain-project --region us-east-2 --no-cli-pager
```

## 3. Conditional delete (one command, human runs it after reading step 2)
`<EXPORT-URI>` is the artifactUri string exactly as in the payload.
```
aws dynamodb delete-item --table-name scholarchain-course-artifact-registry --key '{"pk":{"S":"<PK FROM SCAN>"},"sk":{"S":"neptune-load-submission-v1"}}' --condition-expression "revision = :rev AND contains(payload, :run) AND contains(payload, :uri) AND contains(payload, :state)" --expression-attribute-values '{":rev":{"N":"2"},":run":{"S":"run:c328ffc9a8715ef1457d82ae4bd7c4fb"},":uri":{"S":"<EXPORT-URI>"},":state":{"S":"\"state\":\"Unknown\""}}' --return-values ALL_OLD --profile scholarchain-project --region us-east-2 --no-cli-pager
```
- Safety: `revision = 2` means the row is a settled Unknown, never a newer claim (a re-acquire writes revision 3 as Claimed, a Submitted receipt is a different state). The condition fails with ConditionalCheckFailedException if the state, run, URI or revision differs. `--return-values ALL_OLD` prints the deleted row as evidence; keep it in the gate record.
- If the scan shows revision other than 2, adjust `:rev` to the shown even number only after reading the payload. If the state shows anything other than Unknown, do not delete.
- The string match on `"state":"Unknown"` is my reading of the upickle output; check it against the scan payload before running.
- After deletion the next submit reaches `create` (attribute_not_exists) and acquires a fresh claim at revision 1. The ledger sees no Unsent or Unknown, so the loader submits normally.

## 4. Anything else to reset
- Ledger: nothing else in DynamoDB (one row per run and cluster; no lease row, no attempt counter in the table).
- The Neptune-side: none; no job exists per the human's ruling.
- Gate and launcher (infra-engineer's area, not the storage code): `APPROVED-LOADER-MAX-ATTEMPTS` is read from the human gate (scripts/lib/neptune_loader_launch.py:93-111) and compared with the number of entries in the window's local receipt `loader.evidence` (neptune_loader_launch.py:455 `len(entries) >= approval.max_attempts`). The `.intent.json` and `.attempt-N.json` files are `_create_once`, never overwritten (lines 382-392). If Z3 is a new signed window (new gate, new evidence path), the counter starts at zero and the old intent does not apply ("belongs to another window" is checked at 383). If it reuses the old window's evidence path, the failed attempt stays counted and the old intent stays; the gate then needs `APPROVED-LOADER-MAX-ATTEMPTS` of at least attempts-so-far + 1 (the previous gate set 4). I did not read the receipt contents.
- IAM lease: the loader's role lease is per window (neptune_loader_launch.py:38 and 378); a new window issues a new one.
- Image: the rerun needs the loader image with the longer Neptune client timeouts (60 s call, 59 s attempt for a non-sample run, NeptuneLoadConfig.scala:30-31) and the P15-T44 caps, or it ends held-unknown again and writes a new Unknown claim.

ASSUMPTIONS: table name and digest scheme as read from code and Terraform; the payload JSON shape from upickle defaults.
RISKS: a delete under the wrong ruling would allow a double load if a job actually existed; the loader job list (needs ListLoaderJobs, see P15-T72) would be the proof, and the human ruled on volume evidence only. Not a source change; MODULE.md needs nothing.
MANUAL ACTION REQUIRED: human runs scan, get-item, then the conditional delete, and files the ALL_OLD output.
BLOCKED-ON OWNER: none
BLOCKED-ON EVIDENCE: none
NEXT GATE: Z3 launch after the delete and the gate attempts check.
