# Phase 13 offline release rehearsal checkpoint

The human-created release checkout at `~/dev/ScholarChain-release` started clean at
detached revision `d0fb346e15e779ca0de72ca9b5b84f4924f08ffd` with no `target/`.
Check, package, packaged smoke and local archive verification passed there.
This is a checkpoint for that exact baseline.
Automatic retirement remains parked after independent review of a later draft.
[Phase 13 work order][prompt], [captured local output][output].

## Commands and observed proof

The orchestrator ran these commands from the detached release checkout.
The Terraform path is specific to the rehearsal machine.

```sh
bash scripts/check.sh --clean \
  --terraform /Users/talha/dev/ScholarChain-t2/target/phase-12-tools/terraform
bash scripts/package.sh
source toolchain/env.sh
bash scripts/smoke-test.sh --offline
```

1. **Check.** The backend-free provider validation passed for `d0fb346`.
   Operations tests ran 143 cases with 141 passes and two skips.
   The Scala queue finished at 17:25:22 CST on November 24.
   It recorded 1,471 passes, three ignored, zero failures and zero errors.
2. **Package.** The manifest lists four hash-verified assemblies.
   The local image is `linux/arm64` and configures user and group `10001:10001`.
   The output records its configuration digest.
   The local exporter left the registry manifest digest `null`.
3. **Smoke.** The packaged query returned verified evidence
   `evidence:062a161a574f8576fedd8979974e6129` with local stand-ins.
   The receipt pins the exact release, package manifest, service JAR and JDK.
4. **Archive.** The archive captured the checks, package manifest and smoke receipt.
   Exact manifest verification succeeded with SHA-256
   `3e6da203420a246df973e2ba318289e31ecb9332a47c033f4543e2bcd0ec686d`.

The original logs are optional local evidence in `~/dev/ScholarChain-t1/target/`.
The filenames end in `release-d0fb346-clean-check.txt`, `release-d0fb346-package.txt`
and `release-d0fb346-smoke.txt`.
The original archive is in `~/dev/ScholarChain-release/scripts/target/evidence/`.
Under the full revision above, use `offline-release-rehearsal/`.
From the rehearsal checkout, verify that archive with the observed manifest digest.

```sh
release_sha=d0fb346e15e779ca0de72ca9b5b84f4924f08ffd
rehearsal_archive="scripts/target/evidence/$release_sha/offline-release-rehearsal"
rehearsal_digest=3e6da203420a246df973e2ba318289e31ecb9332a47c033f4543e2bcd0ec686d
bash scripts/archive-evidence.sh verify --archive "$rehearsal_archive" \
  --expect-sha256 "$rehearsal_digest"
```

## Newer operations rehearsal

After preserving the exact `d0fb346` evidence, the orchestrator advanced the clean
detached checkout to `87eb0993ac530910a3a1f5b65154730b4c0ab4f4`.
That newer revision includes the reviewed Phase 12 changes and the experiment drafts.
The operations suite used the pinned Terraform executable for local rendering.

```sh
export SC_TERRAFORM=/Users/talha/dev/ScholarChain-t2/target/phase-12-tools/terraform
SC_RUN_SPARK_REPLAY=0 python3 -B -m unittest discover -s scripts/tests
```

It ran 158 cases with 155 passes and three skips.
Terraform formatting passed and Git reported a clean checkout.
This pass covered local rendered fixtures.
The newer checkout did not run provider validation or the parked watcher.
[Captured test footer][output].

## Private loader release rehearsal

The same clean detached checkout ran the operations suite at
`93d65e356433f72db3b71d5dfc8e921afeae7d90`.
One of its 184 cases failed and three were skipped.
The existing source-extraction fixture lacked `neptune_loader_csv_prefix`, an input
used by the newly extended bucket policy.
The reviewed fix supplied `null` for the disabled loader in the fixture and
preserved its assertions.
The fix changes the test fixture only. [Fixture repair and checks][loader-fixture].

The failed operations case is separate from the package and runtime rehearsal at
`93d65e3`.
That exact revision passed packaging, packaged loopback smoke, the real-sample
known-answer replay and the private loader replay against local stand-ins.
Find `offline-runtime-rehearsal/` under the full revision in
`~/dev/ScholarChain-release/scripts/target/evidence/`.
Its verified manifest SHA-256 is
`b5e15e82814c381ae463c577b976fc3cfd578c4ac172164f37e0abbe95df921b`.

After the fixture repair, the clean checkout at
`aa55c88193b8de271f954d2b0bd72648c16c6473` passed the same provider-free operations
command with 181 passes, three skips and zero failures.
The retained log is `target/release-aa55c88-provider-free-ops.txt` in Track 1.
The final unittest lines are preserved here.

```text
Ran 184 tests in 79.771s

OK (skipped=3)
```

