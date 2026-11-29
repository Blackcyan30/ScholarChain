# Course retirement and admission controls

All retirement flags default to false.
`course_cleanup_enabled` selects human-only cleanup.
Keep the bounded pipeline configuration and set `pipeline_accepts_new_runs=false`
in the separately approved preparation plan.
The live preparation disables the current workflow and its historical launch grants.
Independent observation must confirm drain before human cleanup.

`course_unlock_neptune_deletion` is the explicit human preparation flag.
It turns off Neptune deletion protection, clears the advertised endpoint and keeps
the writer, backups, encryption and configured final snapshot.
The later reviewed removal uses `course_retire_neptune` to delete the writer and
cluster while retaining subnet and parameter groups.
`course_retire_nat` retires NAT, its EIP, private default routes and private internet
egress rules while retaining the public network configuration.
DynamoDB deletion protection and create-only S3 policy remain enabled.
The DynamoDB and S3 protections are independent of the human cleanup toggle.

## Approved run window

`course_window_retirement_enabled` is separate from human cleanup.
It requires an ephemeral course environment with human cleanup disabled.
`course_window_admission = { run_id, launch_by }` authorizes one exact name and UTC
launch deadline in an active window.
Each additional run gets a separately approved window release and lease.
Use the same lease fields in that release's presigned retirement plan.
`ValidateRequest` binds the payload run ID, actual Step Functions execution name and
actual start time, with the deadline exclusive.
The EMR role requires the fixed `ScholarChainRun` request tag and explicitly denies
cluster starts at or after the deadline.
The role applies the same deny to older workflow definitions that share it.

The explicit `course_window_neptune_deletion_waiver` keeps Neptune queryable during
the window while allowing removal through the presigned retirement.
Its snapshot is `scholarchain-course-graph-final-` plus the first twelve lowercase
hexadecimal SHA-256 characters of the approved run ID.
The evidence verifier must observe expiry, drain, and the exact archive before any
retirement operation.
The report bucket reserves `windows/*` for conditional create-only objects and
denies current-version and version-specific deletes.
The mock window creates three dashboards, and its NAT and Neptune retirement plan
retains all three.

## Remaining integration

The complete mock plan reported ten reviewed egress and Neptune deletions and one
update, the graph loader's IAM policy.
During human preparation, remove the Neptune loader statement so the later human
retirement plan has only deletes.
The automated window can review the exact same permission narrowing at retirement.
