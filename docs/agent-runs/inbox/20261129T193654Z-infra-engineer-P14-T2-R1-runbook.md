# P14-T2-R1 runbook changes (infra-engineer, 2026-11-29)

Report: `20261129T193654Z-infra-engineer-P14-T2-R1.md`.
This amends `20261129T191050Z-infra-engineer-P14-T2-runbook.md`, which stays untouched.
Only the steps below change; everything else in that runbook holds.

## S7: query smoke, alarms and the archive companions

The query smoke now reads the course alarms, so it takes the target flags:

```sh
bash scripts/smoke-test.sh --query C --human-gate GATE \
  --deployment-receipt OUT/release.json --loader-evidence OUT/loader.json \
  --question "Who has the most distinct coauthors from 1989 to 2026?" \
  --receipt OUT/query-smoke.json
```

- It checks the loader receipt against the signed window pins.
- Those pins are the run, sample, task definition, cluster, Neptune resource and
  publication run, plus a task ARN and load ID in the verified attempt.
- After the evidence checks it lists every `scholarchain-course-` alarm and records each
  name and state in the receipt.
- An alarm whose actions are all scaling policies (the worker wake) is not critical.
- Any other alarm in `ALARM` makes the receipt `FAILED`, and so does a listing with no
  course alarm (plan the release with `enable_course_alarms = true`).
- `CURL_CA_BUNDLE` must be a PEM certificate file of at most 64 KiB with no private key.
  Before apply that is all the check proves; curl then verifies the chain and the host
  name on every request.

To archive the smoke evidence, sign the extra evidence selection in S7.
This file is the input to `--extra-evidence-spec`, and its SHA-256 is
`APPROVED-WINDOW-EXTRA-EVIDENCE-SHA256`:

```json
{"schemaVersion": 1, "artifacts": [
  {"kind": "release-smoke", "path": "grading/release.json",
   "deploymentPlanSha256": "<release plan SHA-256>", "imageDigest": "<imageDigest>"},
  {"kind": "release-smoke", "path": "grading/query-smoke.json",
   "deploymentPlanSha256": "<release plan SHA-256>", "imageDigest": "<imageDigest>"}]}
```

- Before the capture end, deploy-engineer copies `OUT/release.json` and
  `OUT/query-smoke.json` to `scripts/target/staging/<commit>/<run id>/grading/`.
- The watcher archives every companion that verifies: a `VERIFIED` query smoke, or a
  `READY` release deploy.
- A missing or wrong companion no longer holds retirement.
  It is listed with its reason in `grading/companion-status.json` inside the archive, and
  NAT and Neptune still retire.
- Or sign `EXTRA-EVIDENCE-SHA256: none`; the receipts then stay local only.

## Loader launcher exit codes

- 0: verified load; go on to the query smoke.
- 3: still pending at the signed attempt limit or wait; rerun the same command before
  the cutoff to continue.
- 4: held; read the message.
  When it says to rerun (task not readable yet, task listing unavailable, task still
  running), rerun the same command: a recorded task resumes without a second RunTask.
  When it names a terminal or refused attempt, stop; the watcher records it.
- 1: refused before any launch (gate, backend, Terraform output or task definition).
- A transient MISSING or AWS error after RunTask is now waited out inside the bounded wait.

## Cleanup removes the EMR EBS key (human only)

- `plan.sh --cleanup ... --retire-emr-ebs-key` plans deletion of the key (AWS schedules
  it after the 7-day window), its alias, the EMR security configuration and the two role
  policies that grant the key.
- The cleanup allowlist names exactly these, and `cleanup.sh` reads each one back as
  absent (the key as `PendingDeletion`).
- The archive key, the backend and every other KMS change stay refused.
- The workflow names the security configuration by a fixed name, so the plan stays
  delete-only.
- The Spot grant (burst runs only) is not allowlisted; a burst run needs its own reviewed
  removal.
- Price: the key bills $0.033 per day from the Hadoop enable apply until cleanup.
  The 7-day pending window is at most $0.23 more if it is billed.
