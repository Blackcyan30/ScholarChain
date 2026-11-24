# Deadline plan from the 2026-11-23 checkpoint

Submission closes **Wednesday, November 25, 2026 at 23:00 CST**.
The time ranges are planning estimates in elapsed hours, including focused checks
and review, with work overlapping where dependencies and the shared Mac allow.
The rubric points are category maxima assigned once to the primary evidence phase.
Phases 11 and 14 also support points assigned elsewhere.
Full-check contention, AWS capacity, credentials and review can move these dates.
[Assignment](../../spec/assignment.md#submission-logistics).

| Phase | Estimated hours | Primary rubric evidence and category maxima |
| --- | ---: | --- |
| 4/5 remaining repairs | 4-8 | Dataset 1, Hadoop 2, entity resolution 1.5 |
| 6 Spark and P08-B9 | 6-10 | Spark analytics 3 |
| 9 Graph-RAG | 5-8 | Runtime collaboration analysis 2 |
| 10 REST | 4-6 | Microservices and APIs 1 |
| 11 cross-repo review | 3-5 | Factory/reproducibility 3 (also earlier phases) |
| 12 Terraform | 5-8 | Terraform/cloud security 1.5 |
| 13 operational scripts | 3-5 | Build/deployment automation 0.5 |
| 14 plan/deploy/smoke | 2-4 | Deploy evidence for existing categories |
| 15 bounded runs | 5-8 | Storage 1.5 (starts in 7/8), elasticity 1 |
| 16 evaluation | 3-5 | Evaluation quality 1 |
| 17 submission | 4-6 | Documentation and demonstration 1 |

The table allocates all 20 rubric points once.
Phase 12 local validation precedes the live plan, which still needs approved access.
Phase 15 supplies the live proof for datasets, Hadoop, Spark and storage.
Phase 17 closes the repository, agent evidence, report, video and cleanup deliverables.
[Rubric](../../spec/assignment.md#evaluation-rubric) and
[deliverables](../../spec/assignment.md#required-deliverables).

Track 1 and Track 2 advance in parallel through their C19 assignments.
After both tracks finish, one orchestrator coordinates Phase 11 review, Phase 13
automation and the live plan as their prerequisites become ready.
Prepare experiment manifests, report sections and the demo script offline alongside
implementation, then populate results from archived evidence.
Run the smallest correct bounded cloud path first, from real source data through
the API, then collect the required scaling, retrieval and recovery evidence.
Use the shared Mac check lock and keep bounded corpora in cloud storage.

## Latest safe human targets, all CST

| Target | Human action |
| --- | --- |
| Nov 24, 18:00 | Review outstanding phase gates and merge approved track work. |
| Nov 24, 18:00 | Grant and verify private repo access for instructor and assigned TA. |
| Nov 24, 18:00 | Confirm account/Region and approve reviewed plan SHA and deploy cost. |
| Nov 24, 22:00 | Approve itemized bounded runs after the deploy/smoke gate. |
| Nov 25, 15:00 | Freeze evidence and review release gate or disclose any missing proof. |
| Nov 25, 17:00 | Finish and verify the final report with evidence links. |
| Nov 25, 19:00 | Record/upload narrated demo and test the grader's access. |
| Nov 25, 21:00 | Create final tag/SHA and verify the remote contains that revision. |
| Nov 25, 22:00 | Submit repo, tag/SHA and artifact links; verify receipt before 23:00. |

The plan and run approvals are separate, scoped decisions under C13 and the $25 cap.
A late cloud approval compresses the measurement and report windows.
The human handles final publication of the accepted repository revision and tag.

## Scope decisions

Drop optional OpenSearch, optional GitHub Actions and the optional extensions first.
Use bounded real data from DBLP and at least three linked enrichment datasets.
Keep at least four budget-adjusted query concurrency levels and evidence of both
scale-out and scale-in, with one failure and recovery run.
Preserve the source manifests, synchronized raw data and reproducible scripts.
Run additional repetitions when time and budget permit, and report variability or
limits from the runs actually collected.
A narrower infrastructure subset or substitute needs instructor approval where the
assignment requires it.
[Baseline](../../spec/assignment.md#baseline-submission) and
[optional extensions](../../spec/assignment.md#optional-extensions).

**Human decision at this milestone:** If approved cloud time runs out, should the
team seek an instructor-approved infrastructure subset or submit the verified
bounded work with explicit missing live evidence?
Without an approved deviation, missing live storage, distributed runs or measured
elasticity risks losing points across the corresponding rubric categories and
deductions.
Prioritize a working evidence-backed bounded query, actual datasets, deployment
evidence and the required submission artifacts.
Record any skipped experiment and its effects on the claims.
[Deduction rules](../../spec/assignment.md#evaluation-deductions-and-failure-conditions).
