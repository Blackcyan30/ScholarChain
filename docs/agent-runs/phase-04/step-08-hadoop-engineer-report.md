HARNESS: claude-code
MODEL: sonnet (claude-sonnet-5-5), standard tier

STATUS: COMPLETE
OWNER: hadoop-engineer
WORK ORDER: P04-T6, J07 PublicationTeamJob and J08 CoauthorPairExpansionJob (STATUS.md Track 1).
FILES CREATED:
- modules/hadoop/src/main/scala/scholarchain/hadoop/team/TeamBuilder.scala
- modules/hadoop/src/main/scala/scholarchain/hadoop/team/PublicationTeamJob.scala
- modules/hadoop/src/main/scala/scholarchain/hadoop/team/CoauthorPairExpansionJob.scala
- modules/hadoop/src/main/scala/scholarchain/hadoop/common/JobArgs.scala
- tests/module-unit/hadoop/TeamJobsSuite.scala
FILES MODIFIED:
- modules/hadoop/src/main/scala/scholarchain/hadoop/common/JobCounter.scala (6 job counters, team size histogram group)
- modules/hadoop/JOBS.md (provisional key section, J07, J08 contracts)
COMMANDS RUN: source toolchain/env.sh && sbt fmt; sbt check
TEST RESULTS:
- sbt check - pass (hadoop 55 tests, TeamJobsSuite 9 of 9; core 626, others green)
VALIDATION RESULTS:
- Job graph: J01 works/ -> J07 (mapper, hash partitioner, reducer by workId) -> teams/ -> J08 (map-only).
- Sample (25 records): J07 24 in, 24 accepted, 59 authorship, 15 teams, 9 works without authors. J08 15 teams in, 107 pairs, 0 oversize, 0 rejects. Largest team 8, largest expansion 28 pairs.
- Hand-checked fixture (threshold 5): 8 works, 7 teams, 16 pairs (0,1,3,10 for 1,2,3,5 authors; repeated author collapsed to 1 pair; ORCID pair 1), 1 oversize team (6 authors, 15 pairs skipped), 1 collapsed author.
- Reject tests: J07 4 in, 1 accepted, 3 rejected (1 duplicate, 1 malformed, 1 schema); J08 4 in, 3 rejected.
- Determinism: equal logical output for J07 reducers 1 vs 2, same run IDs.
ASSUMPTIONS:
- Provisional key: ORCID, else DBLP person key, else mention anchor, all core StableIds; confidence 1.0, 1.0, 0.0.
- Oversize policy: threshold default 500, not expanded, team routed to oversize-teams/.
- Pair author positions travel in provenance as "<position>:<mentionId>" (core pair has no position field).
RISKS:
- Core gap: CoauthorPairCandidate lacks an author position field; optional ask for domain-engineer.
- Without ORCID every mention is its own provisional researcher, so J08 pairs need the phase 5/6 re-key (documented in JOBS.md).
- Not run on a cluster; large oversize teams cost only output volume.
- MODULE.md note: new packages scholarchain.hadoop.team, J07, J08, JobArgs, new counters.
MANUAL ACTION REQUIRED: none
BLOCKED-ON OWNER: none
BLOCKED-ON EVIDENCE: none
NEXT GATE: code-reviewer after group 4B.
