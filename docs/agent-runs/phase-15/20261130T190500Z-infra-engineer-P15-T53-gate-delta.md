# P15-T53 gate delta for the release at Z (final values)

This applies to the gate draft `20261130T175000Z-infra-engineer-P15-T40-gate-release.md`.
It supersedes `20261130T190000Z-infra-engineer-P15-T52-gate-delta.md`.
Every other line and placeholder stays as in the T40 draft, with Y read as Z (the final Z commit).

Sign 1 (image):

```text
BUDGET-REMAINING-USD: 20.80
```

Sign 2 (release plan, `plan.sh --cost-usd 2.20`):

```text
COST-ESTIMATE-USD: 2.20
```

Sign 3 (after READY), replacing its cost lines and budget line:

```text
LOADER-COST-ESTIMATE-USD: 0.03
APPROVED-EXPERIMENT-COST-LIMIT-USD: 1.95
BUDGET-REMAINING-USD: 18.59
```

S7 (window retirement), when signed:

```text
APPROVED-WINDOW-COST-ESTIMATE-USD: 0.10
```

- Release 2.20 = 1.65 x 1.33.
- Ingestion 1.95 = 1.46 x 1.33; the manifest `maxCostUsd` must be at least 1.95.
- Loader 0.03 = 0.02 x 1.33, rounded up. Teardown 0.10 = 0.07 x 1.33, rounded up.
- Chain: 20.80; - 2.20 - 0.01 (push) = 18.59; - 0.03 - 1.95 = 16.61; - 0.10 = 16.51.
- Recorded exception (human, P15-T53): Titan stays at 4 workers x 13 rpm per Region, 52 against
  the fixed 60 rpm quota.
- Loader `load_max_seconds` is 1200 in the release and retire drafts.
