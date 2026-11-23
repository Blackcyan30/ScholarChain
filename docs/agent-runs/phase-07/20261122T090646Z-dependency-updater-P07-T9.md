HARNESS: codex
MODEL: gpt-6.1-terra, medium
STATUS: COMPLETE
OWNER: dependency-updater
WORK ORDER: P07-T9
FILES CREATED: this report.
FILES MODIFIED: none.
COMMANDS RUN: curl for Maven metadata and four versioned POM headers;
curl for GitHub release and advisory API data; date -u.
TEST RESULTS: none; no dependency or version was changed.
VALIDATION RESULTS: Maven metadata and GitHub latest release - PASS, 2.59.7.
Release published 2026-11-21 UTC; checked 2026-11-22.
https://github.com/aws/aws-sdk-java-v2/releases/tag/2.59.7
Four Maven POM header checks - PASS, HTTP 200 for 2.59.7 modules `s3`,
`neptunedata`, `dynamodb`, `s3vectors` in group `software.amazon.awssdk`.
https://repo.maven.apache.org/maven2/software/amazon/awssdk/s3vectors/maven-metadata.xml
AWS API documentation lists vector index and vector operations, and Neptune data
loading and openCypher queries.
https://docs.aws.amazon.com/java/api/latest/software/amazon/awssdk/services/s3vectors/S3VectorsClient.html
https://docs.aws.amazon.com/java/api/latest/software/amazon/awssdk/services/neptunedata/NeptunedataClient.html
Java 17 meets the documented Java 8-or-later requirement.
https://docs.aws.amazon.com/sdk-for-java/latest/developer-guide/setup-java-buildtool.html
GHSA-443w-3rq3-5m5h covers CloudFront signing through 2.41.29, fixed in 2.41.30;
2.59.7 lies outside that affected range.
https://github.com/aws/aws-sdk-java-v2/security/advisories/GHSA-443w-3rq3-5m5h
ASSUMPTIONS: Manifest-driven batching avoids SQS; model calls remain behind a port.
RAG can use storage's public ports without a separate direct SDK module.
RISKS: `s3vectors` brings AWS JSON protocol and AWS-shaded Jackson transitively.
Build-owner review must reconcile this with the project's uPickle-only rule.
https://repo.maven.apache.org/maven2/software/amazon/awssdk/json-utils/2.59.7/json-utils-2.59.7.pom
MANUAL ACTION REQUIRED: none.
BLOCKED-ON OWNER: none.
BLOCKED-ON EVIDENCE: none.
NEXT GATE: build-engineer adds the ledger entry and necessary storage dependencies;
resolve dependencies and run sourced `sbt check` before acceptance.
