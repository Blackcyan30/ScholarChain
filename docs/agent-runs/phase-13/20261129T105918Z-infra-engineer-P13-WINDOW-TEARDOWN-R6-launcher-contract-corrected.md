HARNESS: claude-code
MODEL: sonnet (claude-sonnet-5-5), per the work order

# P13-WINDOW-TEARDOWN R6 - loader launcher contract (corrected)

This replaces the R6 launcher contract `20261129T093220Z-infra-engineer-P13-WINDOW-TEARDOWN-R6-launcher-contract.md`,
which stays untouched.
The only change is step 6: the clause "Never start an attempt after the launch deadline" is
deleted (review R2).
`launch_by` blocks only EMR cluster starts, not ECS RunTask, and the bounded watch already
limits re-runs, so a pending attempt after the cutoff must still be re-run.
The launcher is not built yet.
The watcher reads this contract in `verify_loader` (`scripts/lib/window_teardown.py`).
The evidence path is the signed `--loader-evidence` file, for example `loader.json`.
Siblings beside it: `loader.intent.json`, `loader.attempt-1.json`, `loader.attempt-2.json`
and so on, and `loader.sealed.json`.

## One intent per window, numbered attempts

A re-run with the same signed inputs does not submit a second load.
`NeptuneLoadCommand` calls `SparkNeptuneLoad.advance`, which submits in `Mode.NEW`.
An existing submission returns `AlreadySubmitted`, and the load ID is read back from the
durable ledger.
So every attempt of one window reports the same load ID.

## Launcher order (every attempt N, N = 1, 2, ...)

1. Create `loader.intent.json` exclusively (`O_EXCL`).
   It holds the signed window keys and a timestamp.
   It is created once per window: on attempt 2 and later it already exists, and that is
   fine.
   Any other failure to create it: stop, never call RunTask.
2. Create `loader.attempt-N.json` exclusively, with N one above the highest existing
   number (the numbers run one to n with no gap).
   It holds the signed window keys, `attempt` N and a timestamp.
   If it cannot be created, stop, never call RunTask.
3. Check that `loader.sealed.json` does not exist.
   If it exists, stop: the watcher has already proven that nothing launched.
4. Call ECS RunTask for the pinned task definition and cluster.
5. Wait for the task to stop, then rewrite the receipt (below) at `loader.json`, atomically
   (write a temp file, then rename).
   The receipt always holds every attempt so far, in order, never only the last.
6. Re-run (back to step 1) only when the attempt's outcome is `pending`.
   Never start an attempt while the previous attempt's receipt entry is unwritten.
   The seal only stops attempts while no receipt exists.
7. A definitive RunTask refusal (no task, failures listed) is an attempt entry with
   `launch`, `task` and `loader` all null.
   An indeterminate RunTask error writes no entry; the attempt record then has no receipt
   entry, and the watcher retries until its window ends, then holds.

Timestamps in every launcher file are UTC whole seconds, `YYYY-MM-DDTHH:MM:SSZ`.
The watcher's `_STAMP` pattern rejects fractional seconds in the receipt's `startedAt`
and `stoppedAt`, so the launcher must copy ECS times with the fraction cut off.

The launcher must write its first intent and attempt record before the capture end.
The watcher's launch deadline is the signed launch cutoff, which is no later than the
capture end; after it the watcher may seal and prove that nothing launched, and a launcher
that arrives later is refused by design.

## Receipt shape (JSON, schemaVersion 1, exact keys)

- `account`, `commit`, `environment`, `region`: the signed target.
- `runId`, `sample`, `taskDefinitionArn`, `clusterArn`, `neptuneClusterResourceId`:
  the signed pins; each must equal the human gate.
- `attempts`: a list, one entry per attempt in order, each with exactly these keys.
  The watcher writes an empty list when it proves that nothing launched.
  - `launch`: `{"taskArn": ...}` or null.
  - `task`: the ECS DescribeTasks facts `lastStatus`, `stopCode`, `stoppedReason`,
    `startedAt`, `stoppedAt` (UTC whole seconds `...Z`) and `exitCode`, or null.
    `exitCode` and `startedAt` are null when the container never ran.
  - `loader`: the container's stdout document, copied verbatim, or null.
- Each attempt names a different task ARN.

## How the watcher reads the sequence

Per attempt (as before):

| Attempt | Verdict |
|---|---|
| `verified`, exit 0, `LOAD_COMPLETED` | succeeded |
| `pending`, exit 3 | pending, with a load ID |
| `rejected`, exit 4, terminal failure status, or `LOAD_COMPLETED` with counters | failed |
| `invalid-config`, exit 1 | failed, load absent |
| task never ran: no `startedAt`, no exit code, start failure | failed, load absent |
| `held-*`, `failed`, `timed-out`, `interrupted`, an unknown shape | held |
| all three fields null | refused |

Across all attempts:

- One load ID at most; two different IDs hold.
- Once any attempt recorded a load ID, absence is never concluded.
  A later attempt that never ran, or was `invalid-config`, does not clear the load.
- That load must be terminal in some attempt: success, or a failure recorded as failed.
  The verdict is the terminal attempt's.
- A pending last attempt is retried until the watch ends, then held.
  A pending load that no later attempt settles is held.
- A terminal outcome that later changes, or returns to pending, holds.
- Every stopped loader task that ECS lists must be one of the receipt's task ARNs,
  otherwise deletion is held.
  A running loader task is retried.
- Numbered attempt records versus receipt entries: more records than entries means the
  receipt is behind (retry); more entries than records, a gap in the numbers or a
  malformed name holds.
- An empty `attempts` list is valid only when no attempt record exists, or when the seal
  exists (the launcher created a record, saw the seal and stopped); ECS must list no
  loader task.
  Only refused attempts give `not-launched` as well, also with no loader task in ECS.

## Watcher proof of "never launched"

When `loader.json` does not exist the watcher acts only after the signed launch deadline.
If `loader.intent.json` exists it keeps retrying; it never proves absence.
Otherwise it creates `loader.sealed.json`, looks for the intent again, checks that ECS
has no running or stopped loader task, and then writes the receipt with an empty
`attempts` list itself.
The seal comes before the second look, so either the launcher sees the seal (and stops)
or the watcher sees the intent (and waits).
Start the launcher before the watcher in the normal flow.
