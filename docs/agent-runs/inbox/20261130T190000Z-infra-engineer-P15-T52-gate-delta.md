# P15-T52 gate delta for the release at Z (1/3 headroom rule)

This applies to the gate draft `20261130T175000Z-infra-engineer-P15-T40-gate-release.md`.
It replaces only the lines below. Every other line, and the placeholders, stay as in that draft,
with Y read as Z.

Sign 1 (image):

```text
BUDGET-REMAINING-USD: 20.80
```

Sign 2 (release plan, `plan.sh --cost-usd 2.20`):

```text
COST-ESTIMATE-USD: 2.20
```

Sign 3 (after READY), replacing its two cost lines and its budget line:

```text
LOADER-COST-ESTIMATE-USD: 0.03
APPROVED-EXPERIMENT-COST-LIMIT-USD: 1.95
BUDGET-REMAINING-USD: 18.59
```

- Release 2.20 = 1.65 x 1.33.
- Ingestion 1.95 = 1.46 x 1.33; the manifest `maxCostUsd` must be at least 1.95 as well.
- Loader 0.03: 0.02 x 1.33, rounded up to the cent.
- Chain: 20.80; - 2.20 (release) - 0.01 (push) = 18.59; - 0.03 (loader) - 1.95 (ingestion) = 16.61;
  - 0.10 (S7, 0.07 x 1.33) = 16.51.
