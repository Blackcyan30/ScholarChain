HARNESS: claude-code
MODEL: sonnet (Sonnet 5.5), standard tier

STATUS: COMPLETE
OWNER: service-engineer
WORK ORDER: P15-T7 loader whole-advance and S3 timeouts sized for the integrated load.
FILES CREATED: none
FILES MODIFIED:
- modules/services/src/main/scala/scholarchain/services/runtime/NeptuneLoadCommand.scala
- modules/services/src/main/scala/scholarchain/services/runtime/NeptuneLoadConfig.scala
- tests/module-unit/services/scholarchain/services/runtime/NeptuneLoadConfigSuite.scala
COMMANDS RUN:
- source toolchain/env.sh && bash scripts/locked-check.sh check
TEST RESULTS:
- locked-check check: pass; services 152 passed (3 new tests), markTestRun "10 project test runs passed", success 1:33:50.
VALIDATION RESULTS:
- Advance bound: optional env SCHOLARCHAIN_NEPTUNE_LOAD_MAX_SECONDS, default 35 (sample unchanged), accepted 35..1200 digits only, else invalid-config (exit 1).
- S3 client: sample 4 s call / 3 s attempt as before; extended bound 120 s / 119 s. DynamoDB and Neptune clients keep 4 s / 3 s. Whole-advance deadline interceptor still ends every call.
- Ceiling 1200 s covers the 5-10 min estimate; far under the 8 h lease.
ASSUMPTIONS:
- Explicit setting rather than deriving from the signed bound, since the signed config document has a closed field set.
- 120 s per S3 call is enough for a 135 MB part; not measured on Fargate.
RISKS:
- infra-engineer must set SCHOLARCHAIN_NEPTUNE_LOAD_MAX_SECONDS (for example 900) in the loader task env and keep runtime_stop_at / task stop at least that far past launch; the bound never extends a lease or window itself.
- Task size (1 vCPU / 6 GB) is still infra's.
- MODULE.md note: new optional env var and ceiling 1200 s.
MANUAL ACTION REQUIRED: none
BLOCKED-ON OWNER: none
BLOCKED-ON EVIDENCE: none
NEXT GATE: infra-engineer sets the env var; code-reviewer review.
