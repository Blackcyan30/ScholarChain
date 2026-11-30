# Claims index, commit to phase

Part of the [claims index](claims-index.md).
Answers autograder V1 check G03 ("N of 309 commit messages name a phase") with an
index; history is not rewritten.
Phase = the first phase the commit names in its subject, else in its body.
The body line `phase NN, <agent>` is the project convention (AGENTS.md, Commits).
Source column: subject, body or none; none means no phase is named, so none is given.
Generated from `git log` on track-1 at HEAD (309 commits).

| Commit | Date | Phase | Named in | Subject |
| --- | --- | --- | --- | --- |
| 950e631 | 11-30 | 15 | body | fix(infra): drop the deprecated Cloud Map hea... |
| c964343 | 11-30 | 15 | body | fix(ops): wait up to 900 s for the runtime to... |
| 427d7c1 | 11-30 | 15 | body | fix(runtime): read the full 100k spark export... |
| 301ed5d | 11-30 | 15 | body | docs(demo): show the real spark run and its t... |
| ec56547 | 11-30 | 15 | body | feat(storage): embed through Titan in three r... |
| 76b58b1 | 11-30 | 15 | body | perf(spark): write and publish export files c... |
| 60a0984 | 11-30 | 15 | body | perf(infra): run integrated spark on 4 execut... |
| 914e6d2 | 11-30 | 15 | subject | docs(phase-15): keep the failed p15-spark-100... |
| eb2d17c | 11-30 | 15 | subject | docs(phase-15): file the experiment F feasibi... |
| 8352332 | 11-30 | 15 | subject | docs(phase-15): file the final integrated Spa... |
| 6101fe8 | 11-30 | 15 | subject | docs(phase-15): file the C'' apply at 6cc9fcf |
| c493701 | 11-30 | 15 | subject | docs(phase-15): file the C'' plan and Spark r... |
| 7550954 | 11-30 | 15 | subject | docs(phase-15): file the B'' apply, Neptune c... |
| 115924c | 11-30 | 15 | subject | docs(phase-15): file the B'' re-plan at 6cc9fcf |
| 3af08fe | 11-30 | 15 | subject | docs(phase-15): file the image package at 6cc... |
| 6cc9fcf | 11-30 | 15 | body | fix(infra): apply the static Neptune query ti... |
| c398c71 | 11-30 | 15 | subject | docs(phase-15): file the failed B'' apply |
| 82fbbb1 | 11-30 | 15 | subject | docs(phase-15): align the Spark, ingestion an... |
| ea041fb | 11-30 | 15 | subject | docs(phase-15): file the B'' plans and gate s... |
| 947525d | 11-30 | 14 | subject | docs(phase-14): draft the phase report, gate ... |
| 8e3bcbc | 11-30 | 15 | subject | docs(phase-15): file the image package at 67e... |
| 67ea8b9 | 11-30 | 15 | body | feat(infra): cap the worker Titan rate per ta... |
| df85fa5 | 11-30 | 15 | body | fix(services): pace the ingestion worker embe... |
| ff95744 | 11-30 | 15 | body | fix(storage): retry and pace Titan embeddings... |
| 8c51c39 | 11-30 | 16 | subject | feat(experiments): add the phase 16 evaluatio... |
| 0dbfcf0 | 11-30 | 17 | subject | docs(phase-17): file the factory diff for rat... |
| 5c7ee66 | 11-30 | 17 | subject | docs(phase-17): show the real p15-hadoop-100k... |
| 2497404 | 11-30 | 15 | subject | docs(phase-15): file the A'' apply and the p1... |
| 7a2ec26 | 11-30 | 15 | subject | docs(phase-15): file the A'' plan at 33b5690 |
| 854a203 | 11-30 | 15 | body | fix(infra): refuse an integrated vector cap b... |
| d8beac2 | 11-30 | 17 | subject | docs(phase-17): add the reproduction steps, a... |
| 7f148f3 | 11-30 | 15 | body | feat(infra): pass the signed vector document ... |
| 69d6b3c | 11-30 | 15 | subject | docs(phase-15): file the dry checks, gate dra... |
| 33b5690 | 11-30 | 15 | subject | docs(phase-15): commit the integrated Hadoop ... |
| b53887a | 11-30 | 15 | subject | docs(phase-15): file the relaunch manifest st... |
| 9a94d59 | 11-30 | 15 | subject | docs(phase-15): file the Spark and ingestion ... |
| c07b160 | 11-30 | 15 | subject | docs(phase-15): file the integrated Hadoop re... |
| fea007a | 11-30 | 14 | subject | docs(phase-14): record the night decisions in... |
| 36305d8 | 11-30 | 15 | subject | docs(phase-15): file the integrated Hadoop ru... |
| a2339bc | 11-30 | 14 | subject | docs(phase-14): file the C' apply at afba930 |
| 20c4642 | 11-30 | 14 | subject | docs(phase-14): file the C' plan and the inte... |
| 0a9dd63 | 11-30 | 14 | subject | docs(phase-14): file the B' apply and the p14... |
| 1d7d946 | 11-30 | 14 | subject | docs(phase-14): file the B' plan and gate she... |
| c631a0c | 11-30 | 15 | body | feat(spark): cap the exported vector document... |
| afba930 | 11-30 | 14 | body | fix(infra): accept the unverified upstream so... |
| 8cf17a0 | 11-30 | 14 | subject | docs(phase-14): file the A' apply and the p14... |
| 4ef91e3 | 11-30 | 15 | body | feat(infra): pass the loader load bound and k... |
| a75504c | 11-30 | 15 | body | feat(services): let the neptune loader advanc... |
| 9590f49 | 11-30 | 14 | subject | docs(phase-14): file the A' plan and gate she... |
| bd2e574 | 11-30 | 14 | body | fix(infra): refuse a live loader lease outsid... |
| 30365aa | 11-30 | 14 | body | fix(infra): widen the emr service role trust ... |
| 382bde2 | 11-30 | 14 | subject | docs(phase-14): file the failed S3 run and th... |
| badec1d | 11-30 | 14 | subject | docs(phase-14): file the C fetch plan, the C ... |
| f3747ff | 11-30 | 15 | body | fix(storage): size the neptune verifier bound... |
| 48a4eb5 | 11-30 | 14 | body | fix(infra): pin the neptune loader to its own... |
| 849783f | 11-30 | 14 | subject | docs(phase-14): file the gate C sheet with th... |
| f262a11 | 11-30 | 14 | body | test(infra): pin the one-loader-window limit ... |
| 0d811ab | 11-30 | 14 | subject | docs(phase-14): file the S2 step B apply |
| fecef5c | 11-30 | 15 | subject | docs(phase-15): file the integrated run readi... |
| bb7b9b1 | 11-29 | 14 | subject | docs(phase-14): file the phase 14 schedule, m... |
| 8cbd268 | 11-29 | 14 | subject | docs(phase-14): file the S2 step B plan and g... |
| bcafbc8 | 11-29 | 14 | body | fix(infra): ignore the EMR rewrite of the sec... |
| e006f7b | 11-29 | 15 | subject | fix(scripts): check the phase 15 window run f... |
| 496f840 | 11-29 | 14 | subject | docs(phase-14): file the refused S2 step B plan |
| 02114ab | 11-29 | 14 | subject | docs(phase-14): file the S2 step A apply |
| 31c3d23 | 11-29 | 15 | subject | feat(scripts): add the phase 15 window runner... |
| 2a7f835 | 11-29 | 14 | subject | docs(phase-14): file the S2 re-plan in three ... |
| 87b6734 | 11-29 | 14 | subject | docs(phase-14): record the demo, certificate ... |
| 035fdda | 11-29 | 15 | body | fix(experiments): make the load generator sto... |
| 94d3b15 | 11-29 | 17 | subject | docs(phase-17): show the real Neptune query a... |
| 96e2d49 | 11-29 | 17 | subject | docs(phase-17): file the demo items 11 and 16... |
| 30bc810 | 11-29 | 15 | body | fix(experiments): sweep the deferred load gen... |
| e300ef7 | 11-29 | 14 | body | fix(infra): add the EMR IMDS settings and the... |
| 6a1d91f | 11-29 | 17 | subject | docs(phase-17): add the demo script and the p... |
| 28c24aa | 11-29 | 14 | subject | docs(phase-14): file the failed S2 apply |
| bd3bb8c | 11-29 | 14 | subject | docs(phase-14): file the S2 plan and sheet fo... |
| bb94f3b | 11-29 | 15 | subject | feat(experiments): add the phase 15 query loa... |
| 034d2af | 11-29 | 14 | body | fix(infra): give each release asset check its... |
| d62701f | 11-29 | 17 | subject | docs(phase-17): plan the V1 autograder items ... |
| 65705ad | 11-29 | 14 | subject | docs(phase-14): file the failed S2 plan at 43... |
| 9966452 | 11-29 | 14 | subject | docs(phase-14): file the S1 inventory read |
| 94bb815 | 11-29 | 14 | subject | docs(phase-14): file the S1 resit apply and u... |
| d14bccc | 11-29 | 14 | subject | docs(phase-14): file the S1 resit plan and sh... |
| 4341029 | 11-29 | 14 | body | fix(infra): shorten the service health dashbo... |
| 083eb7a | 11-29 | 14 | subject | docs(phase-14): file the failed S1 foundation... |
| 73fe37d | 11-29 | 14 | subject | docs(phase-14): record the S1 signature and t... |
| 3cd6b59 | 11-29 | 15 | subject | docs(phase-15): file the phase 15 cut list wi... |
| 8748423 | 11-29 | 14 | subject | docs(phase-14): file the S1 foundation plan r... |
| d0b4273 | 11-29 | 14 | subject | docs(phase-14): record tonight's decisions an... |
| 3f22ee7 | 11-29 | 14 | subject | docs(phase-14): file the group 1 records and ... |
| 0f32377 | 11-29 | 14 | subject | fix(services): sweep the phase 14 deferred me... |
| 433742a | 11-29 | 14 | subject | fix(scripts): sweep the phase 14 deferred dep... |
| aaa119e | 11-29 | 14 | subject | docs(phase-14): file the staging dry run and ... |
| 82f3dd5 | 11-29 | 14 | body | feat(infra): add the evidence archive key to ... |
| 2c310d6 | 11-29 | 14 | subject | fix(infra): close the phase 14 deploy gaps fo... |
| 7170a34 | 11-29 | 14 | subject | docs(phase-14): record the phase 14 kickoff d... |
| c0deb12 | 11-29 | 11 | subject | docs(gates): record the phase 11 and 13 human... |
| 983329d | 11-29 | 13 | body | chore(factory): ratify the C14 hook fixes |
| 34d8b27 | 11-29 | none | none | Merge track-1 work for phases 11 to 15 |
| 1506e5c | 11-29 | 11 | subject | docs(gates): record the phase 11 and 13 defer... |
| ca5a664 | 11-29 | 11 | subject | fix(scripts): sweep the phase 11 and 13 defer... |
| e6423d4 | 11-29 | 11 | subject | docs(gates): file the phase 11 and 13 records... |
| 211b7d9 | 11-29 | 15 | subject | feat(experiments): pin the phase 15 drafts to... |
| 4d2f4b7 | 11-29 | 15 | body | test(infra): add the worker-wake and Luna IAM... |
| 49e6caf | 11-29 | 14 | body | feat(services): add a GPT-5.6 Luna answer fal... |
| f5fb8f9 | 11-29 | 15 | body | fix(infra): keep the worker wake one-way and ... |
| b95c45f | 11-29 | 15 | body | feat(infra): add bounded ECS autoscaling and ... |
| 89d64a8 | 11-29 | 15 | body | feat(infra): launch bounded EMR runs from a s... |
| e2bdd6b | 11-29 | 15 | body | fix(datasets): upload the DBLP subset once wi... |
| 3d7b37c | 11-29 | 15 | body | feat(hadoop): take the bounded DBLP input lim... |
| 70b16cf | 11-29 | 15 | body | feat(spark): take J09 staging bounds from the... |
| e2ecdd0 | 11-29 | 13 | body | fix(scripts): keep automatic shutdown running... |
| 6f40a96 | 11-29 | 15 | body | feat(datasets): add a bounded cloud-side DBLP... |
| c8dddfb | 11-29 | 11 | body | feat(scripts): make course cleanup human-only... |
| 81c05d6 | 11-29 | 12 | subject | docs(gates): update the phase 12 human gate |
| 104bd3d | 11-29 | 11 | body | docs(handoff): hand track-1 over to Claude Code |
| 1f873c0 | 11-29 | 05 | body | chore(track-1): checkpoint unreviewed drafts ... |
| 43d05c0 | 11-29 | 05 | subject | docs(gates): record the phase 5 human gate |
| d577ac3 | 11-29 | none | none | Merge track-1 offline release work |
| 8ccfa6e | 11-24 | 13 | body | docs(release): record the verified offline re... |
| aa55c88 | 11-24 | 14 | body | test(aws): model the disabled loader in the p... |
| 8ce8bd2 | 11-24 | 14 | body | docs(release): record private loader setup an... |
| 93d65e3 | 11-24 | 14 | body | feat(aws): bind the private Neptune loader task |
| e9ed015 | 11-24 | 14 | body | feat(services): package the private Neptune l... |
| abf2a34 | 11-24 | 17 | body | docs(demo): prepare the offline recording and... |
| 3b62801 | 11-24 | 13 | body | docs(release): record loader and experiment v... |
| bc1dec4 | 11-24 | 14 | body | fix(storage): match Neptune CSVs to the seale... |
| b192ac1 | 11-24 | 13 | body | feat(ops): execute signed experiment stages |
| b70e53c | 11-24 | 12 | body | docs(release): record clean rehearsal and clo... |
| 3636b43 | 11-24 | 14 | body | test(smoke): verify the real sample collabora... |
| 87eb099 | 11-24 | 15 | body | docs(experiments): prepare seven bounded run ... |
| 8094100 | 11-24 | 12 | body | feat(aws): scope runtime and arm course retir... |
| f3a4df6 | 11-24 | 11 | subject | docs(phase11): record the offline verificatio... |
| d0fb346 | 11-24 | 13 | body | fix(ops): rehearse smoke from a clean checkout |
| 0a3e81a | 11-24 | 11 | body | fix(services): bind query evidence to the gra... |
| 20f032a | 11-24 | 11 | body | fix(rag): verify graph snapshot provenance |
| 97df945 | 11-24 | 13 | body | feat(ops): archive signed dashboard captures |
| 4dd7b99 | 11-24 | 13 | body | feat(ops): add reproducible release checks an... |
| 93adb00 | 11-24 | 14 | body | docs(aws): prepare the offline release handoff |
| 7a92c17 | 11-24 | 11 | body | feat(ops): launch the verified Hadoop output ... |
| ec121c6 | 11-24 | 13 | body | fix(rag): accept run-scoped keys in the seman... |
| 51d287c | 11-24 | 11 | body | feat(services): wire the packaged collaborati... |
| bd06db9 | 11-24 | 11 | body | test(contracts): verify run-scoped vector replay |
| 89a42a4 | 11-24 | 11 | body | fix(spark): bound the size of each embedding ... |
| 238d55f | 11-24 | 11 | body | feat(storage): verify graph loads and isolate... |
| 723dd1a | 11-24 | 11 | body | feat(rag): serve graph pages and vector-only ... |
| f65b38b | 11-24 | 11 | body | feat(rag): read the verified bounded graph ex... |
| 459f239 | 11-24 | 11 | body | test(contracts): verify the runtime metric ex... |
| 14738f4 | 11-24 | 11 | body | feat(spark): publish researcher metric shards... |
| c28d938 | 11-24 | 11 | body | build(storage): include the AWS queue client |
| 97e9779 | 11-24 | 17 | body | docs(report): draft the offline final report ... |
| 2cc93b8 | 11-24 | 16 | body | docs(rag): add a thirty-question collaboratio... |
| 8cc845c | 11-24 | 11 | body | docs(status): record the offline release dire... |
| dd6c95e | 11-24 | 11 | body | docs(status): record the fresh-session handoff |
| b440173 | 11-24 | 11 | subject | docs(phase11): record the review and price th... |
| fd2a72d | 11-24 | 11 | body | feat(ops): stage the reviewed Hadoop release ... |
| 4e29388 | 11-24 | 11 | body | test(services): release the monitor while awa... |
| 652747c | 11-24 | 11 | body | fix(rag): scope Neptune reads to graph member... |
| 3342564 | 11-24 | 11 | body | fix(spark): bind graph vertices to versioned ... |
| 0042e32 | 11-24 | 11 | body | fix(spark): publish verifiable embedding lineage |
| 9b0c00a | 11-24 | 06 | body | build(spark): pin Spark 4.1.3 for EMR 8.2.0 |
| 02ee268 | 11-24 | 11 | body | feat(storage): read bounded S3 lineage compan... |
| d1ba512 | 11-24 | 11 | body | test(contracts): cover adversarial query and ... |
| 3d0b40b | 11-24 | 12 | body | feat(ops): run the bounded Hadoop graph pipel... |
| bdbce80 | 11-24 | 04 | body | feat(hadoop): emit a verified receipt for bou... |
| feba542 | 11-24 | 05 | body | fix(entity-resolution): distinguish skipped a... |
| 3741eb3 | 11-24 | 10 | body | fix(services): settle explain timeouts before... |
| 4c6e712 | 11-24 | 04 | subject | docs(agent-runs): record phase 4, 6, 9, 10 an... |
| a765743 | 11-24 | none | none | chore(agents): ratify narrower command guards |
| d559aa0 | 11-24 | 13 | body | build(sbt): limit test concurrency and launch... |
| add63ee | 11-24 | 13 | body | feat(ops): serialize sbt runs through the bui... |
| a866727 | 11-24 | none | none | chore(track-1): merge main for serial work |
| b8a5ce9 | 11-24 | 06 | body | chore(track-1): checkpoint unreviewed drafts ... |
| 1aff1f2 | 11-23 | none | none | Merge track-2 cleanup drafts |
| 23a3498 | 11-23 | 12 | body | chore(ops): keep the parked cleanup drafts |
| 6567f16 | 11-23 | none | none | Merge branch 'track-2' |
| 6cc99a5 | 11-23 | 10 | body | docs(track-2): record the serial handoff |
| 572eae7 | 11-23 | 10 | body | chore(track-2): checkpoint unreviewed drafts ... |
| 5512f0e | 11-23 | 10 | body | feat(rag): read Neptune nodes within the appr... |
| 2add92f | 11-23 | 09 | subject | docs(rag): record the Phase 9 closeout |
| ea70a7d | 11-23 | 07 | subject | docs(agent-runs): record phase 7 and 8 human ... |
| 9e4f5f7 | 11-23 | 09 | body | test(rag): verify the bounded runtime benchmark |
| 66d4c6d | 11-23 | none | none | docs(agents): record the C21 decision verbatim |
| ddc269f | 11-23 | 09 | body | feat(rag): verify and audit evidence-backed a... |
| d547bd3 | 11-23 | 09 | body | feat(rag): retrieve bounded path and semantic... |
| 5dd2d1d | 11-23 | 09 | body | feat(rag): plan collaboration queries with co... |
| aef1efe | 11-23 | none | none | Merge commit 'c380790c706dfabae02dce9fe0143ee... |
| 1bf135d | 11-23 | none | none | Merge commit '49dd7779ed37bcf3f67ad36d3b68c22... |
| 2a2b400 | 11-23 | none | none | Merge commit '6fe6a8aceffd2b3d8bc689fb4de3c34... |
| b3c16fd | 11-23 | 06 | subject | docs(spark): preserve Phase 6 replay evidence |
| 8b06f54 | 11-23 | none | none | docs(agents): adopt the C21 human brief |
| c380790 | 11-23 | 07 | body | docs(track-2): record the briefing decision a... |
| 06e6ee4 | 11-23 | 07 | body | feat(storage): persist Neptune load claims |
| 609d520 | 11-23 | 06 | body | test(spark): bound export tests for cold loca... |
| 7a211b6 | 11-23 | 04 | body | test(hadoop): reuse configuration across DBLP... |
| 2bdbd9a | 11-23 | 06 | subject | docs(spark): record the local phase 6 gate |
| 49dd777 | 11-23 | 12 | subject | docs(infra): record the phase 12 offline gate |
| 8161d04 | 11-23 | 06 | body | test(spark): verify known graphs and temporal... |
| 890653a | 11-23 | 06 | body | feat(spark): complete distributed collaborati... |
| 9e144fb | 11-23 | 12 | body | feat(infra): define bounded EMR and ECS execu... |
| 141ecdf | 11-23 | 12 | body | docs(infra): record storage validation and re... |
| 7ffcf02 | 11-23 | 12 | body | feat(ops): add reviewed release and bounded-r... |
| e3a18cc | 11-23 | 12 | body | docs(infra): record offline foundation valida... |
| 043e2a5 | 11-23 | 12 | body | feat(infra): define private storage for graph... |
| e2965ee | 11-23 | 06 | body | test(spark): replay exports through storage c... |
| 33b7394 | 11-23 | 06 | body | feat(spark): export temporal collaboration gr... |
| 9834ee1 | 11-23 | 12 | body | feat(infra): add the course Terraform foundation |
| 6fe6a8a | 11-23 | 09 | subject | docs(services): record the phase 9 and 10 gate |
| 36f7372 | 11-23 | 10 | body | test(services): cover the REST query-to-evide... |
| 584cb1e | 11-23 | 10 | body | feat(services): add evidence graph and explai... |
| 16d68ba | 11-23 | 10 | body | fix(build): preserve Netty metadata in the se... |
| cf74a6d | 11-23 | 06 | body | build(spark): isolate local test JVM |
| f51c751 | 11-23 | 04 | subject | docs(track-1): record the phase 4 and 5 gate |
| c7a5097 | 11-23 | 10 | body | feat(services): add durable query jobs |
| 3c1504b | 11-23 | 10 | body | build(rag): package the versioned prompt assets |
| ec75da8 | 11-23 | 04 | body | feat(hadoop): verify bounded exports and ORCI... |
| a2e7ec6 | 11-23 | 04 | body | feat(core): bind exact link evidence to sourc... |
| 5933f83 | 11-23 | 10 | body | feat(services): add the HTTP transport founda... |
| 0fd2128 | 11-23 | 04 | body | fix(hadoop): validate DBLP input and bind exa... |
| d0478cf | 11-23 | 04 | body | fix(hadoop): reject damaged profiles and bind... |
| 4807b86 | 11-23 | none | none | Merge branch 'main' into track-2 |
| 3888f54 | 11-23 | none | none | chore(agents): set the Codex model floor to Sol |
| 78b8552 | 11-23 | 07 | subject | docs(track-2): record the phase 7 and 8 approval |
| d500ea9 | 11-23 | none | none | docs(agent-runs): record the Codex primary de... |
| 1b2acd3 | 11-23 | none | none | chore(agent-runs): checkpoint phases 4 and 5 |
| 14dd5e1 | 11-23 | none | none | chore(agent-runs): checkpoint phases 7 and 8 |
| fc0b07c | 11-23 | 03 | subject | docs(agent-runs): match the phase 3 attachmen... |
| 2a858b0 | 11-23 | 04 | subject | docs(agent-runs): file the reopened phase 4 a... |
| 5dad98d | 11-23 | 08 | subject | docs(agent-runs): file the last phase 8 reports |
| f98767b | 11-22 | 07 | subject | docs(track-2): checkpoint the reviewed phase ... |
| 581f389 | 11-22 | 08 | body | feat(storage): recover interrupted Bedrock em... |
| 2c0788a | 11-22 | 08 | body | test(storage): gate live AWS adapter cases se... |
| 697ab3a | 11-22 | 08 | body | build(storage): isolate the AWS integration t... |
| 47be1b7 | 11-22 | 05 | subject | docs(phase-05): record the shared human gate |
| 1ef9eda | 11-22 | 05 | body | fix(entity-resolution): verify author slots a... |
| bcaaf50 | 11-22 | 05 | body | test(entity-resolution): challenge adjudicati... |
| 49ace46 | 11-22 | 05 | body | docs(entity-resolution): checkpoint the adjud... |
| 56be269 | 11-22 | 05 | body | feat(entity-resolution): run bounded adjudica... |
| 5dac6a3 | 11-22 | 05 | body | docs(entity-resolution): checkpoint the match... |
| ac0c387 | 11-22 | 05 | body | feat(entity-resolution): score source-bound i... |
| e3b8cbd | 11-22 | 06 | subject | docs(spark): compare Scala runtimes for phase 6 |
| 3579e1b | 11-22 | 04 | subject | docs(phase-04): checkpoint the supported Hado... |
| 12b40d4 | 11-22 | 04 | subject | fix(hadoop): close the supported phase 4 revi... |
| f84fc59 | 11-22 | 04 | body | test(hadoop): cover adversarial inputs and gi... |
| 88e7fc8 | 11-22 | 04 | subject | docs(hadoop): file the phase 4 job evidence a... |
| 698f85a | 11-22 | 04 | body | test(build): add Hadoop runtime to adversaria... |
| 33a6ea2 | 11-22 | 04 | body | feat(hadoop): export typed Spark inputs with J09 |
| ff2955b | 11-22 | 04 | body | docs(status): park author mention exact linking |
| 71b00e3 | 11-22 | 04 | body | feat(hadoop): prepare exact links and bounded... |
| 41c1658 | 11-22 | 04 | body | docs(status): park the exact-link provenance ... |
| 0256f2c | 11-22 | 04 | body | docs(status): park the remaining J02 review b... |
| e9344bc | 11-22 | 04 | body | fix(hadoop): expand pairs for every author team |
| 886e15d | 11-22 | 04 | body | docs(status): record the J02 report edit denial |
| 3b35e2a | 11-22 | 04 | body | docs(status): park corrupt ORCID gzip input |
| e4b6441 | 11-22 | 07 | subject | docs(track-2): record the pending phase 7 and... |
| 63953f5 | 11-22 | 04 | body | feat(core): keep raw source affiliations on a... |
| 115daa5 | 11-22 | 04 | body | docs(status): record the larger track 1 work ... |
| 2a7e626 | 11-22 | 04 | body | feat(core): keep team size on coauthor pair c... |
| e6ed5ba | 11-22 | 04 | body | feat(core): keep source work IDs and topics |
| da3c4ae | 11-22 | 04 | body | feat(core): keep source author and ORCID work... |
| 1e6bf7d | 11-22 | 08 | body | docs(storage): check storage and embedding li... |
| f1e2cfd | 11-22 | 08 | body | feat(storage): encode Neptune bulk-load CSV |
| 145504e | 11-22 | 04 | body | docs(status): record the track 1 switch to Codex |
| 5bfb23f | 11-22 | 08 | body | test(rag): check embedding ingestion and retr... |
| 6e23edc | 11-22 | 08 | body | feat(rag): add verified semantic context retr... |
| 19110e8 | 11-22 | 08 | body | feat(storage): add bounded embedding ingestion |
| 9bbbb37 | 11-22 | 07 | subject | feat(storage): commit the current vector file... |
| ca16baa | 11-22 | 04 | body | docs(agent-runs): file the 4B reports and upd... |
| 507ef84 | 11-22 | 04 | body | test(hadoop): fix the slow and flaky local jo... |
| be44900 | 11-22 | 04 | body | feat(core): put mention ids and positions on ... |
| 5343202 | 11-22 | 04 | body | feat(hadoop): add the publication team and co... |
| 625a400 | 11-22 | 08 | body | test(experiments): validate vector ingestion ... |
| d3c3dc3 | 11-22 | 08 | body | docs(experiments): prepare the bounded vector... |
| e8390cd | 11-22 | 08 | subject | docs(track-2): record the phase 8 kickoff |
| 86d055a | 11-22 | 04 | body | docs(datasets): mark Q-DBLP-4 resolved in the... |
| ab8ccda | 11-22 | 04 | body | feat(hadoop): add the dblp extract job J01 |
| c67fc85 | 11-22 | 07 | body | feat(storage): add DynamoDB conditional writes |
| 3e165cc | 11-22 | 07 | body | feat(storage): add local S3 and Neptune adapters |
| fa0b7de | 11-22 | 07 | body | build(storage): add the AWS SDK clients |
| 82fe375 | 11-22 | 07 | body | docs(storage): record the AWS SDK version choice |
| 9e3711e | 11-22 | 07 | body | test(core): check the shared export contracts |
| 5e2af0d | 11-22 | 06 | subject | feat(core): add phase 6 export contracts |
| 5610d18 | 11-22 | 07 | subject | docs(track-2): record the phase 7 kickoff |
| 974d810 | 11-22 | 04 | body | test(contracts): check core and python normal... |
| 5cbc3e0 | 11-22 | 04 | body | docs(agent-runs): file the 4A reports and upd... |
| a73f4a2 | 11-22 | 04 | body | build(hadoop): add the hadoop client runtime ... |
| 1b9ba71 | 11-22 | 04 | body | fix(datasets): make the linkage key fold matc... |
| 79ccb65 | 11-22 | 04 | body | feat(core): add MatchCandidate, exact id keys... |
| 4670fae | 11-22 | 04 | body | docs(status): plan out phases 4 and 5 for tra... |
| 3310852 | 11-22 | 04 | body | chore(agents): add two-track unattended mode |
| f5733a7 | 11-21 | 03 | subject | docs(agent-runs): record phase 3 ratification |
| 542da44 | 11-21 | 03 | body | feat(core): add the data contracts, stable id... |
| a17a43f | 11-21 | 03 | body | chore(agents): agents write their own reports... |
| 3c00e13 | 11-20 | none | none | chore(agents): cut token use with a context m... |
| abbfd9c | 11-20 | 02 | subject | docs(agent-runs): record phase 2 ratification |
| e243a81 | 11-20 | 02 | body | build(repo): add the ScholarChain build skeleton |
| 0008aeb | 11-20 | 01 | subject | docs(agent-runs): record the phase 1 probe re... |
| 1f16b41 | 11-20 | 01 | body | chore(build): add the first gitignore |
| 6919c8f | 11-20 | 01 | body | chore(claude): commit the local claude settin... |
| 60cc3cf | 11-20 | 01 | body | docs(agent-runs): add the codex post-ratifica... |
| 29a15e4 | 11-19 | 01 | subject | docs(agent-runs): record phase 1 ratification |
| ea40129 | 11-19 | 01 | body | feat(agents): build the ScholarChain agent fa... |
| 1b86fb0 | 11-19 | 00 | body | feat(agents): add factory-engineer seed agent |
| 2a997c6 | 11-19 | 17 | body | docs(readme): add assignment spec as readme |
| 6d6e32c | 11-18 | none | none | update(documentation): moved assignment spec |
| a139f4a | 09-14 | none | none | changed the research question and updated som... |
| 1536e2b | 09-14 | none | none | Revise project information in README.md |
| 9e6d59a | 09-14 | none | none | Update README.md |
| 9c853b8 | 09-14 | none | none | Initial commit |

Totals: subject 103, body 184, none 22.
