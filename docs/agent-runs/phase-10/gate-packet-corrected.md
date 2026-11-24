# Combined Phase 9 and 10 human gate - corrected

1. **P09-B2:** Allow one additional scoped planner repair, or keep it parked?
2. **P10-B1:** Does line 1655 include JDK-native framing rejections? Reply yes or no.
3. **P10-B3:** Accept the reviewed local Phase 10 scope with production binding open?
4. **P08-B10:** Confirm the Phase 7/8 human gate and commit records once filed.

## Commands after approval

This command supersedes the merge command in the [original packet](gate-packet.md).
It selects a checkpoint by exact subject and sole parent `36f7372` on the first-parent
history of `track-2`. Zero or multiple matches stop before the merge.
[Review and reproduction](gate-review.md).

```sh
(
  set -o pipefail
  cd ~/dev/ScholarChain &&
  parent=$(git rev-parse --verify '36f7372^{commit}') &&
  subject='docs(services): record the phase 9 and 10 gate' &&
  gate_sha=$(
    git log --first-parent --format='%H%x09%P%x09%s' refs/heads/track-2 -- |
      awk -F '\t' -v subject="$subject" -v parent="$parent" '
        NF == 3 && $2 == parent && $3 == subject { match_sha = $1; count++ }
        END { if (count != 1) exit 1; print match_sha }
      '
  ) &&
  test "$(git branch --show-current)" = main &&
  worktree_status=$(git status --porcelain) &&
  test -z "$worktree_status" &&
  git merge --no-ff "$gate_sha"
)
```

The human records each decision and any accepted SHA following the
[evidence format](../README.md#human-gatemd).
P08-B10 covers `human-gate.md` and `commit.txt` in each of `phase-07` and `phase-08`.
Create the final tag only at submission. [Deadline plan](../phase-08/deadline-plan.md).

## Track 2 next

Start Phase 12 local Terraform authoring and validation under C18 and C19.
Use `terraform fmt -check`, `terraform init -backend=false` and `terraform validate`.
The scope authorizes zero AWS spend and excludes live plan and apply.
[November 23 decisions](../human-decisions-2026-11-23.md).

## Evidence and parks

P09-B1 closed after a typed `rag-engineer` rerun.
P09-B2 still holds the planner and dependent Phase 9 commits.
Phase 10 has six locally reviewed source commits and a passing combined check that
included the uncommitted Phase 9 drafts.
P10-B1 and P10-B3 hold native framing scope and production binding, respectively.
P10-B2 retains the temporary cleanup denial and the independent packaging verification.
P08-B9 stays with Track 1.
[Phase 9 report](../phase-09/phase-report.md), [Phase 10 report](phase-report.md),
[full gate evidence](gate-packet.md#evidence-and-parks).
