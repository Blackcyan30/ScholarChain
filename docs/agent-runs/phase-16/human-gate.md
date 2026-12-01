# Phase 16 human gate

Accepted commit: ef0d9f159c407487079f048a99242b3e36cb6153

Reviewed: the evaluation generators and tests, the offline replay tables, the live ingestion
table and slots, and docs/evaluation.md.
Accepted: the generators, the replay tables, and the ingestion and Spark results as labelled.
Not run today: experiments D and E, by my decision for lack of time; B and F stayed cut.
Not measured: cost per run; the signed limits are the ceiling (1.95 + 0.54 USD for ingestion).
Remaining risk: entity resolution and graph correctness on the 100k export stay TODO(live).
