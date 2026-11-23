# Phase 4 Codex phase report

The [joint review][review] approved Phase 4 through `ec75da8` for bounded local use.
Human ratification is pending in the [joint gate packet][gate].
The [earlier report](phase-report.md) and [run log](run-log.md) record Claude Code work.
The [restart log](run-log-codex-restart.md) covers the Codex switch and deadline plan.

## Code and evidence

- `d0478cf` repaired J02 source normalization, shard identity and malformed ORCID
  UTF-8 rejects. [J02 closeout](run-log-codex-j02-closeout.md).
- `0fd2128` repaired J01 gzip aliases and J04 source-bound author keys and input
  inventories. [J01 and J04 closeout](run-log-codex-j01-j04-closeout.md).
- `a2e7ec6` added shared source-bound exact index and evidence records, an ORCID
  identifier helper, wire fixtures and tests. [Domain owner report][domain].
- `ec75da8` integrated the local bounded driver, verified output receipts and
  row envelopes, and fixed locale-sensitive counters. [Receipt][receipt] and
  [locale evidence][locale].

The shared constitutional change is `3888f54acf39fb90f8605eeb88ff304b6e306150`.
The [C14 archive](run-log-codex-c14.md) records the decision and probe.
Shared additive files and notes are listed in [Track 1 status][status].

## Gate evidence

- 15 real local Hadoop MapReduce stages processed DBLP, OpenAlex, Crossref and ORCID.
  [Stage inventory, paths and counters][stages].
- Split-boundary fixtures and exact pair-count tests passed, including 125,250
  unique pairs for a 501-author fixture. [Joint review][review] and
  [pair review](review-15-report.md).
- Each final bounded run emitted 747 typed J09 rows, including 107 pairs, and
  retained one J01 reject. J09 emitted zero rejects and zero entity decisions.
  [Stage evidence][stages] and [receipt readback][receipt].
- The same outputs reused all 15 stage receipts.
  Ordinary and Turkish executions matched counters and J09 payloads.
  Receipt digests, completion metadata and end-of-run wire envelopes were verified.
  [Receipt][receipt] and [locale evidence][locale].
- Exported works retain native record, snapshot, run and policy provenance.
  Three ORCID author profiles and 38 work assertions remain separate J02 evidence.
  Two supported ORCID institution rows entered J09. [Stage evidence][stages].
- All six adversarial cases passed and the reviewer approved the scoped gate.
  [Adversarial rerun](20261122T134725Z-test-engineer-P04-T11-addendum.md) and
  [joint review][review].

## Remaining limits

The locked full check initially passed 1,166 tests with 3 ignored and one P04-B11
failure, then passed 1,167 with 3 ignored and zero failures on an unchanged retry.
The latest logger diagnostic ran the full test workload and passed 1,167 with
3 ignored. The J01 exception did not recur in that diagnostic.
See the [locale owner's check report][locale] and [diagnostic report][diagnostic].

P04-B11 stays parked at the diagnosis cap. The archived outer exception reads:

```text
J01-dblp-extract failed for run run:5b0185f0a6555ba69c78f3a250db64b9; see the job log
```

Preserve the failing JUnit XML and console log on recurrence and capture the
underlying LocalJobRunner exception before restarting repair.
Earlier occurrences and the prior denied diagnostic remain linked in the
[J01/J04 closeout](run-log-codex-j01-j04-closeout.md) and
[J02 closeout](run-log-codex-j02-closeout.md#p04-b15-reviewer-command-denial).
This checkpoint used local execution. EMR evidence awaits later approval and a run.

[review]: ../phase-05/review-joint-codex-report.md
[gate]: ../phase-05/gate-packet-codex.md
[status]: ../../../STATUS.md#track-1
[domain]: ../inbox/20261123T160522Z-domain-engineer-P04-T8+T9.md
[receipt]: ../inbox/20261123T161122Z-hadoop-engineer-P04-T10+T7.md
[locale]: ../inbox/20261123T162158Z-hadoop-engineer-P04-T10+T7-locale.md
[stages]: ../inbox/20261123T153235Z-hadoop-engineer-P04-T10-validation.md
[diagnostic]: ../inbox/20261123T162409Z-hadoop-engineer-P04-B11.md
