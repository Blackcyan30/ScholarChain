package scholarchain.services.query

import java.time.Instant
import scholarchain.core.wire.StrictJson.write
import scholarchain.services.http.Caller
import scholarchain.storage.dynamodb.{StoredItem, TableKey}

private[services] object CompletedQueryFixture:
  def session(caller: Caller, queryId: String): StoredItem =
    val now = Instant.parse("2026-01-01T00:00:00Z")
    val payload = write(
      QuerySession(
        queryId = queryId,
        scope = QuerySessions.scope(caller).toOption.get,
        digest = "fixture-digest",
        mode = QueryMode.Synchronous,
        retrieval = QueryRetrieval(QueryRetrievalMode.GraphOnly, 10, 5, 2),
        submissionToken = "fixture-submission",
        requestId = "fixture-request",
        traceId = "fixture-trace",
        createdAt = now,
        updatedAt = now,
        deadline = now.plusSeconds(10),
        state = JobState.SUCCEEDED,
        result = Some(ujson.Obj("queryId" -> queryId))
      )
    )
    StoredItem(TableKey.querySession(queryId, "service-query-v1"), payload, 2L, None)
