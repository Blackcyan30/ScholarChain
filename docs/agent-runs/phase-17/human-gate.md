# Phase 17 human gate

Accepted commit: cf9ebbadb8dc6a9e3739b16a0b236c5d7f803b58

Reviewed: README, docs, reports/final-report.md, the demo script, the claims index and the
phase 15 to 17 evidence folders.
Accepted: the documentation, with every live result sourced from a filed report or a slot.
Manual changes: my manual steps and rulings of 2026-11-30 are listed in the final report,
section "Manual interventions and rulings".
Known limitations: the Neptune load did not complete; the live query serves metric questions
only, with paths and communities shown from the Spark export in S3; D and E not run.
Remaining risk: NAT and the load balancer stay up overnight with Neptune stopped; full
teardown follows the archive fix.
