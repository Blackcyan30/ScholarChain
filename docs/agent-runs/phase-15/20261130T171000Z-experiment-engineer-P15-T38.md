HARNESS: claude-code
MODEL: claude-haiku-5-5 (mechanical task, standard tier)

STATUS: COMPLETE
OWNER: experiment-engineer
WORK ORDER: P15-T38 (finalize p15-spark-100k-2.json per gate-c3 section 3)

FILES CREATED: experiments/phase15-course/approved-draft/p15-spark-100k-2.json
FILES MODIFIED: none (nothing written on main)

COMMANDS RUN:
- shasum -a 256 target/deploy-engineer/p14/hadoop-76b58b1-c3.json
- shasum -a 256 target/infra-engineer/p14/course-p15-76b58b1-c3.tfplan
- diff main p15-spark-100k-1.json vs t1 p15-spark-100k-1.final.json
- python3 -B generation from main p15-spark-100k-1.json (round trip checked)
- diff main p15-spark-100k-1.json vs p15-spark-100k-2.json
- shasum -a 256 experiments/phase15-course/approved-draft/p15-spark-100k-2.json
- python3 -B -c course_experiment.validate on the final file

TEST RESULTS: none (no sbt).

VALIDATION RESULTS:
- Receipt shasum - fd6e625aee1cc9f6d04f6d1769ab85007845370f2ef95e96a168552d9cc084a2,
  matches the given value.
- Plan shasum - 4e9c92ad690fa4bf49513e12a01dfa11267076d792686a10f472758b3ff91f60,
  matches the given value.
- Main p15-spark-100k-1.json and the t1 final file - identical bytes.
- Round trip of main through json.dumps(indent=2) plus newline - identical.
- course_experiment.validate, p15-spark-100k-2.json - PASS.
- Placeholder grep (COMMIT_X_PENDING or "<") - 0 matches.
- Manifest SHA-256 - 3be1e4f0eee1de485af5dad545e3433cb998a94b286ed6aa98b49fd24f0c8ca4

DIFF against main p15-spark-100k-1.json (every differing field):
- commit: 6cc9fcf... to 76b58b1b28c023c5977c839fc46875507b5d1e41
- runId: p15-spark-100k-1 to p15-spark-100k-2
- limits.workflowSeconds: 7200 to 9600
- limits.pollSeconds: 7680 to 10080
- limits.maxCostUsd: "1.05" to "1.40"
- planSha256: 332b82... to 4e9c92ad690fa4bf49513e12a01dfa11267076d792686a10f472758b3ff91f60
- deploymentReceiptSha256: 1e3a69... to fd6e625aee1cc9f6d04f6d1769ab85007845370f2ef95e96a168552d9cc084a2
- Unchanged: state APPROVED, dataset, region, account, profile, ARN, mode, instanceType.

ASSUMPTIONS:
- state APPROVED is kept as on main, per the coordinator's instruction. It is the
  human's gate sign-off; the earlier DRAFT in the t1 copy is replaced.
- pollSeconds 10080 is workflowSeconds plus 480, as the gate states.
- The executor shape (4 x 1 x 2304m, client, driver 3g, AM 512m) is not a manifest field.
  It is bound by the plan SHA.

RISKS:
- The untracked t1 file is not yet committed; the commit is for the track orchestrator.
- The ingest draft (p15-ingest-100k-1.json) remains DRAFT with placeholders, unchanged here.
- Launcher, run and cost are not started; no AWS calls were made.

MANUAL ACTION REQUIRED: none beyond the C gate already in the packet.

BLOCKED-ON OWNER: none
BLOCKED-ON EVIDENCE: none
NEXT GATE: C apply, then the run p15-spark-100k-2 with the launcher and this manifest.
