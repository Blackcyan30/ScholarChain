# Track 1 run log continuation, P05-B7 capped

P05-B7, entity-resolution-engineer, reached the five-repair cap.
All entity candidate source and test changes remain uncommitted.
The [owner reports][roots] record mitigations for incomplete job roots,
[renamed archives][rename], [marker-only parents][marker], [partial archived
inputs][archive] and [two-hop directory aliases][alias].
The [reviewed 200-pair gold evaluation][gold] remains the latest accepted evidence.

## Remaining finding

The independent review verified the remaining case by static inspection.
Use one valid regular candidate file called `export/candidates` and one marker called
`export/_SUCCESS` beside it.
Pass that file explicitly to each of `ResolutionBatchMain` and `GoldCandidatesMain`.
Each CLI passes the file to `LocalRecords.readCandidates`.
The filename and parent's marker at `ResolutionBatchMain.scala:119` in the
[module source][source] classify the file as a J06 partition before the directory check.
The J06 reader then rejects the regular file as a missing partition.
An explicit regular candidate file is still a supported input.

Unpark through an authorized repair that preserves the existing archive cases and
checks one explicit-file reproduction for each CLI, followed by fresh review.

[roots]: ../inbox/20261123T133417Z-entity-resolution-engineer-P05-B3+B7+B5.md
[rename]: ../inbox/20261123T134510Z-entity-resolution-engineer-P05-B3+B7+B5.md
[marker]: ../inbox/20261123T135530Z-entity-resolution-engineer-P05-B3+B7+B5.md
[archive]: ../inbox/20261123T140526Z-entity-resolution-engineer-P05-B3+B7+B5.md
[alias]: ../inbox/20261123T141724Z-entity-resolution-engineer-P05-B3+B7+B5.md
[gold]: ../../../modules/entity-resolution/evaluation/p05-b5-reviewed-evaluation.md
[source]:
 ../../../modules/entity-resolution/src/main/scala/scholarchain/entityresolution/
