# J01 and J04 contract and local evidence

## J01 extraction

`dblp-extract-v2` uses the same XML mapper and reducer contracts.
The initial split scan checks each selected file for the gzip header before scanning
its XML record boundaries.
Codec-suffix checks and the header check refuse compressed input at job submission.
The policy version gives the corrected input guard a new run identity.

J01 maps byte offset and raw XML bytes to tagged work and reject keys with JSON text.
The hash reducer emits gzip parts under `works/`, `mentions/`, `details/` and
`rejects/`.
The sample fixture compared logical output at one, two and three reducers with
different split sizes.
The two-reducer run had 25 inputs, 24 accepted works, 59 mentions, 24 details and
one versioned reject.
Its path ended with
`snapshot=dblp.2026-11-01/run_id=a6e4d95ee104d189cb8dfe85b52c1312/J01-dblp-extract/`.

## J04 selected author works

Call `ExactIdentifierJoinJob.run(spec, conf, Some(selection))`, with
`selection = ExactIdentifierJoinJob.AuthorWorks(paths, fingerprint, sourceRuns)`.
`paths` contains nonempty, distinct Hadoop paths to normalized `WorkRecord` JSON
lines in plain text or Hadoop-readable gzip parts.
`fingerprint` is the caller's SHA-256 for that selected immutable inventory.
`sourceRuns` contains `(runId, snapshotId)` pairs from the selected work producers,
such as J01 and J02.
J03's index remains `spec.input`, with its own selection fingerprint and input runs.
Omit `selection` to run work linking with all legacy author assertions deferred.

The driver CLI takes these four arguments together alongside the existing J04 flags.

```text
--author-work-input <path[,path...]>
--author-work-fingerprint sha256:<64 lowercase hex digits>
--author-work-run-ids <runId[,runId...]>
--author-work-snapshot-ids <snapshotId[,snapshotId...]>
```

The run and snapshot lists pair by position.
Give multiple inputs as separate paths in the Scala vector or a comma-separated CLI
value.
In this mode commas and semicolons are reserved in individual Hadoop paths.
Both J04 manifests include the source runs, snapshot IDs, `authorWorkFingerprint`
and `authorWorkSources`.
Their run identities include those fields.
Use producer manifests and the file-inventory fingerprint when wiring P04-T10.

Hadoop MultipleInputs dispatches the J03 assertions and normalized works to their own
line mappers.
The work mapper validates native work identity, declared lineage, author provenance
and the mention ID at the author's original position.
The subject reducer groups both inputs by subject ID and only promotes a mention key
with the same subject, identifier and provenance in the authoritative work.
Unverified mention keys go to `deferred/`; invalid work rows go to `rejects/`.
Oversized groups stream original assertions to `conflicts/` under the subject cap.
The first stage writes `SubjectIndexEntry` v2 with the verified author position when
present.
The second stage keys by identifier type and normalized value, retains conflict
evidence and emits `MatchCandidate` rows with work or researcher kind.
Each stage defaults to two hash reducers and uses gzip shuffle and output.
Both use policy `exact-join-v4`.

The J03 to J04 regression consumed five index keys and three normalized works.
The subject stage accepted seven rows, rejected one work, verified two author keys
and deferred the poisoned key with its original provenance.
The second stage accepted four clean entries and wrote two matches.
The researcher match used `journals/x/3` and `journals/x/4`.
The subject and identifier stage paths ended in these respective suffixes.

```text
snapshot=dblp.sample/run_id=e95d8e412b390cb45d12462a25ed8579/J04-subject-conflicts/
snapshot=dblp.sample/run_id=a14432efab951fd220a0ccd6d07c927e/J04-exact-identifier-join/
```

The same selection replay skipped the completed stages.
A one-work selection produced a distinct run, two deferrals and only a work match,
even with the omitted works supplied through inherited Hadoop input configuration.

## Bounded fixture scale

Local sample suite chains ran J01 to J03, J01 to J05 to J06, and J01 to J07 to J08.
The sample produced 15 teams and 107 pairs.
The largest sample team had eight authors and emitted 28 pairs.
The separate stress fixture emitted 125,250 pairs from 501 authors.
The synthetic blocking fixture's three largest blocks had 101 entries each.
J06 sent all three oversized blocks to review.
