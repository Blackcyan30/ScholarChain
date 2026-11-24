# Phase 11 offline checkpoint after the November 24 decision

Phase 11a through 11c have committed local proofs.
Part 11d is parked, so the full phase has no independent approval or human acceptance.
Offline Phase 12 and 13 work continues in Codex on `track-1`.
No AWS calls or spending were made for this checkpoint.
The November 24 decision parks the $0.01 saved plan and the $6 Hadoop-only proposal.
[Latest human decision][decision], [earlier Phase 11 report][earlier],
[superseded proposal][plan].

## Committed local proofs

1. **Packaged service and evidence.** Service-engineer wired the query, graph, worker
   and evidence roles from production configuration at
   `51d287c63a9a6bc947410ff10c9f6341fb77bd28`.
   The loopback stand-ins exercised the packaged entry points and evidence retrieval.
   [Packaged runtime][runtime].
   RAG verified the graph snapshot against the indexed run manifest at
   `20f032a70f424fc449c066befd4d71ad0e58de7e`.
   Service now binds the evidence to that snapshot at
   `0a3e81a25acb7bbe8563cbaeadb5f4267ce762ac`.
   The rebuilt JAR rejected a foreign snapshot even with the correct publication digest.
   It returned and retrieved `evidence:062a161a574f8576fedd8979974e6129`.
   JAR SHA-256 `6bca8e37373387a61d415943c7df15945dd21018ff76653199fd5fc9f3017cea`.
   The tighter smoke verifies ordered Neptune errors, request timing and clock bounds.
   [Snapshot proof][snapshot], [service proof][service], [service rerun][service-r2],
   [packaged smoke output][output].
2. **Neptune source boundary.** Storage-engineer sealed the verified set in a dedicated
   prefix at `238d55fc14f5143317cbb12b2164637c55c1f22f`.
   The local regression reproduced an extra CSV reaching Neptune and then proved
   refusal before submission.
   [Initial red and green tests][storage], [submission retry proof][storage-r1].
3. **Hadoop to Spark.** Infra-engineer corrected the enriched launcher to target EMR
   Spark 8.2.0 at `7a92c173d72aff7535e875d20dbfd94674cf8e9c`.
   The actual packaged local replay verified 24 works, 107 coauthor edges, 59 metric
   rows, four graph CSVs and 42 load manifests.
   It refused a changed Hadoop part.
   [Enriched launcher][spark-r1], [packaged replay][spark-r3].

The orchestrator's queued repository check finished at 17:05:42 CST on November 24.
It recorded 1,471 passes, three ignored, zero failures and zero errors.
[Recorded command output][output].

## P11-B3 park record

The manual cleanup draft remains in the worktree and is disabled pending approval.
The author reported 34 local tests, including archive protections and the checked
delete list and inventories.
The independent R2 reviewer stopped before obtaining a verdict after a read-only Git
diff was interpreted as a cleanup invocation.
The reviewer returned this denial verbatim, with display line breaks.

> Command blocked by PreToolUse hook: Blocked by guard-dangerous hook: running
> scripts/cleanup.sh (human only). Agents never run this. If it is really needed, a
> human runs it manually; the approved paths are in docs/agents.md section 6..

No cleanup invocation or bypass followed.
Infra-engineer owns the draft and the human owns the authorized review path and gate.
The draft must receive independent re-review through that path before the phase can
receive approval.
[Earlier safety finding][earlier], [34-test author report excerpt][output],
[Phase 11 gate criteria][spec].

## Clean release checkpoint

The human-created release checkout was clean and detached at
`4dd7b997eaea48562c3204bf4a68a668e36763b1`.
That revision packaged successfully and its loopback smoke returned
`evidence:02c50faf82d4d9a4d3c77d4827546324`.
The local archive verified with manifest SHA-256
`681787f633eb5b296a02ddcc918c5857fabc445f0c55cf00fe118f067d25a314`.
Its recorded outcome applies to the packaged smoke.
The first combined clean check failed before Scala when the absent `target/` directory
caused 45 operations-test errors.
The clean check repair has its own review and rerun.
[Package, smoke, archive and clean check repair evidence][output].

The original local logs are optional reproduction material.
In `~/dev/ScholarChain-t1/target/`, the files are
`p11-p12-provenance-metrics-final-check.txt`, `release-4dd7b99-package.txt`
and `release-4dd7b99-smoke.txt`.
The original archive is under `~/dev/ScholarChain-release/scripts/target/evidence/`.
Open the directory for the full revision above, then `offline-package-smoke/`.

Managed EMR, S3 and Neptune loading, deployed API smoke and live CloudWatch delivery
still need separate approval and evidence.
The offline Phase 12 and 13 review and release rehearsal proceed independently.

[decision]: ../../../STATUS.md#latest-c14-decisions-november-24
[earlier]: phase-report.md
[plan]: aws-hadoop-plan.md
[runtime]: ../inbox/20261124T215807Z-service-engineer-P11-RUNTIME-R2.md
[snapshot]: ../inbox/20261124T224935Z-rag-engineer-P11-RUNTIME-SNAPSHOT-PROOF.md
[service]: ../inbox/20261124T230109Z-service-engineer-P11-RUNTIME-PROVENANCE-METRICS.md
[service-r2]:
 ../inbox/20261124T230516Z-service-engineer-P11-RUNTIME-PROVENANCE-METRICS-addendum.md
[storage]: ../inbox/20261124T212349Z-storage-engineer-P11-STORAGE.md
[storage-r1]: ../inbox/20261124T213702Z-storage-engineer-P11-STORAGE-R1.md
[spark-r1]: ../inbox/20261124T214242Z-infra-engineer-P11-ENRICHED-LAUNCH.md
[spark-r3]: ../inbox/20261124T221621Z-infra-engineer-P11-ENRICHED-LAUNCH-R3.md
[output]: output-p11-c14-offline.txt
[spec]: ../../spec/assignment.md#phase-11-adversarial-testing-and-full-repository-review
