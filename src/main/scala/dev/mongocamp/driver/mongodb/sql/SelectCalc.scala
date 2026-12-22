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

private[sql] object SelectCalc {

  // --- functions and arithmetic in the select list ---

  private[sql] type SqlFunction = net.sf.jsqlparser.expression.Function

  private[sql] sealed trait CalcKind
  private[sql] case object CalcText   extends CalcKind
  private[sql] case object CalcNumber extends CalcKind
  private[sql] case object CalcOther  extends CalcKind

  // an aggregation expression with the kind of its value (a text or a number is known, a column can hold anything) and whether it can be NULL
  private[sql] case class Calc(expression: Any, kind: CalcKind, nullable: Boolean)

}

private[sql] trait SelectCalc {
  self: MongoSqlQueryHolder =>
  import SelectPlanner._
  import SelectCalc._

  private[sql] def selectReject(message: String): Nothing = throw new InvalidStatementException(message)

  private[sql] def isAggregateFunction(expression: Expression): Boolean = expression match {
    case f: SqlFunction => f.getName != null && AggregateAccumulators.contains(f.getName.toLowerCase(java.util.Locale.ROOT))
    case _              => false
  }

  private[sql] def isLiteralValue(expression: Expression): Boolean = expression match {
    case _: LongValue | _: DoubleValue | _: StringValue |
        _: BooleanValue | _: NullValue =>
      true
    case p: JdbcNamedParameter => scalarParameter(p.getName).isDefined
    case _                                                  => false
  }

  // a function that is no aggregate function, `||`, the arithmetic operators and a literal (a constant column) of the select list
  private[sql] def isComputedExpression(expression: Expression): Boolean = expression match {
    case _: SqlFunction => !isAggregateFunction(expression)
    case _: TrimFunction | _: Concat | _: Addition | _: Subtraction | _: Multiplication | _: Division | _: Modulo | _: SignedExpression => true
    case other => isLiteralValue(other)
  }

  // a function call (an aggregate or another function) anywhere in the expression
  private[sql] def containsFunctionCall(expression: Expression): Boolean = expression match {
    case _: SqlFunction | _: TrimFunction => true
    case other                            => computedOperands(other).exists(containsFunctionCall)
  }

  // the construct of an expression that the select list, ORDER BY and GROUP BY do not support, for the message
  private[sql] def constructName(expression: Expression): String = expression match {
    case _: net.sf.jsqlparser.expression.CastExpression     => "CAST"
    case _: net.sf.jsqlparser.expression.CaseExpression     => "CASE"
    case _: net.sf.jsqlparser.expression.AnalyticExpression => "a window function (OVER)"
    case other                                              => s"expression '$other'"
  }

  // the words that are no column names: the function names (before a parenthesis) are case insensitive, the keywords of TRIM and SUBSTRING too, but
  // only inside such a call (a column named From or Both keeps its case); quoted text and quoted names are matched first and kept as they are

  // the next character after the whitespace behind `from` is an opening parenthesis
  private[sql] def followedByParenthesis(text: String, from: Int): Boolean = {
    val index = text.indexWhere(_ > ' ', from)
    index >= 0 && text.charAt(index) == '('
  }

  // the text of an expression with lower case function names and keywords: `LOWER(name)` and `lower(name)` are the same computed field
  private[sql] def expressionKey(expression: Expression): String = {
    val text = expression.toString
    val out  = new StringBuilder
    // for every open parenthesis: does it belong to a function that has keywords
    var open            = List.empty[Boolean]
    var keywordFunction = false
    var last            = 0
    MongoSqlQueryHolder.KeywordPattern.findAllMatchIn(text).foreach {
      m =>
        out.append(text.substring(last, m.start))
        last = m.end
        val word = m.matched
        if (word == "(") {
          open = keywordFunction :: open
          keywordFunction = false
          out.append(word)
        }
        else if (word == ")") {
          open = open.drop(1)
          out.append(word)
        }
        else if (word.startsWith("'") || word.startsWith("\"") || word.startsWith("`")) out.append(word)
        else if (followedByParenthesis(text, m.end)) {
          keywordFunction = MongoSqlQueryHolder.KeywordFunctions.contains(word.toLowerCase(java.util.Locale.ROOT))
          out.append(word.toLowerCase(java.util.Locale.ROOT))
        }
        else if (open.headOption.contains(true)) out.append(word.toLowerCase(java.util.Locale.ROOT))
        else out.append(word)
    }
    out.append(text.substring(last))
    out.toString
  }

  private[sql] def functionArguments(f: SqlFunction): List[Expression] =
    Option(f.getParameters).map(_.asScala.toList.map(_.asInstanceOf[Expression])).getOrElse(List.empty) ++
      Option(f.getNamedParameters).map(_.asScala.toList.map(_.asInstanceOf[Expression])).getOrElse(List.empty)

  // the operands of a computed expression (and of a parenthesis)
  private[sql] def computedOperands(expression: Expression): List[Expression] = expression match {
    case f: SqlFunction                                                       => functionArguments(f)
    case t: TrimFunction                                                      => List(t.getExpression, t.getFromExpression).filter(_ != null)
    case b: BinaryExpression if isComputedExpression(b) => List(b.getLeftExpression, b.getRightExpression)
    case s: SignedExpression                                                  => List(s.getExpression)
    case p: ParenthesedExpressionList[?] if p.size == 1                       => List(p.get(0).asInstanceOf[Expression])
    case _                                                                    => List.empty
  }

  // the aggregate functions of an expression, also inside functions and arithmetic (ROUND(AVG(age), 1))
  private[sql] def aggregatesIn(expression: Expression): List[SqlFunction] =
    expression match {
      case f: SqlFunction if isAggregateFunction(f) => List(f)
      case other                                    => computedOperands(other).flatMap(aggregatesIn)
    }

  // The aggregation expression of a function or an arithmetic expression of the select list. Columns and aggregate functions are
  // resolved by the caller (`column` and `aggregate` return the field path with its leading $). SQL semantics: a NULL or missing operand gives
  // NULL; MongoDB would return "" for $toLower, $toUpper and $substrCP and fail for $strLenCP, so these are wrapped. Everything that works on a text
  // converts a number to its text first (textOf, an array or a document is JSON text).
  private[sql] def selectCalc(expression: Expression, column: Column => String, aggregate: SqlFunction => String): Calc = {
    def calc(e: Expression): Calc = selectCalc(e, column, aggregate)
    def number(c: Calc, what: String): Any = {
      if (c.kind == CalcText) selectReject(s"$what needs numbers, not text")
      c.expression
    }
    def asText(c: Calc): Any =
      if (c.kind == CalcText) c.expression
      else
        constantText(c.expression) match {
          case Some(text) => text.orNull
          case None       => textOf(c.expression)
        }
    // an integer literal that fits is Int32 (an Int32 column plus 1 stays Int32, MongoDB widens on overflow)
    def integer(value: Long): Any = if (value.isValidInt) Int.box(value.toInt) else Long.box(value)
    def isNull(variable: String): Any = Map("$eq" -> List(Map("$ifNull" -> List("$$" + variable, null)), null))
    // a function of one text: NULL in, NULL out
    def onText(argument: Expression, result: CalcKind)(build: Any => Any): Calc = {
      val text = calc(argument)
      if (!text.nullable) Calc(build(asText(text)), result, nullable = false)
      else
        Calc(
          Map("$let" -> Map("vars" -> Map("v" -> asText(text)), "in" -> Map("$cond" -> List(isNull("v"), null, build("$$v"))))),
          result,
          nullable = true
        )
    }
    def arithmetic(operator: String, operands: Expression*): Calc = {
      val parts = operands.map(calc)
      Calc(Map(operator -> parts.map(p => number(p, "arithmetic")).toList), CalcNumber, parts.exists(_.nullable))
    }
    def concatParts(e: Expression): List[Expression] = e match {
      case c: Concat => concatParts(c.getLeftExpression) ++ concatParts(c.getRightExpression)
      case other     => List(other)
    }
    def concat(arguments: List[Expression]): Calc = {
      if (arguments.isEmpty) selectReject("CONCAT needs at least one argument")
      val parts = arguments.map(calc)
      Calc(Map("$concat" -> parts.map(asText)), CalcText, parts.exists(_.nullable))
    }
    def trim(operator: String, input: Expression, chars: Option[Expression]): Calc = {
      val text      = calc(input)
      val charsCalc = chars.map(calc)
      val base      = Map[String, Any]("input" -> asText(text))
      Calc(Map(operator -> charsCalc.fold(base)(c => base + ("chars" -> asText(c)))), CalcText, text.nullable || charsCalc.exists(_.nullable))
    }
    def negativeLiteral(e: Expression): Boolean = e match {
      case p: ParenthesedExpressionList[?] if p.size == 1 => negativeLiteral(p.get(0).asInstanceOf[Expression])
      case s: SignedExpression =>
        s.getSign == '-' && (unwrapSingle(s.getExpression) match {
          case l: LongValue   => l.getValue > 0
          case d: DoubleValue => d.getValue > 0
          case _                                           => false
        })
      case _ => false
    }
    // SUBSTRING(s, start [, length]) and SUBSTRING(s FROM start [FOR length]) as in standard SQL: start is 1-based and the characters are the positions
    // from start to start + length - 1 (`substring('Cheryl', 0, 3)` is 'Ch'); without a length the rest from the start (at least position 1). A negative
    // literal length is rejected, a computed negative length is 0.
    def substring(f: SqlFunction, arguments: List[Expression]): Calc = {
      val names = Option(f.getNamedParameters).map(_.getNames.asScala.toList.map(n => Option(n).getOrElse("").toLowerCase(java.util.Locale.ROOT))).getOrElse(List.empty)
      val (source, start, length) = (names, arguments) match {
        case (List("", "from"), List(s, a))         => (s, a, None)
        case (List("", "from", "for"), List(s, a, b)) => (s, a, Some(b))
        case (List(), List(s, a))                   => (s, a, None)
        case (List(), List(s, a, b))                => (s, a, Some(b))
        case _ => selectReject(s"function ${f.getName} needs a text, a start and optionally a length in the select list")
      }
      length.foreach(l => if (negativeLiteral(l)) selectReject("SUBSTRING needs a length that is not negative"))
      val text   = calc(source)
      val from   = calc(start)
      val count  = length.map(calc)
      val vars   = Map[String, Any]("v" -> asText(text), "s" -> number(from, "SUBSTRING")) ++ count.map(c => "l" -> number(c, "SUBSTRING"))
      val checks = (List("v" -> text.nullable, "s" -> from.nullable) ++ count.map(c => "l" -> c.nullable).toList).filter(_._2).map(c => isNull(c._1))
      // the first character (1-based, at least 1) and the number of characters from the (unclamped) start to start + length
      val first = Map("$max" -> List("$$s", 1))
      val rest = count.fold[Any](Map("$strLenCP" -> "$$v"))(
        _ => Map("$max" -> List(Map("$subtract" -> List(Map("$add" -> List("$$s", Map("$max" -> List("$$l", 0)))), first)), 0))
      )
      val body = Map("$substrCP" -> List("$$v", Map("$subtract" -> List(first, 1)), rest))
      Calc(Map("$let" -> Map("vars" -> vars, "in" -> (if (checks.isEmpty) body else Map("$cond" -> List(Map("$or" -> checks), null, body))))), CalcText, checks.nonEmpty)
    }
    def coalesce(arguments: List[Expression]): Calc = {
      val parts = arguments.map(calc)
      val kinds = parts.map(_.kind).distinct
      val nullable = parts.forall(_.nullable)
      // $ifNull returns a missing last argument as missing (no field), SQL gives NULL
      val last = if (nullable) Map("$ifNull" -> List(parts.last.expression, null)) else parts.last.expression
      Calc(parts.init.foldRight[Any](last)((part, rest) => Map("$ifNull" -> List(part.expression, rest))), if (kinds.size == 1) kinds.head else CalcOther, nullable)
    }
    def function(f: SqlFunction): Calc = {
      val name      = f.getName.toLowerCase(java.util.Locale.ROOT)
      val arguments = functionArguments(f)
      def arity(min: Int, max: Int): Unit =
        if (arguments.size < min || arguments.size > max) {
          selectReject(s"function ${f.getName} needs ${if (min == max) min.toString else s"$min to $max"} argument(s) in the select list")
        }
      if (f.isDistinct || f.isAllColumns) selectReject(s"function ${f.getName} is not supported in the select list")
      name match {
        case "concat" =>
          concat(arguments)
        case "lower" =>
          arity(1, 1)
          onText(arguments.head, CalcText)(v => Map("$toLower" -> v))
        case "upper" =>
          arity(1, 1)
          onText(arguments.head, CalcText)(v => Map("$toUpper" -> v))
        case "length" | "char_length" =>
          arity(1, 1)
          onText(arguments.head, CalcNumber)(v => Map("$strLenCP" -> v))
        case "substring" =>
          substring(f, arguments)
        case "trim" =>
          arity(1, 1)
          trim("$trim", arguments.head, None)
        case "ltrim" =>
          arity(1, 1)
          trim("$ltrim", arguments.head, None)
        case "rtrim" =>
          arity(1, 1)
          trim("$rtrim", arguments.head, None)
        case "coalesce" =>
          arity(1, Int.MaxValue)
          coalesce(arguments)
        case "ifnull" =>
          arity(2, 2)
          coalesce(arguments)
        case "abs" =>
          arity(1, 1)
          val value = calc(arguments.head)
          Calc(Map("$abs" -> number(value, "ABS")), CalcNumber, value.nullable)
        case "round" =>
          arity(1, 2)
          val parts = arguments.map(calc)
          Calc(Map("$round" -> parts.map(p => number(p, "ROUND"))), CalcNumber, parts.exists(_.nullable))
        case _ =>
          selectReject(s"function ${f.getName} is not supported in the select list")
      }
    }
    expression match {
      case p: ParenthesedExpressionList[?] if p.size == 1 => calc(p.get(0).asInstanceOf[Expression])
      case c: Column                                      => Calc(column(c), CalcOther, nullable = true)
      case f: SqlFunction if isAggregateFunction(f)       => Calc("$" + aggregate(f), CalcOther, nullable = true)
      case f: SqlFunction                                 => function(f)
      case t: TrimFunction =>
        val operator = Option(t.getTrimSpecification).map(_.toString.toUpperCase(java.util.Locale.ROOT)) match {
          case Some("LEADING")  => "$ltrim"
          case Some("TRAILING") => "$rtrim"
          case _                => "$trim"
        }
        // TRIM(s), TRIM(BOTH|LEADING|TRAILING FROM s), TRIM('x' FROM s)
        if (t.getFromExpression != null) trim(operator, t.getFromExpression, Option(t.getExpression)) else trim(operator, t.getExpression, None)
      case c: Concat         => concat(concatParts(c))
      case b: Addition       => arithmetic("$add", b.getLeftExpression, b.getRightExpression)
      case b: Subtraction    => arithmetic("$subtract", b.getLeftExpression, b.getRightExpression)
      case b: Multiplication => arithmetic("$multiply", b.getLeftExpression, b.getRightExpression)
      case b: Division       => arithmetic("$divide", b.getLeftExpression, b.getRightExpression)
      case b: Modulo         => arithmetic("$mod", b.getLeftExpression, b.getRightExpression)
      case s: SignedExpression =>
        if (s.getSign != '-' && s.getSign != '+') selectReject(s"the sign ${s.getSign} is not supported in the select list")
        (s.getSign, unwrapSingle(s.getExpression)) match {
          case ('-', l: LongValue)   => Calc(integer(-l.getValue), CalcNumber, nullable = false)
          case ('-', d: DoubleValue) => Calc(-d.getValue, CalcNumber, nullable = false)
          case ('-', other) =>
            val value = calc(other)
            Calc(Map("$multiply" -> List(-1, number(value, "a sign"))), CalcNumber, value.nullable)
          case (_, other) =>
            val value = calc(other)
            number(value, "a sign")
            value
        }
      case e: LongValue    => Calc(integer(e.getValue), CalcNumber, nullable = false)
      case e: DoubleValue  => Calc(e.getValue, CalcNumber, nullable = false)
      case e: StringValue  => Calc(Map("$literal" -> e.getNotExcapedValue), CalcText, nullable = false)
      case e: BooleanValue => Calc(e.getValue, CalcOther, nullable = false)
      case _: NullValue    => Calc(null, CalcOther, nullable = true)
      case p: JdbcNamedParameter if scalarParameter(p.getName).isDefined =>
        Calc(scalarParameter(p.getName).get, CalcNumber, nullable = false)
      case other => selectReject(s"expression '$other' is not supported in a function or arithmetic of the select list")
    }
  }
}
