HARNESS: codex
MODEL: gpt-6.2-sol high

STATUS: COMPLETE
OWNER: infra-engineer
WORK ORDER: C24-STEP9-PUBLISHER
FILES CREATED:
- `scripts/lib/bounded_hadoop_publication.py`
- `scripts/tests/test_bounded_hadoop_publication.py`
- `scripts/tests/fixtures/bounded_hadoop_command.py`
- This report.
FILES MODIFIED: none
COMMANDS RUN: Python unittest discovery, CLI help and local sample replay.
TEST RESULTS: `python3 -B -m unittest discover -s scripts/tests` passed 53/53.
  Initial publisher test discovery failed 6/6 with the entry point missing.
  The HDFS namespace test failed before its guard and passed in the suite.
VALIDATION RESULTS: `publish --help` passed.
  The local replay used actual Hadoop gzip bytes with fixture-only HDFS URI and
  commit substitutions and corresponding metadata rehashes.
  Fake S3 publish and readback returned 264 accepted, zero rejected and 107 v3 pairs.
ASSUMPTIONS: The pinned course sample is the only supported input.
  The EMR primary supplies HDFS, Python and AWS CLI v2 with conditional PUT support.
RISKS: Unstaged draft. Managed EMR, real S3 and IAM enforcement remain unverified.
MANUAL ACTION REQUIRED: none
BLOCKED-ON OWNER: none
BLOCKED-ON EVIDENCE: none
NEXT GATE: Review and wire the [CLI contract][cli].
  Invoke `publish` on the primary after the driver writes its result file.
  Its last key is `pipeline-work/<run-id>/hadoop/_PUBLICATION_SUCCESS`.
  Invoke `verify` independently with read-only credentials before recording success.
  The readback JSON supplies checksums and S3 pointers for J09 and its Spark
  input inventory. The inventory has no Phase 5 decisions.
  Two adjacent Python files and the pinned Hadoop JAR must be release artifacts.

[cli]: ../../../scripts/lib/bounded_hadoop_publication.py
