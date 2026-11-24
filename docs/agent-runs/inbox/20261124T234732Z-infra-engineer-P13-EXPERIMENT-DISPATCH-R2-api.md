# Experiment dispatch R2 API amendment

This revises R1's fresh-success proof.
Manifest files and command flags are unchanged.

The approved workflow must assign the cluster identifier from the creation API's
result exactly once.
Its cluster description, job step, and termination tasks must use that identifier.
A window additionally binds the run and launch cutoff, reads the exact scoped SSM
version pointer, and rejects anything other than the matching numeric execution.
The checks recognize the tracked rendered routes and do not discover other clusters
or parameters.

An exclusive local evidence directory still blocks same-checkout duplicate attempts.
For each admitted attempt, the adapter also sends its own unsampled X-Ray trace header
as the optional StartExecution field.
The canonical execution input stays `{"runId":"..."}`.
For Standard workflows, an identical name and input can return an existing start
response.
The response alone cannot identify which caller created the execution.
[AWS StartExecution][start].

The adapter records `attemptTraceHeader` and the bounded `pipelineTraceHeader` observed
from DescribeExecution.
Only exact equality, verified fresh execution times, and ordinary successful result
readback permit a fresh success.
A terminal result with missing or differing attribution is
`UNATTRIBUTED_EXECUTION` and retains its actual timestamps and evidence.
Existing or ambiguous submission statuses retain their earlier conservative meaning.
[AWS DescribeExecution][describe].

The managed response behavior with the course workflow's unchanged tracing settings is
unverified.
There is no new X-Ray configuration or sampling.
The offline protocol fixture gives both isolated launchers the same response and
observed trace value, but only the caller that supplied that trace gets fresh success.

[start]:
https://docs.aws.amazon.com/step-functions/latest/apireference/API_StartExecution.html
[describe]:
https://docs.aws.amazon.com/step-functions/latest/apireference/API_DescribeExecution.html
