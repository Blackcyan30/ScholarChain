HARNESS: claude-code
MODEL: Sonnet 5.5, effort low (work order)

STATUS: FAILED
OWNER: experiment-engineer
WORK ORDER: P15-RUN-S2, run p15-spark-100k-2 (manifest SHA 3be1e4f0...0c8ca4, REL 76b58b1)
FILES CREATED: experiments/p15-spark-100k-2/raw/ (runner/ four json files, cluster-summary.json, steps.json, execution-history-tail.json, emr-logs/, s3-listing.txt, s3-graph/ with _SUCCESS, _counters.json, _load-manifests.ndjson, _run-manifest.json, _publication-index.sha256 and .linecount); parquet parts and the 34 MB index were not downloaded
FILES MODIFIED: none; REL status empty at the end
COMMANDS RUN: cd REL; source toolchain/env.sh; PATH=<t2 phase-12-tools>:$PATH bash scripts/run-experiment.sh --course --execute (gate docs/agent-runs/phase-15/human-gate.md, plan course-p15-76b58b1-c3.tfplan, receipt hadoop-76b58b1-c3.json); read-only aws emr, stepfunctions and s3 calls
TEST RESULTS: none
VALIDATION RESULTS:
- run-experiment.sh --execute - FAIL, exit 1. Verbatim: "==> experiment failed: oversized or incomplete Spark object _publication-index.ndjson". The workflow itself SUCCEEDED (awsStatus SUCCEEDED, version :9); the runner's readback validation failed (pipelineStatus VALIDATION_FAILED).
- The Spark step COMPLETED. The index object is 34,365,456 bytes, 220,290 lines, which is probably over the runner's size cap (not read from the runner source).
- Cluster j-0024586DJ4W50SFQTJF (emr-spark-8.2.0, 1 primary + 1 core m6g.xlarge): 10:32:50 to 11:06:45 CST (33.9 min), TERMINATED; step 10:36:40 to 11:04:52 (28.2 min); workflow 10:32:50 to 11:07:33 (34.7 min); NormalizedInstanceHours 16; estimated cost about $0.21 plus EBS (estimate, not billing).
- Active EMR clusters after the run: none.
- Readback SHAs (computed by me from S3, not accepted by the runner): _publication-index.ndjson sha256 fef2f9bcea2ca62e68ce9d3745220fe60d482d7ec834e7643ed28e20b0e84853 (equals the seal's content "sha256:fef2f9bc..."); _SUCCESS sha256 57a7e192e16bd4b877e5c774583cf9e02a163f77100a3561b2996c5b6ec052d5; _load-manifests.ndjson sha256 9f2059e347b8aa64342b98be7e069ef2c31c2bca9f3486befb164a9079e98fee (322 lines; this is a file hash, I did not verify it is the term "loadManifestsSha256"); _counters.json 71721d91...341bd; _run-manifest.json 96963a65...50d33a.
- Counters: vector-documents-total 734,551; kept 10,500 (3,500 each of researcher-profile, collaboration-path, community-summary; 0 paper-abstract; 0 topic-institution); edges 1,002,991 (coauthor-edges 605,361); nodes 695,412; components 297,590 rows, 88,182 component sizes, largest component 62, 2 component rounds; community-sizes 227,553, memberships 297,590; integrity-violations 0; works 100,046.
- Publication prefix: s3://scholarchain-course-762197749394-us-east-2-graph/pipeline-work/p15-spark-100k-2/spark/run_id=c328ffc9a8715ef1457d82ae4bd7c4fb/window=1989-2026/
ASSUMPTIONS: the extra read-only S3 downloads and the stream hash of the index are within "read-only evidence".
RISKS: The runner reports FAILED although the Spark data are published; downstream use of the index SHA needs a human or owner ruling on that readback limit. No retry made. Raw files uncommitted.
MANUAL ACTION REQUIRED: human decides whether to accept this evidence or raise the runner's index size limit (infra-engineer or spark-engineer) and rerun the readback.
BLOCKED-ON OWNER: infra-engineer (runner readback cap) with the human
BLOCKED-ON EVIDENCE: "==> experiment failed: oversized or incomplete Spark object _publication-index.ndjson"
NEXT GATE: human ruling on the readback failure
