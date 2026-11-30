# P15-T2-R1 findings and fixes (experiment-engineer)

Companion to `20261130T040500Z-experiment-engineer-P15-T2-R1-addendum.md`.
Tests are in `load-tests/phase15-query-load/tests/` (L = test_loadgen, D = test_derive) and
`experiments/phase15-course/test_validate_drafts.py` (V).

| Finding | Fix | Tests |
| --- | --- | --- |
| MAJOR 1: a parse failure loses the row; `main` says "refused" after sending | `parse_reply` turns any failure into `invalid_response` or `oversize`; `send` catches everything; `main` exits 3 with "failed after sending" once raw files exist | L `test_hostile_bodies_each_get_a_raw_row`, `test_hostile_body_does_not_abort_the_matrix`, `test_a_failure_after_sending_still_seals_and_is_not_called_refused` |
| MAJOR 2: the cap applies per socket step | A watchdog cuts the whole request; per-step timeouts use the time left; a late reply is a `DeadlineExceeded` timeout; derive counts `over_deadline` rows as timeouts; the `d_plan` bound and the README are true | L `test_slow_drip_is_cut_at_the_whole_request_deadline`, `test_slow_headers_are_cut_at_the_whole_request_deadline`, `test_errors_and_timeouts_stay_in_the_denominator_without_retries`; D `test_over_deadline_rows_are_errors` |
| MAJOR 3: a rehearsal looks like a live run | generator.json and the summaries carry provenance and `data_class`; a rehearsal table title is marked; rehearsal raw or derived data is refused under `experiments/`; live raw needs the ALB origin | L `test_generator_records_provenance`, `test_rehearsal_raw_cannot_land_in_the_experiment_tree`; D `test_summary_carries_provenance_and_marks_rehearsal`, `test_live_raw_needs_an_alb_origin`, `test_rehearsal_cannot_be_derived_into_the_experiment_tree` |
| MINOR: rows of unrecorded levels; sealing without a lock | Unrecorded levels are flagged `missing_level_record`; the seal runs under the writer lock after every thread joins; a late append raises | D `test_rows_of_unrecorded_levels_are_flagged`; L `test_append_after_seal_is_refused` |
| MINOR: a bad or `-0000` Date aborts | Counted as `unparsed_server_dates` per row | D `test_bad_date_headers_are_flagged_not_fatal` |
| MINOR: the token can go to any https host | A live run requires the ALB host pattern | L `test_live_token_goes_only_to_an_alb_host` |
| MINOR: the derive pin is not enforced | The manifest must pin derive.py; derive refuses a digest mismatch; runner mode records it as unpinned | L `test_missing_derivation_pin_is_rejected`; D `test_derivation_pin_is_enforced` |
| MINOR: C and integrated timing and pricing | Integrated timeout 21,600 s, NAT 21,600 s, Neptune and ALB 14,400 s, limit $4.55 | V `test_integrated_window_covers_the_backlog_with_margin` |
| P15-T1 (a): about 16 messages | C: 16 messages, target 4, counts in flight; send rule 16 > 4 x 2 | V `test_backlog_scales_out_past_the_per_task_target` |
| P15-T1 (b): runner contract | `--plan/--out` mode, `requests.jsonl` for E, `summary.json`, exit 0 or 3 | L `RunnerPlanTest` (4 tests) |
| Human ruling P15-B1 | A live run needs a readable, loadable `--cacert` and is refused before any send otherwise; rehearsal keeps the system store; generic help text | L `test_live_run_without_cacert_is_refused_before_any_send`, `test_live_run_with_a_missing_cacert_path_is_refused_before_any_send`, `test_live_run_with_an_unloadable_cacert_is_refused_before_any_send`, `test_rehearsal_needs_no_cacert` |

## Contract needed from infra-engineer in `scripts/lib/course_window.py`

1. In `plan.json` `workload`, add `questionsDocument` (D) and `benchmarkDocument` (E).
   Each is the UTF-8 text of the signed file, read with `committed_blob(commit, path)`, and
   its SHA-256 must equal `questionsSha256` or `benchmarkSha256`.
   D's manifest workload also needs `questionsPath`:
   `load-tests/phase15-query-load/d-query-cohort.json`.
2. Optional: add `retrieval` (`graphLimit`, `vectorLimit`, `maxPathDepth`) and E's
   `maxEvidenceGets` and `maxEvidenceGetsPerResponse`.
   Without them the generator uses 8, 5, 2, 900 and 10.
3. Set `CURL_CA_BUNDLE` to the CA bundle path the operator gives.
   A live plan without it is refused (exit 2).
4. Count `requests.jsonl` rows for E as POSTs, including `not_started` rows, which are not
   sent.
   `summary.json` `requestsSent` excludes them.
   Evidence GETs go to `evidence.jsonl`.
5. After exit 0 or 3, run `derive.py --raw <out> --out experiments/phase15-course/derived/<run-id>`.
