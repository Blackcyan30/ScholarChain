HARNESS: claude-code
MODEL: sonnet (claude-sonnet-5-5), effort per work order

STATUS: COMPLETE
OWNER: infra-engineer
WORK ORDER: P15-B1B3-INFRA (blocker 1 larger Hadoop input, blocker 3 EMR capacity), offline only
FILES CREATED: docs/agent-runs/inbox/20261129T095951Z-infra-engineer-P15-B1B3-INFRA-contract.md (names, profiles, downstream effects)
FILES MODIFIED: infra/terraform/environments/course/{emr.tf,workflow.tf,course.tfvars.example}; scripts/lib/{bounded_hadoop_publication.py,phase12_ops.py,run_bounded_hadoop_step.sh}; scripts/tests/{test_bounded_hadoop_publication,test_bounded_hadoop_step,test_bounded_workflow_render,test_phase12_ops}.py
COMMANDS RUN: unittest discover, terraform fmt/init -backend=false/validate/test, bash -n; no AWS calls, no plan, no commit
TEST RESULTS: `SC_TERRAFORM=... SC_RUN_SPARK_REPLAY=0 python3 -B -m unittest discover -s scripts/tests` - pass, 383 tests, 3 skipped
VALIDATION RESULTS:
- Stateful replacements, IAM changes: none (no plan run; workflow_access.tf unchanged).
- `terraform fmt -check -recursive infra/terraform` - pass.
- `terraform -chdir=.../course init -backend=false` then `validate` - pass; `terraform test` - 8 passed, 0 failed.
- `bash -n scripts/lib/run_bounded_hadoop_step.sh` - pass.
- Cost: scaled runs add up to 2 Spot task nodes (budget table $3.69 integrated, $3.34 burst); the sample is unchanged.
ASSUMPTIONS: manifest `works` is a floor on J01 INPUT_RECORDS; Spot task group is created by EMR (documented); m6g or m5 applies to the whole cluster (no mixed architecture); input ceiling 1 GiB.
RISKS: course_experiment.py still pins 12587 bytes and fixed groups, so it rejects scaled or larger workflows; Hadoop jar SourceLimit is 64 MiB; producer keys under `dblp-subset/` miss the `bounded/dblp/*` raw protection (data.tf:41, data_access.tf:54); Spot needs `AWSServiceRoleForEC2Spot` (IAM, human); the Spark jar must include the new `--max-input-*` flags. Details in the contract file.
Dataset note: Hadoop reads only the exact `s3_key` (workflow head check, IAM resource, launcher head-object, `--input`), tested in test_bounded_workflow_render and test_bounded_hadoop_step. The Hadoop accepted-records counter is `evidence["hadoopReadback"]["hadoopAcceptedRecords"]` (also `hadoopInputRecords`).
MANUAL ACTION REQUIRED: none yet; a later plan needs the human's SHA-256 and cost sign-off.
BLOCKED-ON OWNER: none
BLOCKED-ON EVIDENCE: none (a guard-ownership hook once refused a command that used a shell variable as the command word or path; I reran it with literal paths)
NEXT GATE: reviewer pass, then owners align names (Spark `--max-input-*`, producer manifest fields), then a saved plan.
