package dev.mongocamp.driver.mongodb.sql

import com.mongodb.client.cursor.TimeoutMode
import com.mongodb.client.model.DropIndexOptions
import dev.mongocamp.driver.mongodb._
import dev.mongocamp.driver.mongodb.database.DatabaseProvider
import dev.mongocamp.driver.mongodb.database.DatabaseProvider.CollectionSeparator
import dev.mongocamp.driver.mongodb.exception.SqlCommandNotSupportedException
import dev.mongocamp.driver.mongodb.sql.SQLCommandType.SQLCommandType
import dev.mongocamp.driver.mongodb.utils.RegexEscape
import java.sql.SQLException
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.OffsetDateTime
import java.time.ZoneId
import java.util.concurrent.TimeUnit
import java.util.Date
import net.sf.jsqlparser.expression.operators.arithmetic.Addition
import net.sf.jsqlparser.expression.operators.arithmetic.Concat
import net.sf.jsqlparser.expression.operators.arithmetic.Division
import net.sf.jsqlparser.expression.operators.arithmetic.Modulo
import net.sf.jsqlparser.expression.operators.arithmetic.Multiplication
import net.sf.jsqlparser.expression.operators.arithmetic.Subtraction
import net.sf.jsqlparser.expression.operators.conditional.AndExpression
import net.sf.jsqlparser.expression.operators.conditional.OrExpression
import net.sf.jsqlparser.expression.operators.relational._
import net.sf.jsqlparser.expression.ArrayConstructor
import net.sf.jsqlparser.expression.Expression
import net.sf.jsqlparser.expression.LongValue
import net.sf.jsqlparser.expression.DoubleValue
import net.sf.jsqlparser.expression.StringValue
import net.sf.jsqlparser.expression.BooleanValue
import net.sf.jsqlparser.expression.DateValue
import net.sf.jsqlparser.expression.TimeValue
import net.sf.jsqlparser.expression.TimestampValue
import net.sf.jsqlparser.expression.DateTimeLiteralExpression
import net.sf.jsqlparser.expression.NullValue
import net.sf.jsqlparser.expression.TimeKeyExpression
import net.sf.jsqlparser.expression.JdbcNamedParameter
import net.sf.jsqlparser.expression.BinaryExpression
import net.sf.jsqlparser.expression.NotExpression
import net.sf.jsqlparser.expression.SignedExpression
import net.sf.jsqlparser.expression.TrimFunction
import net.sf.jsqlparser.schema.Column
import net.sf.jsqlparser.schema.Table
import net.sf.jsqlparser.statement.alter.Alter
import net.sf.jsqlparser.statement.create.index.CreateIndex
import net.sf.jsqlparser.statement.create.table.CreateTable
import net.sf.jsqlparser.statement.delete.Delete
import net.sf.jsqlparser.statement.drop.Drop
import net.sf.jsqlparser.statement.execute.Execute
import net.sf.jsqlparser.statement.insert.Insert
import net.sf.jsqlparser.statement.select.FromItem
import net.sf.jsqlparser.statement.select.PlainSelect
import net.sf.jsqlparser.statement.select.Select
import net.sf.jsqlparser.statement.select.SelectItem
import net.sf.jsqlparser.statement.show.ShowTablesStatement
import net.sf.jsqlparser.statement.truncate.Truncate
import net.sf.jsqlparser.statement.update.Update
import net.sf.jsqlparser.statement.ShowStatement
import net.sf.jsqlparser.statement.Statement
import org.bson.conversions.Bson
import org.mongodb.scala.model.IndexOptions
import org.mongodb.scala.model.Sorts.ascending
import org.mongodb.scala.Document
import org.mongodb.scala.MongoCollection
import org.mongodb.scala.Observable
import org.mongodb.scala.SingleObservable
import scala.collection.immutable.ListMap
import scala.collection.mutable
import scala.collection.mutable.ArrayBuffer
import scala.concurrent.duration.Duration
import scala.jdk.CollectionConverters._
import scala.util.Try

