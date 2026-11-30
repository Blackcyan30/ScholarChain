# Phase 15 recording window

Owner of this record: documentation-engineer (work order P17-T-DEMO, 2026-11-29).
Source: the human's chat request of 2026-11-29, recorded verbatim in
[C14 section 10][decision].
The orchestrator and every later Phase 15 run sheet follow this schedule.
The script for the window is [docs/demo-script.md Part B][script].
All times are Monday 2026-11-30, CST (UTC-6), unless a UTC time is given.

## The window

- Length: 45 minutes, of which 35 are the Part B items and 10 are slack.
- Start: right after the last Phase 15 experiment ends and its raw files are sealed.
  Under Plan A the last live experiment is F, after D and E
  ([cut list][cuts], section 3 and rank 4).
- End: when the human types "recording done" in the chat.
- Teardown: the signed Phase 15 teardown starts only after that explicit "recording
  done".
  No agent starts the retirement plan apply before it, even if the window runs long.
  The archive of the last experiment's evidence may run during the window, because it
  needs no human and changes no live resource the demo uses.
- Demo queries run after D and E, so they never enter experiment raw data.

## Protection by the Plan A fallbacks

The fallback times come from the cut list's recommendation and the human's
"Phase 15: Plan A" ([C14 section 8][plan-a]).

| Check time | Condition | Action |
| --- | --- | --- |
| Mon 15:00 | integrated Spark stage not done | switch to Plan C (Spark-only burst) |
| Mon 17:00 | integrated Spark stage still not done | switch to Plan B (cut B entirely) |
| end of D | D end + E 30 min + F 30 min is after 21:00 | cut F live first (rank 9) |
| end of D | D end + E 30 min is after 21:00 | cut E live as well (rank 10) |
| Mon 21:00 | latest window start | start recording with whatever has finished |

- Cut order if the window is at risk: experiment B first (through the 15:00 and 17:00
  switches), then F live (cut list rank 9, replaced by the offline retry and
  dead-letter tests), then E live (rank 10).
- Never cut: D and the integrated run (cut list ranks 11 to 13, "Do not cut").
  Items 11 to 16 need only the integrated run's Neptune load and vectors.
- E and F durations are the manifest windows, 30 minutes each ([cut list][cuts],
  ranks 9 and 10).

## Latest start

| Step | Duration | Basis |
| --- | --- | --- |
| Recording window | 45 min | the human's request |
| Archive and teardown | E: 45 min | archive 0.5 h (cut list rank 12), one sitting |
| Margin for one teardown retry | 30 min | E: no measured teardown duration exists |

- Latest window start: 23:00 minus 2 h = Mon 21:00 CST (2026-12-01T03:00:00Z).
- Hard ceiling with zero margin: 21:30 CST.
- So the last experiment must end by 21:00 CST, or the cut order above applies.
- "E:" marks an estimate; the teardown duration has no measurement in any report yet.

## Runtime stop time (open item for infra-engineer)

- ECS scales to zero at the signed `runtime_stop_at` (`infra/terraform/execution.md`,
  "Scale down is scheduled at the approved UTC `runtime_stop_at`").
- So the Phase 15 release plan must set `runtime_stop_at` no earlier than the planned
  window end plus 15 minutes, or the API goes down mid-recording.
- Suggested backstop: no later than Mon 22:00 CST (2026-12-01T04:00:00Z), which still
  leaves the teardown before 23:00.
- The same applies to any automatic retirement watcher time in the Phase 15 window.
- This is not decided here; the orchestrator routes it to infra-engineer for the Phase 15
  release plan and the human signs it.

## Cost of keeping the resources up

- Everything left up costs about $0.86 per hour ([offline handoff][handoff] lines 388 to
  392, cited by the [cut list][cuts] section 0 as [H] 392).
- That figure is the EMR pair and EBS $0.407, NAT $0.050, ALB $0.0405, four Fargate tasks
  $0.0395 and the Neptune writer up to $0.3216 per hour.
- 45 minutes at $0.86 per hour is about $0.65.
- If the EMR clusters have already terminated, the rest is about $0.45 per hour, so
  about $0.34 for the window (same source, less the $0.407 EMR line).
- Demo model calls: E: under $0.01 (basis: about five answers at the cut list's
  $0.36 per 1,000 Nova Lite answers, rank 3).
- The orchestrator counts this against the Phase 15 sign-off, per the $25 hard cap.

[decision]:
 ../human-decisions-2026-11-23.md#10-demo-video-setup-and-the-p15-b1-certificate-ruling-typed-in-chat-verbatim
[plan-a]:
 ../human-decisions-2026-11-23.md#8-replies-typed-in-chat-2026-11-29-evening-cst-verbatim
[script]: ../../demo-script.md#part-b-live-window-aws-up-45-minutes
[cuts]: ../inbox/20261130T022224Z-experiment-engineer-P15-T0-CUTS-list.md
[handoff]: ../phase-14/offline-handoff.md
