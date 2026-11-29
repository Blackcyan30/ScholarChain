HARNESS: claude-code
MODEL: opus (claude-opus-5-5), effort high

My verdict is REQUEST CHANGES, because F9 is still open. The repair author ran on sonnet again (F8, which goes to the human).

**Findings**
- **CLOSED:** F1, F2, F4, F5, F6, F7, F10, F11, F12.
- **F3 OPEN** (dataset-engineer). The infra side is done. But `datasets/scripts/fetch-dblp-subset.sh:102,118` still uploads with `s3 cp -` and then `s3 mv`, which leaves no FULL_OBJECT SHA-256, so every larger run still ends in InvalidInput. The new `dblp-subset/*` deny (`data.tf:42`) also blocks that multipart upload and the delete inside `mv`.
- **F9 OPEN, MAJOR** (infra-engineer). The KMS grant and the human Spot-role step were added. But `workflow.tf:230` still claims "EMR creates the Spot task group" with no source anywhere in the repo, and no task group is rendered. Repro: burst Spark renders exactly two On-Demand groups with MaxCore 1 and MaxOnDemand 1. As far as I know, managed scaling only grows instance groups that already exist, so the cluster likely never scales out and B's scale-out and scale-in events can never happen. To close it, either cite the AWS behavior or render a Spot task group and let `course_experiment` accept it.
- **REGRESSION R1, MINOR.** The comment at `emr.tf:209` says the floors come from `accepted_gate`, but `accepted_gate` names only 100,000. The working-tree `b-burst.json` also says `accepted_works_floor` 100000, against the 250,000 used here. Owners: dataset-engineer and experiment-engineer, or the human decides.

**Your assumptions**
- (a) The 250,000 floor matches `bound_margin` (255,000 is 250,000 plus 2%) but not `accepted_gate`. That mismatch is R1.
- (b) Holds: only the burst Spark stage gets Spot, checked in code and tests.
- (c) Holds: B needs spark-j09 and exactly the approved scaling bounds, and tests refuse changes.
- (d) F12 is CLOSED. `data_access.tf:54` is a read grant used only by the legacy route.
- The new KMS grant is not a cleanup regression. With the same tfvars it is a no-op, and the cleanup allowlist never deletes EMR resources.
- The cost table matches STATUS.md: burst $3.747 against $3.34, combined $16.03 against the $20 limit.

**Deferred**
- Any J09 reject row fails the publication closed.
- Operator readback downloads up to 2 GiB to the host, with a 420 s timeout.
- Burst Spark can consume a non-burst Hadoop publication.
- NAT hours in the gap between the two stages are not in the worst case.

STATUS: COMPLETE
OWNER: code-reviewer
WORK ORDER: P15-B1B3-INFRA-R1
FILES CREATED: none
FILES MODIFIED: none
COMMANDS RUN: git diff/status; unittest; terraform init -backend=false, validate, test, fmt -check; python3 base64 cross-check
TEST RESULTS: unittest discover - OK, 402 tests (skipped=3); terraform test - 10 passed, 0 failed
VALIDATION RESULTS: REQUEST_CHANGES (F9, F3, R1); validate - Success; fmt -check - rc 0. Probes that held: 20,000 random digests through the base64 conversion, prefix and traversal keys, `.manifest.json`/`.xml.staging`, bounds plus one, binding key subsets.
ASSUMPTIONS: EMR managed scaling does not create instance groups (not checked offline)
RISKS: I did not review runtime.tf, observability.tf or the Spark replay (3 tests skipped)
MANUAL ACTION REQUIRED: none
BLOCKED-ON OWNER: none
BLOCKED-ON EVIDENCE: none
NEXT GATE: F9 repair, the producer change for F3, then a re-review
