HARNESS: claude-code
MODEL: sonnet (claude-sonnet-5-5), per the work order

# P13-WINDOW-TEARDOWN R5 - loader launcher contract

The launcher is not built yet.
The watcher reads this contract in `verify_loader` (`scripts/lib/window_teardown.py`).
The evidence path is the signed `--loader-evidence` file, for example `loader.json`.
Two siblings sit beside it: `loader.intent.json` and `loader.sealed.json`.

## Launcher order (every RunTask)

1. Create `loader.intent.json` exclusively (`O_EXCL`), once per window.
   It holds the signed window keys and a timestamp.
   If the file cannot be created, stop; never call RunTask.
2. Check that `loader.sealed.json` does not exist.
   If it exists, stop: the watcher has already proven that nothing launched.
3. Call ECS RunTask for the pinned task definition and cluster.
4. Wait for the task to stop, then write the receipt (below) to `loader.json`.
   Replace it atomically (write a temp file, then rename).
   A pending load is re-run by the launcher, which replaces the receipt each time.
5. If RunTask itself returns a definitive refusal (no task, failures listed),
   write a receipt with `launch`, `task` and `loader` all null.
   An indeterminate RunTask error writes nothing; the watcher then holds.

## Receipt shape (JSON, schemaVersion 1, exact keys)

- `account`, `commit`, `environment`, `region`: the signed target.
- `runId`, `sample`, `taskDefinitionArn`, `clusterArn`, `neptuneClusterResourceId`:
  the signed pins; each must equal the human gate.
- `launch`: `{"taskArn": ...}` or null.
- `task`: the ECS DescribeTasks facts `lastStatus`, `stopCode`, `stoppedReason`,
  `startedAt`, `stoppedAt` (UTC `...Z`) and `exitCode`, or null.
  `exitCode` and `startedAt` are null when the container never ran.
- `loader`: the container's stdout document, copied verbatim, or null.
  This is the NeptuneLoadCommand outcome document, so no hand-written shape exists.

## How the watcher maps it

| Receipt | Result |
|---|---|
| `verified`, exit 0, `LOAD_COMPLETED` | succeeded |
| `pending`, exit 3 | retried until the bounded watch ends, then held |
| `rejected`, exit 4, a terminal failure status | failed, retirement allowed |
| `rejected`, exit 4, `LOAD_COMPLETED` with counters | failed, retirement allowed |
| `invalid-config`, exit 1 | failed, load absent (rejected before any load) |
| task never ran: no `startedAt`, no exit code, start failure | failed, load absent |
| `held-*`, `failed`, `timed-out`, `interrupted` | held |
| all three fields null, no loader task in ECS | not launched |

## Watcher proof of "never launched"

When `loader.json` does not exist the watcher acts only after the signed launch deadline.
If `loader.intent.json` exists it keeps retrying; it never proves absence.
Otherwise it creates `loader.sealed.json`, looks for the intent again, checks that ECS
has no running or stopped loader task, and then writes the all-null receipt itself.
The seal comes before the second look, so either the launcher sees the seal (and stops)
or the watcher sees the intent (and waits).
Start the launcher before the watcher in the normal flow.
