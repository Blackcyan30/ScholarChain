package scholarchain.storage.dynamodb

import scala.jdk.CollectionConverters.*

import software.amazon.awssdk.services.dynamodb.DynamoDbClient
import software.amazon.awssdk.services.dynamodb.model.{
  AttributeValue,
  ConditionalCheckFailedException,
  GetItemRequest,
  PutItemRequest
}

/** The supplied client owns credentials, endpoints, retry policy and lifecycle. */
final class AwsDynamoPort(client: DynamoDbClient, tableNames: Map[Table, String])
    extends DynamoPort:
  require(client != null, "client required")
  require(
    Table.values.forall(t => tableNames.get(t).exists(_.trim.nonEmpty)),
    "table names required"
  )
  require(tableNames.values.toSet.size == Table.values.length, "table names must be distinct")

  private def string(value: String): AttributeValue = AttributeValue.builder().s(value).build()
  private def number(value: Long): AttributeValue =
    AttributeValue.builder().n(value.toString).build()
  private def key(key: TableKey): java.util.Map[String, AttributeValue] =
    Map("pk" -> string(key.partition), "sk" -> string(key.sort)).asJava

  private def attributes(item: StoredItem): java.util.Map[String, AttributeValue] =
    val base = Map(
      "pk" -> string(item.key.partition),
      "sk" -> string(item.key.sort),
      "payload" -> string(item.payload),
      "revision" -> number(item.revision)
    )
    (base ++ item.expiresAt.map(v => "expiresAt" -> number(v))).asJava

  override def get(itemKey: TableKey): Option[StoredItem] =
    val request = GetItemRequest
      .builder()
      .tableName(tableNames(itemKey.table))
      .key(key(itemKey))
      .consistentRead(true)
      .build()
    val item = client.getItem(request).item()
    if item == null || item.isEmpty then None
    else
      val payload = Option(item.get("payload"))
        .flatMap(v => Option(v.s()))
        .getOrElse(throw new IllegalStateException("missing payload"))
      val revision = Option(item.get("revision"))
        .flatMap(v => Option(v.n()))
        .getOrElse(throw new IllegalStateException("missing revision"))
        .toLong
      val expiry = Option(item.get("expiresAt")).map(v =>
        Option(v.n()).getOrElse(throw new IllegalStateException("invalid expiry")).toLong
      )
      Some(StoredItem(itemKey, payload, revision, expiry))

  private def put(
      item: StoredItem,
      expression: String,
      values: Map[String, AttributeValue]
  ): Boolean =
    val builder = PutItemRequest
      .builder()
      .tableName(tableNames(item.key.table))
      .item(attributes(item))
      .conditionExpression(expression)
      .expressionAttributeNames(Map("#pk" -> "pk", "#revision" -> "revision").asJava)
    val names = if values.isEmpty then Map("#pk" -> "pk") else Map("#revision" -> "revision")
    builder.expressionAttributeNames(names.asJava)
    if values.nonEmpty then builder.expressionAttributeValues(values.asJava)
    try
      client.putItem(builder.build())
      true
    catch case _: ConditionalCheckFailedException => false

  override def putIfAbsent(item: StoredItem): Boolean =
    put(item, "attribute_not_exists(#pk)", Map.empty)

  override def putIfRevision(item: StoredItem, expected: Long): Boolean =
    put(item, "#revision = :expected", Map(":expected" -> number(expected)))
