# Group 2 (counters view): graph size and integrity, live 100k

Data class: **LIVE 100k counters** (run p15-hadoop-100k-2 and p15-spark-100k-2).

Record-level checks (duplicates, orphans, edge support, known-result cases, provenance audit) are TODO(live): g2 raw inputs, graph-export of the integrated run, not committed for these runs.

| Measure | Value | Source | Status |
| --- | --- | --- | --- |
| hadoop J01 INPUT_RECORDS | 132631 | experiments/p15-hadoop-100k-2/raw/s3-curated/stages/J01-dblp-extract/_counters.json | runner-accepted (status SUCCEEDED) |
| hadoop J01 ACCEPTED_RECORDS | 101999 | experiments/p15-hadoop-100k-2/raw/s3-curated/stages/J01-dblp-extract/_counters.json | runner-accepted (status SUCCEEDED) |
| hadoop J01 REJECTED_RECORDS | 30632 | experiments/p15-hadoop-100k-2/raw/s3-curated/stages/J01-dblp-extract/_counters.json | runner-accepted (status SUCCEEDED) |
| hadoop J01 WORKS_WRITTEN | 101999 | experiments/p15-hadoop-100k-2/raw/s3-curated/stages/J01-dblp-extract/_counters.json | runner-accepted (status SUCCEEDED) |
| hadoop J01 MENTIONS_WRITTEN | 301597 | experiments/p15-hadoop-100k-2/raw/s3-curated/stages/J01-dblp-extract/_counters.json | runner-accepted (status SUCCEEDED) |
| hadoop J07 TEAMS_WRITTEN | 90105 | experiments/p15-hadoop-100k-2/raw/s3-curated/stages/J07-publication-team/_counters.json | runner-accepted (status SUCCEEDED) |
| hadoop J08 EMITTED_PAIRS | 609304 | experiments/p15-hadoop-100k-2/raw/s3-curated/stages/J08-coauthor-pair-expansion/_counters.json | runner-accepted (status SUCCEEDED) |
| hadoop J09 FIELD_DROPS | 0 | experiments/p15-hadoop-100k-2/raw/s3-curated/j09/_counters.json | runner-accepted (status SUCCEEDED) |
| spark works | 100046 | experiments/p15-spark-100k-2/raw/s3-graph/_counters.json | S3 readback by experiment-engineer, not runner-accepted (runner result: status FAILED, pipelineStatus VALIDATION_FAILED) |
| spark authorship | 297590 | experiments/p15-spark-100k-2/raw/s3-graph/_counters.json | S3 readback by experiment-engineer, not runner-accepted (runner result: status FAILED, pipelineStatus VALIDATION_FAILED) |
| spark nodes | 695412 | experiments/p15-spark-100k-2/raw/s3-graph/_counters.json | S3 readback by experiment-engineer, not runner-accepted (runner result: status FAILED, pipelineStatus VALIDATION_FAILED) |
| spark edges | 1002991 | experiments/p15-spark-100k-2/raw/s3-graph/_counters.json | S3 readback by experiment-engineer, not runner-accepted (runner result: status FAILED, pipelineStatus VALIDATION_FAILED) |
| spark coauthor-edges | 605361 | experiments/p15-spark-100k-2/raw/s3-graph/_counters.json | S3 readback by experiment-engineer, not runner-accepted (runner result: status FAILED, pipelineStatus VALIDATION_FAILED) |
| spark components | 297590 | experiments/p15-spark-100k-2/raw/s3-graph/_counters.json | S3 readback by experiment-engineer, not runner-accepted (runner result: status FAILED, pipelineStatus VALIDATION_FAILED) |
| spark largest-component-size | 62 | experiments/p15-spark-100k-2/raw/s3-graph/_counters.json | S3 readback by experiment-engineer, not runner-accepted (runner result: status FAILED, pipelineStatus VALIDATION_FAILED) |
| spark singleton-researchers | 18145 | experiments/p15-spark-100k-2/raw/s3-graph/_counters.json | S3 readback by experiment-engineer, not runner-accepted (runner result: status FAILED, pipelineStatus VALIDATION_FAILED) |
| spark k-core | 297590 | experiments/p15-spark-100k-2/raw/s3-graph/_counters.json | S3 readback by experiment-engineer, not runner-accepted (runner result: status FAILED, pipelineStatus VALIDATION_FAILED) |
| spark path-evidence | 209408 | experiments/p15-spark-100k-2/raw/s3-graph/_counters.json | S3 readback by experiment-engineer, not runner-accepted (runner result: status FAILED, pipelineStatus VALIDATION_FAILED) |
| spark integrity-violations | 0 | experiments/p15-spark-100k-2/raw/s3-graph/_counters.json | S3 readback by experiment-engineer, not runner-accepted (runner result: status FAILED, pipelineStatus VALIDATION_FAILED) |
| spark semantic-documents | 10500 | experiments/p15-spark-100k-2/raw/s3-graph/_counters.json | S3 readback by experiment-engineer, not runner-accepted (runner result: status FAILED, pipelineStatus VALIDATION_FAILED) |
| spark vector-documents-kept | 10500 | experiments/p15-spark-100k-2/raw/s3-graph/_counters.json | S3 readback by experiment-engineer, not runner-accepted (runner result: status FAILED, pipelineStatus VALIDATION_FAILED) |
| spark vector-documents-total | 734551 | experiments/p15-spark-100k-2/raw/s3-graph/_counters.json | S3 readback by experiment-engineer, not runner-accepted (runner result: status FAILED, pipelineStatus VALIDATION_FAILED) |
| check: hadoop J01 MENTIONS_WRITTEN = J07 AUTHORSHIP_WRITTEN | 301597 vs 301597: match | counters named in the row | cross-stage equality, no estimate |
| check: hadoop J07 TEAMS_WRITTEN = J08 INPUT_RECORDS | 90105 vs 90105: match | counters named in the row | cross-stage equality, no estimate |
| check: hadoop J01 MENTIONS_WRITTEN = spark hadoop-authorship | 301597 vs 301597: match | counters named in the row | cross-stage equality, no estimate |
| check: hadoop J08 EMITTED_PAIRS = spark hadoop-pair-candidates | 609304 vs 609304: match | counters named in the row | cross-stage equality, no estimate |
| check: hadoop J07 TEAMS_WRITTEN = spark hadoop-teams | 90105 vs 90105: match | counters named in the row | cross-stage equality, no estimate |
| runner status p15-hadoop-100k-2 | SUCCEEDED / SUCCEEDED | experiments/p15-hadoop-100k-2/raw/runner/result.json |  |
| runner status p15-spark-100k-2 | FAILED / VALIDATION_FAILED | experiments/p15-spark-100k-2/raw/runner/result.json | S3 readback by experiment-engineer, not runner-accepted (runner result: status FAILED, pipelineStatus VALIDATION_FAILED) |
