# Track 1 joint Phase 4 and 5 gate

1. Ratify the supported Phase 4 bounded local scope through `ec75da8`, with P04-B11
   parked and EMR validation pending.
2. Decide whether to authorize one additional P05-B7 repair after the five-repair cap.
   Phase 5 remains REQUEST_CHANGES and the candidate changes remain uncommitted.
3. Decide whether to complete the 11 paper supplement labels before submission.

## Human commands after Phase 4 approval

Run from a clean `main` worktree. Verify the branch and clean status before merging.
The fast-forward is pinned to the approved code revision.

```bash
cd /Users/talha/dev/ScholarChain
git branch --show-current
git status --short
git merge --ff-only ec75da809aca1ca9a7a0a25f95e7273feab0d9d6
```

Record the scoped decision and commit in the human gate. The final tag belongs to
the completed submission.
See the [deadline plan][deadline], [Git][git] and [submission logistics][submit].

## Next work already authorized under C18

Phase 6 starts immediately while this gate is pending.
The first goal is a real Spark export fixture and a Track 2 consumer compatibility proof
for P08-B9. See [Phase 6][phase6], [Track 2 gate][track2] and [C18][decisions].

## Evidence and limits

- Phase 4 APPROVE for bounded local scope. The reviewed run executed 15 real MapReduce
  stages across four datasets, produced 747 J09 rows with 107 pairs and one J01 reject,
  and reused all stages across locales. J09 contained zero entity decisions. ORCID
  normalization evidence is recorded separately. [Phase 4 report][phase4].
- Phase 5 REQUEST_CHANGES. All six evidence checks passed for supported scope, including
  the 200 human labels. The open explicit-file incompatibility is outside that approved
  Phase 4 revision. [Phase 5 report](phase-report-codex.md) and
  [joint review](review-joint-codex-report.md).
  The [Phase 5 evidence addendum][evaluation-addendum] updates the earlier file state.
  The [measured evaluation][evaluation] is staged as auditable evidence.
  Entity candidate Scala and tests remain uncommitted and unaccepted.
  This packet supersedes the [earlier joint packet][prior-packet].
- No AWS call or cloud cost occurred in this run. EMR and live model validation need
  later AWS approval and runtime evidence. The submission deadline is Wednesday,
  November 25, 2026 at 23:00 CST. [Submission logistics][submit].

[phase4]: ../phase-04/phase-report-codex.md
[deadline]: ../phase-04/run-log-codex-restart.md#deadline-plan
[git]: ../../spec/assignment.md#git-logistics
[submit]: ../../spec/assignment.md#submission-logistics
[phase6]: ../../spec/assignment.md
[track2]: ../phase-08/gate-packet.md
[decisions]: ../human-decisions-2026-11-23.md
[evaluation-addendum]: phase-report-codex-evidence-addendum.md
[evaluation]: ../../../modules/entity-resolution/evaluation/p05-b5-reviewed-evaluation.md
[prior-packet]: gate-packet-codex.md