private[sql] object ConcatText {

  // a stored value that has to be evaluated by the server: the update pipeline expression of a CONCAT over columns
  private[sql] case class PipelineExpression(expression: Any)

  private[sql] sealed trait ConcatPiece
  private[sql] case class TextPiece(text: Option[String]) extends ConcatPiece
  private[sql] case class ExpressionPiece(expression: Any) extends ConcatPiece

}

private[sql] trait ConcatText {
  self: MongoSqlQueryHolder =>
  import ConcatText._

  // the value of an INSERT or UPDATE SET: `||` and CONCAT(...) of literals are the concatenated text (3.3.7 stored the document {"$concat": [...]}),
  // in an UPDATE SET a column is allowed too (PipelineExpression)
  private[sql] def convertStoredValue(expression: Expression, columnsAllowed: Boolean): Any = expression match {
    case _: Concat | _: net.sf.jsqlparser.expression.Function if isConcat(expression) =>
      concatPiece(expression, columnsAllowed) match {
        case TextPiece(text)         => text.orNull
        case ExpressionPiece(result) => PipelineExpression(result)
      }
    case p: ParenthesedExpressionList[?] if p.size == 1 => convertStoredValue(p.get(0).asInstanceOf[Expression], columnsAllowed)
    case other => convertValue(other)
  }

  private[sql] def isConcat(expression: Expression): Boolean = expression match {
    case _: Concat                                  => true
    case f: net.sf.jsqlparser.expression.Function => f.getName != null && f.getName.equalsIgnoreCase("concat")
    case _                                          => false
  }

  private[sql] def concatReject(message: String): Nothing = throw new InvalidStatementException(message)

  private[sql] def numberText(expression: Expression): Option[String] = expression match {
    case e: LongValue   => Some(e.getStringValue)
    case e: DoubleValue => Some(e.toString)
    case _                                           => None
  }

  // a text piece is a literal (a NULL argument gives NULL, SQL standard and MySQL; PostgreSQL's CONCAT would skip it), anything else needs the server
  private[sql] def concatPiece(expression: Expression, columnsAllowed: Boolean): ConcatPiece = {
    val allowed = if (columnsAllowed) "literals and columns" else "literals"
    expression match {
    case e: Concat =>
      combinePieces(List(e.getLeftExpression, e.getRightExpression).map(part => concatPiece(part, columnsAllowed)))
    case f: net.sf.jsqlparser.expression.Function if isConcat(f) =>
      val arguments: List[Expression] = Option(f.getParameters).map(_.asScala.toList.map(_.asInstanceOf[Expression])).getOrElse(List.empty)
      if (arguments.isEmpty || arguments.contains(null)) {
        concatReject("CONCAT needs at least one argument")
      }
      combinePieces(arguments.map(part => concatPiece(part, columnsAllowed)))
    case p: ParenthesedExpressionList[?] if p.size == 1 =>
      concatPiece(p.get(0).asInstanceOf[Expression], columnsAllowed)
    case c: net.sf.jsqlparser.schema.Column =>
      if (!columnsAllowed) {
        concatReject("CONCAT and || are only supported for literals here; columns are only allowed in UPDATE ... SET")
      }
      // a numeric part is no array index in an aggregation expression
      val columnPath = updateColumnPath(c)
      if (columnPath.split('.').drop(1).exists(part => part.nonEmpty && part.forall(ch => ch >= '0' && ch <= '9'))) {
        concatReject("an array index is not supported in a column of CONCAT")
      }
      // an array or document is JSON text, a binary field an error of the server (the update is not atomic), a missing or null field is null
      ExpressionPiece(textOf("$" + columnPath))
    case e: SignedExpression =>
      numberText(unwrapSingle(e.getExpression)) match {
        case Some(text) if e.getSign == '-' => TextPiece(Some("-" + text))
        case Some(text) if e.getSign == '+' => TextPiece(Some(text))
        case _                              => concatReject("a sign in CONCAT or || is only supported for number literals")
      }
    case e: LongValue    => TextPiece(Some(e.getStringValue))
    case e: DoubleValue  => TextPiece(Some(e.toString))
    case e: StringValue  => TextPiece(Some(e.getNotExcapedValue))
    case e: BooleanValue => TextPiece(Some(e.getValue.toString))
    case _: NullValue    => TextPiece(None)
    case _: net.sf.jsqlparser.expression.JdbcParameter =>
      concatReject("CONCAT and || got an unbound parameter (?)")
    case p: JdbcNamedParameter if scalarParameter(p.getName).isDefined =>
      TextPiece(Some(scalarParameterText(scalarParameter(p.getName).get)))
    case p: JdbcNamedParameter =>
      concatReject(s"CONCAT and || are only supported for $allowed, not for ${parameterKind(p.getName)}")
    case _: ArrayConstructor =>
      concatReject(s"CONCAT and || are only supported for $allowed, not for document or array parameters")
    case _: DateValue | _: TimeValue | _: TimestampValue |
        _: DateTimeLiteralExpression | _: TimeKeyExpression =>
      concatReject("CONCAT and || are not supported for date and time values")
    case _ =>
      concatReject(s"CONCAT and || are only supported for string, number and boolean $allowed")
    }
  }

  private[sql] def combinePieces(pieces: List[ConcatPiece]): ConcatPiece = {
    val texts = pieces.collect { case TextPiece(text) => text }
    if (texts.size == pieces.size) {
      if (texts.contains(None)) TextPiece(None) else TextPiece(Some(texts.flatten.mkString))
    }
    else {
      ExpressionPiece(Map("$concat" -> pieces.map {
        case TextPiece(None)                               => null
        case TextPiece(Some(text)) if text.startsWith("$") => Map("$literal" -> text)
        case TextPiece(Some(text))                         => text
        case ExpressionPiece(result)                       => result
      }))
    }
  }

  // The text of a value for CONCAT, generated by the driver so that it is the same on every server version (the $convert of an array or a
  // document to a string is an error before MongoDB 8.3 and JSON text since 8.3). NULL, missing or undefined is NULL, a scalar its $toString, an
  // array `[1,"a"]` and a document `{"k":1}` JSON text without spaces; inside of them strings, dates and ObjectIds are quoted, NaN and Infinity
  // are quoted strings, undefined is null. Strings and keys are escaped as in JSON (\\, \", \b \f \n \r \t, other control characters as \u00xx,
  // `/` stays); MongoDB 9.0 leaves a key unescaped, which is no valid JSON, we deliberately write valid JSON. Every other type (binary, regex,
  // timestamp, ...) and a nesting deeper than textMaxDepth is an error of the server. The expression is linear in the depth: a level turns an
  // array into [{k: null, v}] and a document into [{k, v}], so one $map calls the next level once.
  // A constant input is safe: the optimizer of MongoDB 5.0 and newer would fold the error branch of a constant and fail the pipeline, but the $$ROOT part
  // of failWith keeps it from folding, so it must stay. constantText is only a shortcut.
  // BSON depth budget: one level of nesting needs 14 nested documents and arrays, so textMaxDepth = 8 takes about 120 of the 200 levels that
  // MongoDB allows for a pipeline (the statement around it comes on top). Do not increase it.
  private[sql] val textMaxDepth = 8

  private[sql] val textEscapes: List[List[String]] = {
    val short = List("\\" -> "\\\\", "\"" -> "\\\"", "\b" -> "\\b", "\f" -> "\\f", "\n" -> "\\n", "\r" -> "\\r", "\t" -> "\\t")
    val other = (0 to 31).filterNot(Set(8, 9, 10, 12, 13)).map(c => c.toChar.toString -> ("\\" + "u" + "%04x".format(c)))
    (short ++ other).map { case (find, by) => List(find, by) }
  }

  // a shortcut: the text of a null, boolean, int or long constant in Scala, None for everything else (a double is converted by the server, its text differs from Java)
  private[sql] def constantText(value: Any): Option[Option[String]] = value match {
    case null       => Some(None)
    case b: Boolean => Some(Some(b.toString))
    case i: Int     => Some(Some(i.toString))
    case l: Long    => Some(Some(l.toString))
    case _ => None
  }

  private[sql] def textOf(input: Any): Any = {
    val typeOfV: Any = Map("$type" -> "$$v")
    def typeIn(types: String*): Any = Map("$in" -> List(typeOfV, types.toList))
    def toText: Any = Map("$toString" -> "$$v")
    // fails on every version: $toInt of a text that is no number; the part of $$ROOT keeps the optimizer from folding it
    def failWith(message: Any): Any =
      Map("$toInt" -> Map("$concat" -> List(message, Map("$substrCP" -> List(Map("$type" -> "$$ROOT"), 0, 0)))))
    def fail: Any      = failWith(Map("$concat" -> List("CONCAT does not support the type ", typeOfV)))
    def tooDeep: Any   = failWith(s"CONCAT supports at most $textMaxDepth levels of nesting")
    def quote(text: Any): Any = Map("$concat" -> List("\"", text, "\""))
    def quoteEscaped(text: Any): Any =
      quote(
        Map(
          "$reduce" -> Map(
            "input"        -> textEscapes,
            "initialValue" -> text,
            "in" -> Map(
              "$replaceAll" -> Map(
                "input"       -> "$$value",
                "find"        -> Map("$arrayElemAt" -> List("$$this", 0)),
                "replacement" -> Map("$arrayElemAt" -> List("$$this", 1))
              )
            )
          )
        )
      )
    def withValue(value: Any, body: Any): Any = Map("$let" -> Map("vars" -> Map("v" -> value), "in" -> body))
    def switchOf(branches: List[(Any, Any)]): Any =
      Map("$switch" -> Map("branches" -> branches.map { case (condition, result) => Map("case" -> condition, "then" -> result) }, "default" -> fail))
    // a number inside of a container: NaN and Infinity are quoted
    def number: Any =
      Map("$cond" -> List(Map("$in" -> List(toText, List("NaN", "Infinity", "-Infinity"))), quote(toText), toText))
    // an array or a document, the variable v holds it, `depth` levels of containers are left
    def container(depth: Int): Any =
      if (depth == 0) tooDeep
      else {
        val isArray: Any = Map("$isArray" -> "$$v")
        val items: Any = Map(
          "$cond" -> List(
            isArray,
            Map("$map" -> Map("input" -> "$$v", "as" -> "e", "in" -> Map("k" -> null, "v" -> "$$e"))),
            Map("$objectToArray" -> "$$v")
          )
        )
        val parts: Any = Map(
          "$map" -> Map(
            "input" -> items,
            "as" -> "i",
            "in" -> Map(
              "$concat" -> List(
                Map("$cond" -> List(Map("$eq" -> List("$$i.k", null)), "", Map("$concat" -> List(quoteEscaped("$$i.k"), ":")))),
                element("$$i.v", depth - 1)
              )
            )
          )
        )
        val joined: Any = Map(
          "$reduce" -> Map(
            "input" -> parts,
            "initialValue" -> "",
            "in" -> Map("$concat" -> List("$$value", Map("$cond" -> List(Map("$eq" -> List("$$value", "")), "", ",")), "$$this"))
          )
        )
        Map("$concat" -> List(Map("$cond" -> List(isArray, "[", "{")), joined, Map("$cond" -> List(isArray, "]", "}"))))
      }
    // a value inside of an array or a document
    def element(value: Any, depth: Int): Any =
      withValue(
        value,
        switchOf(
          List(
            typeIn("null", "missing", "undefined")  -> "null",
            typeIn("int", "long", "double", "decimal") -> number,
            typeIn("bool")                          -> toText,
            typeIn("string")                        -> quoteEscaped("$$v"),
            typeIn("date", "objectId")              -> quote(toText),
            typeIn("array", "object")               -> container(depth)
          )
        )
      )
    withValue(
      input,
      switchOf(
        List(
          typeIn("null", "missing", "undefined")                                -> null,
          typeIn("string")                                                      -> "$$v",
          typeIn("int", "long", "double", "decimal", "bool", "date", "objectId") -> toText,
          typeIn("array", "object")                                             -> container(textMaxDepth)
        )
      )
    )
  }
}
