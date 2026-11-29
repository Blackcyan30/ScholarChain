package scholarchain.storage.vectors

import scholarchain.core.ids.{ExportHashFields, StableIds}
import scholarchain.core.model.{SemanticDocument, SourceType}

private[vectors] object VectorMetadata:
  def identitySelector(index: VectorIndex, entityId: String): Option[String] = index match
    case VectorIndex.Researcher                                        => Some("researcherId")
    case VectorIndex.Community                                         => Some("communityId")
    case VectorIndex.Paper                                             => Some("workId")
    case VectorIndex.TopicInstitution if StableIds.isTopicId(entityId) => Some("topicId")
    case VectorIndex.TopicInstitution                                  => Some("institutionId")
    case VectorIndex.Path                                              => None

  val selectors = Set(
    "researcherId",
    "communityId",
    "topicId",
    "institutionId",
    "workId",
    "venueId",
    "startResearcherId",
    "endResearcherId"
  )

  def selectorValid(name: String, value: String): Boolean =
    if value == null || !ExportHashFields.valid(value) then false
    else
      name match
        case "researcherId" | "communityId" | "startResearcherId" | "endResearcherId" =>
          StableIds.isResearcherId(value)
        case "topicId"       => StableIds.isTopicId(value)
        case "institutionId" => StableIds.isInstitutionId(value)
        case "workId"        => StableIds.isWorkId(value)
        case "venueId"       => StableIds.isVenueId(value)
        case _               => false

  def intValue(value: ujson.Value): Boolean = value match
    case ujson.Num(n) => n.isFinite && n.isWhole && n >= Int.MinValue && n <= Int.MaxValue
    case _            => false

  def validate(index: VectorIndex, hit: VectorMatch): Unit =
    require(hit != null && hit.key != null && hit.metadata != null, "missing hit")
    require(
      hit.distance != null && hit.distance.exists(java.lang.Float.isFinite),
      "missing or invalid distance"
    )
    validateContent(index, hit.key, hit.metadata)

  def validateContent(index: VectorIndex, key: String, metadata: Map[String, ujson.Value]): Unit =
    require(key != null && metadata != null, "missing vector metadata")
    val knownFields = selectors ++ Set(
      "documentId",
      "vectorSchemaVersion",
      "documentType",
      "entityId",
      "textHash",
      "sourcePointersHash",
      "embeddingModel",
      "textS3Uri",
      "runId",
      "source",
      "policyVersion",
      "promptVersion",
      "windowStartYear",
      "windowEndYear"
    )
    require(metadata.keySet.subsetOf(knownFields), "unsupported metadata")
    def string(name: String): String = metadata.get(name) match
      case Some(ujson.Str(v)) if v.trim.nonEmpty && ExportHashFields.valid(v) => v
      case _ => throw IllegalArgumentException(s"invalid $name")
    val documentId = string("documentId")
    val entityId = string("entityId")
    val hash = string("textHash")
    val model = string("embeddingModel")
    val pointer = string("textS3Uri")
    require(StableIds.isChunkId(documentId), "invalid document ID")
    require(string("documentType") == index.documentType.wire, "invalid document type")
    require(SemanticDocument.validEntity(index.documentType, entityId), "invalid entity ID")
    val runId = string("runId")
    require(StableIds.isRunId(runId), "invalid run ID")
    require(SourceType.values.exists(_.wire == string("source")), "invalid source")
    require(hash.matches("sha256:[0-9a-f]{64}"), "invalid hash")
    val uri = java.net.URI.create(pointer)
    require(
      uri.getScheme == "s3" && uri.getHost != null && uri.getPath != null &&
        uri.getPath.length > 1 && uri.getQuery == null && uri.getFragment == null &&
        uri.getUserInfo == null && uri.getPort == -1,
      "invalid text pointer"
    )
    val years = Vector("windowStartYear", "windowEndYear")
    require(years.forall(k => metadata.get(k).exists(intValue)), "invalid years")
    require(metadata("windowStartYear").num <= metadata("windowEndYear").num, "invalid window")
    metadata.get("vectorSchemaVersion") match
      case None =>
        require(!metadata.contains("sourcePointersHash"), "legacy metadata has unexpected hash")
        require(key == VectorKey.derive(documentId, hash, model, pointer), "legacy key mismatch")
      case Some(ujson.Str("2")) =>
        require(
          string("sourcePointersHash").matches("sha256:[0-9a-f]{64}"),
          "invalid source pointer hash"
        )
        val start = metadata("windowStartYear").num.toInt
        val end = metadata("windowEndYear").num.toInt
        val expected = if key.startsWith(VectorKey.RunScopedPrefix) then
          VectorKey.deriveForRun(documentId, hash, model, pointer, start, end, runId)
        else VectorKey.deriveCurrent(documentId, hash, model, pointer, start, end)
        require(key == expected, "key mismatch")
      case _ => throw IllegalArgumentException("unsupported vector schema version")
    require(
      metadata.keys.filter(selectors).forall(k => selectorValid(k, string(k))),
      "invalid selector"
    )
    identitySelector(index, entityId).foreach { selector =>
      require(
        !metadata.contains(selector) || string(selector) == entityId,
        "identity selector differs from entity ID"
      )
    }
    val versions = Vector("policyVersion", "promptVersion").filter(metadata.contains)
    require(
      versions.nonEmpty && versions.forall(k => string(k).nonEmpty),
      "missing policy or prompt"
    )

  def filterValid(index: VectorIndex, name: String, value: ujson.Value): Boolean =
    if name == "windowStartYear" || name == "windowEndYear" then intValue(value)
    else
      value match
        case ujson.Str(v) if name == "source"         => SourceType.values.exists(_.wire == v)
        case ujson.Str(v) if name == "documentType"   => v == index.documentType.wire
        case ujson.Str(v) if name == "runId"          => StableIds.isRunId(v)
        case ujson.Str(v) if name == "embeddingModel" =>
          v.trim.nonEmpty && ExportHashFields.valid(v)
        case ujson.Str(v) if name == "vectorSchemaVersion" => v == "2"
        case ujson.Str(v)                                  => selectorValid(name, v)
        case _                                             => false
