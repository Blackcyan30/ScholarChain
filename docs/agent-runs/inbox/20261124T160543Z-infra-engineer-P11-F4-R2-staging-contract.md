# Bounded Hadoop staging approval consumption

This supersedes the claim timing and resume limits in
`20261124T155936Z-infra-engineer-P11-F4-R1-staging-contract.md`.
The stage command lines and other gate fields carry forward.

An approval with signed PUT object IDs allows one `--upload` and one read-only
`--resume` under the same `APPROVED-STAGING-ATTEMPT-ID` and checkout ID.
Each command creates its own irreversible local claim after local validation and
before STS or S3 calls.
A cloud preflight failure consumes that command's allowance, even with zero PUTs.
Concurrent and later duplicates issue zero calls, regardless of the receipt path.

Run `--resume` after the upload command exits, using the same approved gate and
manifest and a new receipt path.
The resume requires a matching local upload claim and uses only identity and HEAD
calls.
For any additional read-only reconciliation, obtain fresh C13 approval and set a new
`APPROVED-STAGING-ATTEMPT-ID` with `APPROVED-STAGING-PUT-OBJECTS: none`.
That approval accepts one `--resume` directly and authorizes zero uploads.
For remaining writes, use fresh C13 approval with a new attempt ID and the exact
missing object IDs as before.

| Mode | STS | Bucket HEADs | Object HEADs | PUTs |
| --- | ---: | ---: | ---: | ---: |
| Upload | 1 | 2 | 8 | 4 |
| Resume | 1 | 2 | 4 | 0 |
| Duplicate | 0 | 0 | 0 | 0 |

The initial upload and one resume allow at most 20 S3 requests and two STS calls.
The $0.01 staging-only proposal uses the prior 136,327,467-byte storage cap and AWS
example rates.
Confirm the current Ohio prices, retention and course balance for C13 approval.
