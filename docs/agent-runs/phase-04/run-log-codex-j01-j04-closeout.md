# Track 1 run log continuation, J01 and J04 closeout

## P04-B12 and P04-B8 approved

One Hadoop work order closed both repairs at `0fd2128`.
J01 checks the gzip signature before scanning XML boundaries, including for .xml aliases.
J04 can verify author slots and source-native publication identity against explicitly
supplied normalized WorkRecord files from committed producer runs.
A bounded subject reducer verifies author assertions before the identifier reducer runs.
Legacy author keys without a verified binding remain deferred.
Hadoop freezes the concrete file list separately for each role before cache lookup and
uses those files for splits at submission.
See the [owner contract][contract], [inventory addendum][overlap],
[final owner report][final] and [independent review][review].

The latest locked aggregate check passed 1,135 tests with 4 ignored and zero failures.
The independent review confirmed all 12 LinkJobsSuite tests and replay equivalence.
The [final owner report][final] cites the saved aggregate log at
`/tmp/scholarchain-p04-b8-inventory-check-20261123T151412Z.log`.
Its bounded local fixture emitted 107 pairs and 264 exports per run.

## P04-B11 parked at the diagnosis cap

The [original checkpoint][restart] records the missing underlying exception for
`run:e93bc4a2da345836a64b1dbac0c2f063`.
A later locked aggregate reproduced the J01 split-comments and oversize-closing-tag
failure in DblpExtractJobSuite.
The [owner report][recurrence] records the same outer exception:

```text
J01-dblp-extract failed for run run:5b0185f0a6555ba69c78f3a250db64b9; see the job log
```

The orchestrator checkpoint records that the same test then passed in 3.231 s.
The [diagnosis report][diagnosis] records 62 concurrent passes with one ignored and
one isolated pass with zero ignored.
The corrected instrumented attempts yielded no underlying LocalJobRunner exception.
Startup and timeout settings stayed unchanged.
On recurrence, preserve the failing JUnit XML and console log and capture the underlying
exception before resuming repair.

## Next group

P04-T8+T9 covers the core ExactLinkRecords draft, and P04-T10 covers the Hadoop bounded
driver draft.
The owners are working in parallel.
Run the locked aggregate after both source sets stabilize.
The [Phase 5 continuation][phase5] records the separate P05-B7 repair cap.

[contract]: ../inbox/20261123T142447Z-hadoop-engineer-P04-B12+B11+B8-contract.md
[overlap]: ../inbox/20261123T143638Z-hadoop-engineer-P04-B12+B11+B8-addendum-contract.md
[final]: ../inbox/20261123T151531Z-hadoop-engineer-P04-B8.md
[review]: review-26-report.md
[restart]: run-log-codex-restart.md#parked
[recurrence]: ../inbox/20261123T144858Z-hadoop-engineer-P04-B12+B11+B8.md
[diagnosis]: ../inbox/20261123T145655Z-hadoop-engineer-P04-B11.md
[phase5]: ../phase-05/run-log-codex-p05-b7.md