The fixture owner's shared Scala check recorded 1,486 passes and three ignored.
A repeat shared check of the final source finished at 19:30:08 CST on November 24
with 1,486 passes, three ignored and zero failures.
The terminal log is `target/c14-final-shared-check.txt` in Track 1.

On `aa55c88`, the clean checkout also verified four packaged JARs and built a local
`linux/arm64` image, whose registry manifest digest remained `null`.
The packaged loopback smoke returned and retrieved
`evidence:062a161a574f8576fedd8979974e6129`.
The real DBLP sample replay returned and retrieved all eight citations for the
researchers tied at seven distinct coauthors.
The private loader replay verified 334 rows with one simulated submission and
ten status reads against local stand-ins.
The [portable result][final-receipt] records selected values and links each runtime
receipt to the archive by checksum.

The final local archive contains eight artifacts, including the check summary,
package manifest and all three runtime receipts.
It contains no deployed dashboard exports.
Run the following from `~/dev/ScholarChain-release` to verify the archive.

```sh
release_sha=aa55c88193b8de271f954d2b0bd72648c16c6473
final_archive="scripts/target/evidence/$release_sha/offline-final-rehearsal"
final_digest=4d4911819e9670bb08d647c3d07c8b6dca8924c38071f7fe1af0b01748ba9fee
bash scripts/archive-evidence.sh verify --archive "$final_archive" \
  --expect-sha256 "$final_digest"
```

The full backend-free Terraform provider check above is for `d0fb346` only.
Provider-backed validation of the newer source, a signed private launch, automatic
retirement and managed AWS proof remain open.
The checkout was restored to `bc1dec4` for the [offline demo][demo] after preserving
the `aa55c88` archive.

## Dashboard capture and automatic retirement

The signed dashboard export tool was reviewed and committed at
`97df9453c41bc7d67b6e7b17cb2bb7d164d381b4`.
Its local fixtures cover JSON and image selection, body and run identity,
and the capture interval.
The updated Terraform definitions at `8094100` have 31, 13 and 29 metrics.
Deployed dashboard creation, retention and exports need AWS evidence.
[Capture author report][camera], [later Terraform scope][p12].

The separate automatic retirement draft exercises success, failure and a launch that
never starts against local stand-ins.
The R3 author recorded 50 window tests, 34 dashboard tests and 45 operations tests.
The focused independent review passed 15 observation tests and skipped one
Terraform case.
It also found a recovery gap when SSM holds a valid version other than the signed one.
The following excerpt is from the independent review.

> A valid SSM pointer still set to `:8` when `:4` is signed raises `OperationError`
> after two empty EMR reads. The watcher retries only `DRAIN_RETRY`. Both the
> numeric version rejection and the unqualified lookup failure exited before a
> pointer repair within the watch period. Restarting after repair captured both.

The draft fails closed, which can leave already running NAT and Neptune resources
in place if the process exits and nobody restarts it.
Keep the draft uncommitted and run one more offline repair and review.
The `d0fb346` clean rehearsal excluded this draft and the later `8094100` Terraform.
The public load balancer remains billable until its separately approved removal.
Live saved plans, archive readback, resource deletion and cost remain unverified.

## Experiment preparation

Seven bounded Phase 15 drafts and their validator are committed at
`87eb0993ac530910a3a1f5b65154730b4c0ab4f4`.
The author reported nine validator regression tests passed.
The drafts contain plans and empty observations.
The reviewed Stage A dispatcher is at `b192ac198c240e0b4de6139e2f2a0be49e9acf64`.
It supports one separately signed baseline Hadoop or Spark stage.
In the clean detached checkout at that revision, the local operations suite ran 177
cases with 174 passes and three skips, using provider-free fixtures.
Its retained log is `target/release-b192ac1-provider-free-ops.txt`.
The final unittest lines are preserved here.

```text
Ran 177 tests in 69.521s

OK (skipped=3)
```

Managed experiment execution requires separate approval and a deployed run trace.
[Drafts and validator][experiments], [validator evidence][experiments-report],
[Stage A dispatch tests][dispatch-report].

[prompt]: prompt.md
[output]: output-offline-release-rehearsal.txt
[camera]: ../inbox/20261124T225146Z-infra-engineer-P13-DASHBOARD-CAPTURE-R1.md
[p12]: ../phase-12/runtime-retirement-c14-checkpoint.md
[loader-fixture]:
 ../inbox/20261125T011904Z-infra-engineer-P14-NEPTUNE-PRIVATE-TASK-FIXTURE.md
[final-receipt]: offline-final-release-receipt.json
[demo]: ../../../reports/demo-run-sheet.md
[experiments]: ../../../experiments/phase15-course/README.md
[experiments-report]:
 ../inbox/20261124T233355Z-experiment-engineer-P13-P15-OFFLINE-EXPERIMENTS-R2.md
[dispatch-report]:
 ../inbox/20261124T235307Z-infra-engineer-P13-EXPERIMENT-DISPATCH-R3-addendum.md
