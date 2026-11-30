HARNESS: claude-code
MODEL: sonnet (Sonnet 5.5), default effort

STATUS: COMPLETE
OWNER: experiment-engineer
WORK ORDER: P15-T22 final integrated Spark manifest
FILES CREATED: experiments/phase15-course/approved-draft/p15-spark-100k-1.final.json
FILES MODIFIED: none
COMMANDS RUN: python3 -B edit script from the draft; diff -u; course_experiment.py --validate-only; shasum -a 256; cat of the deploy receipt (read-only)
TEST RESULTS: none
VALIDATION RESULTS:
- python3 -B scripts/lib/course_experiment.py --manifest experiments/phase15-course/approved-draft/p15-spark-100k-1.final.json --validate-only - pass: "experiment manifest shape verified, human approval unchecked, SHA-256 8453b9d1b6ceedfa0afbb519d2c5d34547106ee08ac3c070d0b459260a9573f2"
- shasum -a 256 of the file - 8453b9d1b6ceedfa0afbb519d2c5d34547106ee08ac3c070d0b459260a9573f2
- Receipt cross-checks (the deploy receipt file's own SHA matched 1e3a6960...f87): plan SHA, commit, inputInventorySha256 56e3168e...2e59 (equals the H2 report's input inventory SHA), hadoopRunId p15-hadoop-100k-2, maxVectorDocuments 10500, versionArn ...:bounded-pipeline:7 all agree.
- diff -u against the draft (placeholders only; runId, limits, maxCostUsd 1.05 untouched):
  commit <B2_REVISION_COMMIT> -> 6cc9fcffc7877470bdcf3d5173767db91bdbf3c7
  dataset.inputSha256 <HADOOP_INPUT_INVENTORY_SHA256> -> 56e3168e841f6155d30beb4f1a80711b17aa6a0059b40d4eae744238e6742e59
  planSha256 <C2_PLAN_SHA256> -> 332b8289a9b90074a1fb0c995b78fe95a2aa9ed7a773a9af42cd585fe7a0f0d2
  deploymentReceiptSha256 <C2_DEPLOY_RECEIPT_SHA256> -> 1e3a69605456da437949acbd87b9c4505400187ea654b902faaf9543d5be3f87
ASSUMPTIONS: the Spark-stage inputSha256 is the Hadoop input inventory SHA (the stage binding uses inputInventorySha256), not the publication index SHA.
RISKS: the stage manifest schema has no vector-cap or version field, so 10500 and version :7 live only in the deploy receipt and the workflow binding, not in this file; the manifest is not yet committed on approved main or approved at the human gate.
MANUAL ACTION REQUIRED: commit and gate-approve the manifest SHA before --execute
BLOCKED-ON OWNER: none
BLOCKED-ON EVIDENCE: none
NEXT GATE: human gate approving manifest SHA 8453b9d1...573f2
