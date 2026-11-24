# P10-T3 repair validation

This note supersedes the persistence and graph circuit details in the initial
[validation companion](./20261123T164300Z-service-engineer-P10-T3-validation.md).
The route table and public status mapping stay applicable.

The archive stages the immutable query snapshot and evidence candidates before
`QueryService` records its terminal outcome.
The durable `SUCCEEDED` transition makes the complete snapshot readable.
Ownership and publication checks use the same strongly consistent query-session load.
Unknown, foreign, pending and failed query artifacts return 404.

Each owner and evidence ID has one conditional directory.
The directory holds at most 16 unresolved query IDs.
A read or subsequent staging operation promotes a successful candidate with compare
and swap, and discards failed candidates.
Once promoted, the canonical direct view stays fixed.
A query's own bundle retains its evidence version and retrieval score.
Both initial and replacement writes retry once after an ambiguous timeout.
Four attempts bound directory conflicts.
Candidate resolution and archive operations run under the archive deadline.
Failed snapshots can remain staged in storage, where routes cannot read them.

The shared circuit gives graph and query separate state and settings.
Graph defaults open after three dependency failures, with a single probe after 30 seconds.
Downstream errors, timeouts, unavailability and invalid returned graph data count.
Invalid incoming filters and cursors never reach the circuit or dependency.
The graph dependency receives a deadline and operates behind a bounded worker pool.

The evidence projection accepts validated absolute `graph://` source pointers.
It only displays the pointer.
Explain retains the executed `graphLimit` and canonical window controls.
It emits numeric stage latency and aggregate counters.
Counter accumulation uses bounded `Long` arithmetic before exact JSON conversion.

Regression cases exercise publication failure after the first candidate write,
concurrent completion after a prior pending candidate, retrieval of a graph source URI,
typed plan projection and graph circuit recovery.
No live AWS service was used.
