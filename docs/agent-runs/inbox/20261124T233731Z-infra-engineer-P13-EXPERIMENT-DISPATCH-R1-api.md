# Experiment dispatch R1 API amendment

This revises the approval and result sections of the original API companion.
The stage manifest's fields, the wrapper flags, and the fixed baseline limits are
unchanged.

Commit the exact approved descriptor on main at
`docs/agent-runs/phase-15/approved/<runId>.json` after the executable release commit.
The descriptor's `commit` field identifies that earlier release.
Use an exact copy as the local input to the clean release checkout.
The run does not require the descriptor to contain its own Git commit SHA.

The execution wrapper resolves local main once, confirms the clean release is in
its ancestry, and compares the local file bytes against the committed Git blob.
It reads the experiment manifest SHA-256 and independent pipeline gate from that
same immutable commit.
The delegated pipeline repeats its approval checks against the same immutable commit.

The preflight checks that input and release artifact verification occur before EMR
creation in the exact numeric workflow definition.
After successful cluster creation, every reachable terminal passes through one of
the two signed EMR termination tasks.
An unconfirmed creation or termination remains visible to the ordinary bounded
pipeline and window evidence.
The workflow must also complete stage work and its publication checks before success.

The attempt and final result record `approvalGitCommit`, `attemptStartedAt` and
`attemptEndedAt`.
A valid downstream receipt contributes actual Cloud `startedAt` and `endedAt`, or
null when the relevant time is unavailable.
`EXISTING_EXECUTION` means the approved identity was already running or terminal.
`RECONCILE_REQUIRED` covers ambiguous submission, resume, an incomplete visibility
or polling result, and terminal success outside a provably fresh observation.
Only a freshly verified success returns zero.
Neither existing nor ambiguous outcomes permit a second launch from that evidence
directory.
