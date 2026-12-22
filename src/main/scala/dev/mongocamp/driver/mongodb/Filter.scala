package dev.mongocamp.driver.mongodb

import dev.mongocamp.driver.mongodb.bson.BsonConverter
import java.util.Date
import org.bson.conversions.Bson
import org.mongodb.scala.bson.collection.immutable.Document
import org.mongodb.scala.bson.BsonDocument
import org.mongodb.scala.bson.BsonNull
import org.mongodb.scala.model.Filters._

object Filter extends Filter {
  private val fieldNamePattern = "[A-Za-z_][A-Za-z0-9_]*(?:\\.[A-Za-z0-9_]+)*".r

  private[mongodb] val exprOperators: Map[String, String] = Map(
    "=="  -> "$eq",
    "===" -> "$eq",
    "eq"  -> "$eq",
    "!="  -> "$ne",
    "!==" -> "$ne",
    "ne"  -> "$ne",
    "<"   -> "$lt",
    "lt"  -> "$lt",
    "<="  -> "$lte",
    "lte" -> "$lte",
    ">"   -> "$gt",
    "gt"  -> "$gt",
    ">="  -> "$gte",
    "gte" -> "$gte"
  )

  private[mongodb] val jsOperators: Set[String] = Set("==", "===", "!=", "!==", "<", "<=", ">", ">=")

  private[mongodb] def validateFieldName(name: String): String = {
    if (name == null || !fieldNamePattern.pattern.matcher(name).matches())
      throw new IllegalArgumentException(s"Invalid field name: '$name'")
    name
  }
}

trait Filter {
  val DefaultBson: Bson = BsonDocument(Document())

  def valueFilter(key: String, value: Any): Bson =
    value match {
      case null          => equal(key, BsonNull())
      case list: List[_] =>
        in(key, list.map(BsonConverter.toBson)*)
      case set: Set[_] =>
        in(key, set.toSeq.map(BsonConverter.toBson)*)
      case _: Any =>
        equal(key, BsonConverter.toBson(value))
    }

  /** Compares two fields of the same document with `$expr`. Field names must match `[A-Za-z_][A-Za-z0-9_]*(\.[A-Za-z0-9_]+)*`, operators must be one of
    * `==, ===, !=, !==, <, <=, >, >=, eq, ne, lt, lte, gt, gte`; anything else throws an `IllegalArgumentException`.
    */
  def fieldComparisonFilter(firstFieldName: String, secondFieldName: String, operator: String): Bson = {
    val first  = Filter.validateFieldName(firstFieldName)
    val second = Filter.validateFieldName(secondFieldName)
    val op     = Filter.exprOperators.getOrElse(operator, throw new IllegalArgumentException(s"Unsupported comparison operator: '$operator'"))
    expr(BsonDocument(op -> org.mongodb.scala.bson.BsonArray("$" + first, "$" + second)))
  }

  @deprecated("Use fieldComparisonFilter, which builds a $expr filter instead of a JavaScript $where.", "4.0.0")
  def fieldComparisonFilterJs(firstFieldName: String, secondFieldName: String, operator: String): Bson = {
    val first  = Filter.validateFieldName(firstFieldName)
    val second = Filter.validateFieldName(secondFieldName)
    if (!Filter.jsOperators.contains(operator)) throw new IllegalArgumentException(s"Unsupported comparison operator: '$operator'")
    where("this.%s %s this.%s".format(first, operator, second))
  }

  def nullFilter(fieldName: String): Bson = equal(fieldName, value = null)

  def notNullFilter(fieldName: String): Bson = not(nullFilter(fieldName))

  def dateInRangeFilter(dateFieldKey: String, dateFrom: Date = null, dateUntil: Date = null): Bson =
    if (dateFrom != null && dateUntil != null)
      and(gte(dateFieldKey, dateFrom), lte(dateFieldKey, dateUntil))
    else if (dateUntil != null)
      lte(dateFieldKey, dateUntil)
    else if (dateFrom != null)
      gte(dateFieldKey, dateFrom)
    else
      Map()

}
