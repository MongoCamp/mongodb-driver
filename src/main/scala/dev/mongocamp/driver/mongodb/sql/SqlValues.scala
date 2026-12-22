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

private[sql] trait SqlValues {
  self: MongoSqlQueryHolder =>
  import SqlNames._

  private[sql] def convertValue(expression: Expression): Any = {
    expression match {
      case e: LongValue   => e.getValue
      case e: DoubleValue => e.getValue
      case e: StringValue =>
        e.getNotExcapedValue
      case e: BooleanValue   => e.getValue
      case e: DateValue      => e.getValue
      case e: TimeValue      => e.getValue
      case e: TimestampValue => e.getValue
      case e: DateTimeLiteralExpression if e.getType != DateTimeLiteralExpression.DateTime.TIME =>
        dateTimeLiteralToDate(e.getValue.stripPrefix("'").stripSuffix("'"))
      case _: NullValue => null
      case e: Concat                                 => Map("$concat" -> List(convertValue(e.getLeftExpression), convertValue(e.getRightExpression)))
      case t: TimeKeyExpression =>
        // CURRENT_DATE is the start of the current day in the default time zone, like a DATE literal (dateTimeLiteralToDate)
        t.getStringValue.trim.toUpperCase(java.util.Locale.ROOT).stripSuffix("()").trim.replaceAll("\\s+", "_") match {
          case "CURRENT_TIMESTAMP" | "NOW" | "LOCALTIMESTAMP" => new Date()
          case "CURRENT_DATE"                                 => Date.from(LocalDate.now(ZoneId.systemDefault()).atStartOfDay(ZoneId.systemDefault()).toInstant)
          case other =>
            throw new SqlCommandNotSupportedException(s"$other is not supported, use CURRENT_TIMESTAMP, NOW() or CURRENT_DATE")
        }
      case f: net.sf.jsqlparser.expression.Function if isNowFunction(f) => new Date()
      case e: net.sf.jsqlparser.schema.Column =>
        // the parser splits a quoted "x.y" at the dot: the whole quoted text is the value, a bare b.c keeps the last part
        val raw    = e.getColumnName
        val full   = e.getFullyQualifiedName
        val quoted = full.nonEmpty && "\"`[".contains(full.head)
        val name   = if (quoted) unquoteParts(full) else unquoteName(raw)
        // a bare DEFAULT is the column default, which does not exist in MongoDB: it must not become the text "DEFAULT"
        if (name == raw && raw.equalsIgnoreCase("DEFAULT")) throw new SqlCommandNotSupportedException("DEFAULT is not supported, omit the column or use a value")
        // LOCALTIME is parsed as a column too and is no supported time key
        if (name == raw && raw.equalsIgnoreCase("LOCALTIME")) throw new SqlCommandNotSupportedException("LOCALTIME is not supported, use CURRENT_TIMESTAMP, NOW() or CURRENT_DATE")
        // a quoted value stays text, only a bare word is converted to a number or boolean
        // LOCALTIMESTAMP is parsed as a column and is the current time
        if (name == raw && raw.equalsIgnoreCase("LOCALTIMESTAMP")) new Date()
        else if (name != raw) name else Try(name.toInt).toOption.getOrElse(Try(name.toBoolean).toOption.getOrElse(name))
      case e: SignedExpression =>
        val inner = convertValue(unwrapSingle(e.getExpression))
        e.getSign match {
          case '+' => inner
          case '-' => negate(inner)
          case other => throw new IllegalArgumentException(s"not supported sign <$other>")
        }
      case e: ArrayConstructor =>
        if (containsPlaceholder(e)) {
          throw new StructuredParameterException("a document or array parameter is not supported as an element of an array literal, pass the whole array as one parameter")
        }
        e.toString
      case e: JdbcNamedParameter =>
        structuredParameters.getOrElse(e.getName, throw new StructuredParameterException(s"unknown parameter <:${e.getName}>"))
      case _ =>
        throw new IllegalArgumentException("not supported value type")
    }
  }

  // NOW() and CURRENT_TIMESTAMP() without a column or argument are the current time
  private def isNowFunction(f: net.sf.jsqlparser.expression.Function): Boolean =
    f.getName != null && {
      val noArgs = f.getParameters == null || f.getParameters.isEmpty
      f.getName.equalsIgnoreCase("now") && noArgs ||
      (f.getName.equalsIgnoreCase("current_timestamp") || f.getName.equalsIgnoreCase("localtimestamp")) && (noArgs || isPrecision(f))
    }

  // CURRENT_TIMESTAMP(3): one integer precision argument
  private def isPrecision(f: net.sf.jsqlparser.expression.Function): Boolean = {
    val params = f.getParameters
    params.size() == 1 && params.get(0).isInstanceOf[LongValue]
  }

  // the sign of a number literal (`-5`) is a SignedExpression around the number; a value that is no number keeps its old behaviour (the sign is ignored)
  private[sql] def negate(value: Any): Any = value match {
    case l: Long                  => -l
    case i: Int                   => -i
    case d: Double                => -d
    case d: java.math.BigDecimal  => d.negate()
    case d: scala.math.BigDecimal => -d
    case d: org.bson.BsonDouble   => new org.bson.BsonDouble(-d.getValue)
    case d: org.bson.BsonDecimal128 => new org.bson.BsonDecimal128(negateDecimal128(d.getValue))
    case _: org.bson.BsonDocument | _: org.bson.BsonArray =>
      throw new StructuredParameterException("a sign in front of a document or array parameter is not supported")
    case other => other
  }

  private[sql] def negateDecimal128(d: org.bson.types.Decimal128): org.bson.types.Decimal128 = {
    if (d.isNaN) d
    else if (d.isInfinite) { if (d.isNegative) org.bson.types.Decimal128.POSITIVE_INFINITY else org.bson.types.Decimal128.NEGATIVE_INFINITY }
    else {
      try new org.bson.types.Decimal128(d.bigDecimalValue().negate())
      catch {
        // a negative zero has no BigDecimal
        case _: ArithmeticException => org.bson.types.Decimal128.parse(d.toString.stripPrefix("-"))
      }
    }
  }

  // the kind of a bound parameter for messages: documents and arrays are structured, NaN, Infinity and decimals are scalar values bound as BSON
  private[sql] def parameterKind(name: String): String = structuredParameters.get(name) match {
    case Some(_: org.bson.BsonDocument) | Some(_: org.bson.BsonArray) | None => "a document or array parameter"
    case Some(_: org.bson.BsonBinary)                                        => "a byte array parameter"
    case Some(_: org.bson.BsonObjectId)                                      => "an ObjectId parameter"
    case _                                                                   => "a bound NaN, Infinity or decimal parameter"
  }

  // a document or array parameter inside an array literal (`[?, 2]`, `[[?], 2]`)
  private[sql] def containsPlaceholder(expression: Expression): Boolean = expression match {
    case _: JdbcNamedParameter => true
    case a: ArrayConstructor                                => a.getExpressions.asScala.exists(e => containsPlaceholder(e.asInstanceOf[Expression]))
    case _                                                  => false
  }

  // a placeholder of a document or array parameter in a clause that cannot take it (select list, GROUP BY, ORDER BY, JOIN) would become a field name
  private[sql] def rejectPlaceholders(clause: String, text: Option[String], scalarsAllowed: Boolean = false): Unit = {
    if (structuredParameters.nonEmpty) {
      text.foreach {
        t =>
          // quoted text and quoted names are no placeholders
          val unquoted = MongoSqlQueryHolder.QuotedTextPattern.replaceAllIn(t, "")
          structuredParameters.keys
            .filterNot(name => scalarsAllowed && scalarParameter(name).isDefined)
            .find(name => (":" + name + "(?![A-Za-z0-9_])").r.findFirstIn(unquoted).isDefined)
            .foreach {
            name => throw new StructuredParameterException(s"${parameterKind(name)} is not supported in $clause")
          }
      }
    }
  }

  // a bound double or decimal (NaN and the infinities included) is a scalar value; documents and arrays are not
  private[sql] def scalarParameter(name: String): Option[org.bson.BsonValue] = structuredParameters.get(name).filter {
    case _: org.bson.BsonDouble | _: org.bson.BsonDecimal128 => true
    case _                                                    => false
  }

  // the text of a double or decimal parameter as Java prints it (a decimal keeps its scale: 1.50)
  private[sql] def scalarParameterText(value: org.bson.BsonValue): String = value match {
    case d: org.bson.BsonDecimal128 => d.getValue.toString
    case d: org.bson.BsonDouble     => d.getValue.toString
    case other                      => other.toString
  }

  // LIMIT and OFFSET take a number: a document or array parameter is rejected with a clear message, a decimal or double is converted when it is an integer
  private[sql] def convertScalarValue(expression: Expression): Any = {
    expression match {
      case p: JdbcNamedParameter if scalarParameter(p.getName).isDefined =>
        val value = scalarParameter(p.getName).get
        try {
          val number: Int = value match {
            case d: org.bson.BsonDecimal128 => d.getValue.bigDecimalValue().intValueExact() // negative zero and NaN throw ArithmeticException
            case d: org.bson.BsonDouble     => java.math.BigDecimal.valueOf(d.getValue).intValueExact()
            case _                          => throw new ArithmeticException()
          }
          if (number < 0) throw new ArithmeticException()
          number
        }
        catch {
          case _: ArithmeticException | _: NumberFormatException =>
            throw new StructuredParameterException(s"the parameter ${scalarParameterText(value)} for LIMIT or OFFSET must be an integer between 0 and ${Int.MaxValue}")
        }
      case p: JdbcNamedParameter =>
        throw new StructuredParameterException(s"${parameterKind(p.getName)} is not supported in LIMIT or OFFSET")
      case _ =>
        convertValue(expression) match {
          // a decimal literal with a zero fractional part (`LIMIT 2.0`) is accepted like in 3.3.7
          case d: java.lang.Double if d.doubleValue().isWhole && d.doubleValue() >= 0 && d.doubleValue() <= Int.MaxValue => Integer.valueOf(d.intValue())
          case n: java.lang.Number if !isIntegral(n) || n.longValue() < 0 || n.longValue() > Int.MaxValue =>
            throw new IllegalArgumentException(s"the value $n for LIMIT or OFFSET must be an integer between 0 and ${Int.MaxValue}")
          case other => other
        }
    }
  }

  private[sql] def isIntegral(n: java.lang.Number): Boolean = n match {
    case _: java.lang.Long | _: java.lang.Integer | _: java.lang.Short | _: java.lang.Byte => true
    case _                                                                                 => false
  }

  // values without time zone offset are interpreted in the default time zone like SQL TIMESTAMP without time zone in JDBC
  private[sql] def dateTimeLiteralToDate(value: String): Date = {
    val isoValue = value.trim.replace(' ', 'T')
    val instant = Try(OffsetDateTime.parse(isoValue).toInstant)
      .orElse(Try(LocalDateTime.parse(isoValue).atZone(ZoneId.systemDefault()).toInstant))
      .orElse(Try(LocalDate.parse(isoValue).atStartOfDay(ZoneId.systemDefault()).toInstant))
      .getOrElse(throw new IllegalArgumentException(s"not supported date value <$value>"))
    Date.from(instant)
  }

  private[sql] def unwrapSingle(expression: Expression): Expression = expression match {
    case p: ParenthesedExpressionList[?] if p.size == 1 => unwrapSingle(p.get(0).asInstanceOf[Expression])
    case other                                          => other
  }
}
