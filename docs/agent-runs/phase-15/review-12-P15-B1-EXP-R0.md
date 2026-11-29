HARNESS: claude-code
MODEL: claude-opus-5-5, effort high

STATUS: COMPLETE
OWNER: code-reviewer
WORK ORDER: P15-B1-EXP + P15-B1-EXP-R1

| Req | Result | Basis |
|---|---|---|
| X1 | PASS | `main()` checks the hard-coded `BOUNDS` and `FLOORS` against the registry, and fails closed if they differ |
| X2 | PASS | integrated and a-baseline: integrated-100k, 102000, 100000. b-burst: burst-250k, 255000, 250000 |
| X3 | PASS | Both pins match HEAD. `verify_pin` refuses a stale pin |
| X4 | PASS | No `experiments/*/raw` exists or was touched |
| X5 | PASS | Windows match emr.tf (3/4/5 h), Spot is only in b-burst, and the floors match `min_accepted_works`. The drafts do not name the `run_size` profile |
| X6 | FAIL | No test covers X3 |

Findings, all NEW:
1. MAJOR, `/Users/talha/dev/ScholarChain-t1/experiments/phase15-course/test_validate_drafts.py`. No test calls `verify_pin` or `main()`. Repro in a scratch copy: set a-baseline's sha256 to 64 zeros. Unit tests still say OK, while `validate_drafts.py` says "stale pin". Owner: experiment-engineer.
2. MINOR, `b-burst.json:41` and `validate_drafts.py:126`. The draft allows `reviewed_instance_fleet`, but the launcher refuses `InstanceFleets` (`course_experiment.py:396`). Owner: experiment-engineer.
3. MINOR, `validate_drafts.py:59`. The registry is parsed with a regex, so one trailing `# comment` makes it refuse a valid registry. Owner: experiment-engineer.
4. MINOR, `README.md:15` still says "100,000 works". Owner: experiment-engineer.

VALIDATION RESULTS: REQUEST_CHANGES
TEST RESULTS: `python3 -B -m unittest discover -s experiments/phase15-course` - OK (11 tests). `python3 -B experiments/phase15-course/validate_drafts.py` - Validated 7 DRAFT manifests.
RISKS: I did not check the $10.33 plan against infra's $16.03 worst case.
FILES CREATED: none
FILES MODIFIED: none
BLOCKED-ON OWNER: none
NEXT GATE: experiment-engineer fixes finding 1, then re-review
