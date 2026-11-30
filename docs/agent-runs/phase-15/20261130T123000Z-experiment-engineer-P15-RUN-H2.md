HARNESS: claude-code
MODEL: Sonnet 5.5, effort low (work order)

STATUS: COMPLETE
OWNER: experiment-engineer
WORK ORDER: P15-RUN-H2 step 2, run p15-hadoop-100k-2 (the -1 attempt FAILED earlier, see the two P15-RUN-H reports)
FILES CREATED: experiments/p15-hadoop-100k-2/raw/ (189 files: runner/ (attempt, manifest, pipeline, result json), s3-curated/ (counters, receipts, manifests, driver result, publication index and seal; the .gz data parts were not downloaded), emr-logs/ (step and container logs), cluster-summary.json, steps.json)
FILES MODIFIED: none; REL status empty after the run
COMMANDS RUN: PATH=<t2 phase-12-tools>:$PATH bash scripts/run-experiment.sh --course --execute (REL, gate docs/agent-runs/phase-14/human-gate.md); aws s3 sync and aws emr describe-cluster, list-steps (read-only); aws emr list-clusters --active
TEST RESULTS: none
VALIDATION RESULTS:
- run-experiment.sh --execute - PASS, exit 0, status SUCCEEDED; execution scholarchain-course-bounded-pipeline:p15-hadoop-100k-2, version :5; manifest sha256 e97022ce...b6a856b
- Cluster j-0476320106TQFZCU2QHB (emr-7.14.0, 1 primary + 1 core m6g.xlarge on demand): created 09:57:29Z-ish, ended 2026-11-30T09:13:05Z TERMINATED; up 936 s (0.26 h) per timeline; NormalizedInstanceHours 16 (billed rounding)
- Estimated cost: about $0.10 to $0.20 for compute (2 instances x 0.26 h) plus EBS; signed limit 1.05. Exact billing not measured.
- Counters (J01 to J09): works 101,999; mentions 301,597 (authorship rows 301,597); teams 90,105; coauthor pairs 609,304; rejects 30,632 (J01, unsupported record types: 30,631 data, plus 1 missing field); J01 input 132,631; J07 and J08 rejects 0; J09 input and accepted 1,404,602, rejects 0, field drops 0.
- Output prefix: s3://scholarchain-course-762197749394-us-east-2-curated/pipeline-work/p15-hadoop-100k-2/hadoop/ ; J09 at .../hadoop/j09/ (manifest sha256 045f7e97a7e5e12c70ce0819890ea73c0ad692cba8583d8bbe0035be700cd8b5)
- Readback SHAs: publication index be4509d2d10a97aa4e15b9e5e20850dd3ad4a4339b4fe01fa6dc31e483259446; input inventory 56e3168e841f6155d30beb4f1a80711b17aa6a0059b40d4eae744238e6742e59; _PUBLICATION_SUCCESS sha256 ba24d73ab263f1f60e5ae40fc8f06ad34fd366c0727ca3eac7b9ddd2d0758d24; pipeline receipt sha256 2ed1474f0d0b7c8e3d7e80173f1ff4d58728efe20c778e08ca40cd8124d172e6; source sha256 5696daa8...e1b34b
- Active EMR clusters after the run: none (list-clusters --active returned []).
ASSUMPTIONS: raw evidence kept in t1 experiments/p15-hadoop-100k-2/raw because nothing may be written inside REL; the runner's own files in REL scripts/target remain untouched (copied, not moved).
RISKS: Large gz data parts stay in S3 only. The run produced no scale events (fixed 1+1 cluster). The failed p15-hadoop-100k-1 attempt directory stays in REL scripts/target. Cost is an estimate from the timeline, not billing data. Uncommitted: the new raw files and reports.
MANUAL ACTION REQUIRED: human gate evidence for Phase 14; the Spark stage uses the output prefix and publication index SHA above.
BLOCKED-ON OWNER: none
BLOCKED-ON EVIDENCE: none
NEXT GATE: Phase 14 gate evidence; Spark stage
