package scholarchain.rag.runtime

import scala.util.control.NonFatal

import scholarchain.rag.semantic.{
  EmbeddingModelVersion,
  ScoredSemanticContext,
  SemanticRetrieval,
  YearWindow
}
import scholarchain.storage.vectors.VectorIndex

/** The vector store validates selector names and values against the index and vector policy. */
final case class SemanticSelection(
    index: VectorIndex,
    embedding: Vector[Float],
    model: EmbeddingModelVersion,
    limit: Int,
    window: Option[YearWindow] = None,
    filters: Map[String, String] = Map.empty
)

type SemanticContextResult = ScoredSemanticContext

final class SemanticContextAgent(retrieval: SemanticRetrieval):
  def retrieve(selection: SemanticSelection): Either[QueryIssue, SemanticContextResult] =
    if selection.limit < 1 || selection.limit > QueryBounds.MaxVectorLimit ||
      selection.window.exists(window =>
        !QueryBounds.validYear(window.start) || !QueryBounds.validYear(window.end)
      ) || selection.filters.keySet.exists(SemanticContextAgent.reservedFields.contains)
    then Left(QueryIssue.InvalidRequest("invalid semantic selection"))
    else
      val scopeFilters = selection.window.toVector.flatMap { window =>
        Vector(
          "windowStartYear" -> ujson.Num(window.start),
          "windowEndYear" -> ujson.Num(window.end)
        )
      }
      val filters = selection.filters.map((key, value) => key -> ujson.Str(value)) ++ scopeFilters
      try
        Right(
          retrieval.retrieveScored(
            selection.index,
            selection.embedding,
            selection.limit,
            filters,
            selection.model
          )
        )
      catch
        case _: IllegalArgumentException =>
          Left(QueryIssue.InvalidRequest("invalid semantic filter or embedding"))
        case NonFatal(_) => Left(QueryIssue.Unavailable("semantic retrieval failed"))

object SemanticContextAgent:
  private val reservedFields = Set(
    "embeddingModel",
    "vectorSchemaVersion",
    "windowStartYear",
    "windowEndYear"
  )
