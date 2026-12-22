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

private[sql] object WhereConverter {

  // SQL LIKE (at most 10 % wildcards, a run of % counts once, _ is a fixed-width . and does not count; no limit for `maxWildcards = None`): consecutive % collapse to one .* (this removes the nested-quantifier case, but several % separated by literals, e.g.
  // `%a%a%a%b`, still backtrack polynomially in the server regex: limit % in untrusted input, see docs sql/index.md), _ matches one
  // char, everything else is literal. With an escape character, the escape followed by %, _ or the escape itself stands for that
  // literal character; any other use is rejected, or with `lenientEscape` (JDBC metadata patterns) the escape character is literal.
  private[mongodb] def likeToRegex(
      pattern: String,
      escape: Option[Char] = None,
      lenientEscape: Boolean = false,
      maxWildcards: Option[Int] = Some(MaxLikeWildcards)
  ): String = {
    val builder            = new StringBuilder("^")
    var previousWasPercent = false
    var wildcards          = 0
    var i                  = 0
    def literal(c: Char): Unit = {
      previousWasPercent = false
      builder.append(RegexEscape.literal(c))
    }
    while (i < pattern.length) {
      val c = pattern.charAt(i)
      if (escape.contains(c) && lenientEscape && (i + 1 >= pattern.length || !"%_".contains(pattern.charAt(i + 1)) && !escape.contains(pattern.charAt(i + 1)))) {
        literal(c)
      }
      else if (escape.contains(c)) {
        if (i + 1 >= pattern.length) {
          throw new IllegalArgumentException("LIKE pattern must not end with the escape character")
        }
        i += 1
        val next = pattern.charAt(i)
        if (next != '%' && next != '_' && !escape.contains(next)) {
          throw new IllegalArgumentException(s"LIKE escape character must be followed by %, _ or the escape character, found '$next'")
        }
        literal(next)
      }
      else if (c == '%') {
        if (!previousWasPercent) {
          wildcards += 1
          builder.append(".*")
        }
        previousWasPercent = true
      }
      else if (c == '_') {
        previousWasPercent = false
        builder.append(".")
      }
      else {
        literal(c)
      }
      i += 1
    }
    maxWildcards.foreach {
      max =>
        if (wildcards > max) {
          throw new IllegalArgumentException(s"a LIKE pattern may contain at most $max % wildcards")
        }
    }
    // a trailing % matches any rest: the regex is an anchored prefix (a case-sensitive index could use it), without a trailing .* and \\z
    if (previousWasPercent) {
      builder.setLength(builder.length - ".*".length)
      builder.toString
    }
    else builder.append("\\z").toString
  }

  private[sql] val MaxLikeWildcards = 10

}

private[sql] trait WhereConverter {
  self: MongoSqlQueryHolder =>
  import SelectCalc._
  import WhereConverter._

  // the value of a comparison in WHERE and HAVING: `||` and CONCAT(...) of literals are the concatenated text (3.3.7 compared with the document {"$concat": [...]}
  // and never matched), a column or placeholder is rejected; every other value is converted as before
  private[sql] def convertFilterValue(expression: Expression): Any = expression match {
    case c if isConcat(c)                               => concatFilterText(c)
    case _: SqlFunction | _: TrimFunction               => throw new InvalidStatementException("functions in WHERE are not supported, compare a column with a value")
    case p: ParenthesedExpressionList[?] if p.size == 1 => convertFilterValue(p.get(0).asInstanceOf[Expression])
    case other                                          => convertValue(other)
  }

  // the text of a concatenation in WHERE and HAVING; a NULL argument is rejected (`code = ? || '-x'` with a null parameter would match every document without the field)
  private[sql] def concatFilterText(expression: Expression): String =
    convertStoredValue(expression, columnsAllowed = false) match {
      case text: String => text
      case _            => throw new InvalidStatementException("CONCAT or || in WHERE/HAVING evaluates to NULL (a NULL argument); use IS NULL")
    }

  // two literals (numbers, also signed, or strings) compared with each other are a constant (in WHERE and HAVING); numbers compare as numbers, strings by their
  // UTF-8 bytes (like the default collation of MongoDB), values of different types are never equal and never ordered (BSON type order is not mirrored)
  private[sql] def constantComparison(ex: Expression): Option[Boolean] = {
    def number(e: Expression): Option[BigDecimal] = e match {
      case l: LongValue   => Some(BigDecimal(l.getStringValue))
      // the text of the literal keeps values beyond the double range (1e400); a text that is no number is not folded
      case d: DoubleValue => scala.util.Try(BigDecimal(d.toString)).toOption
      case _                                           => None
    }
    def literal(e: Expression): Option[Either[BigDecimal, String]] = unwrapSingle(e) match {
      case s: StringValue => Some(Right(s.getNotExcapedValue))
      case sign: SignedExpression if sign.getSign == '-' => number(unwrapSingle(sign.getExpression)).map(n => Left(-n))
      case sign: SignedExpression if sign.getSign == '+' => number(unwrapSingle(sign.getExpression)).map(n => Left(n))
      case other                                         => number(other).map(n => Left(n))
    }
    def compareUtf8(a: String, c: String): Int = {
      val x = a.getBytes(java.nio.charset.StandardCharsets.UTF_8)
      val y = c.getBytes(java.nio.charset.StandardCharsets.UTF_8)
      val common = math.min(x.length, y.length)
      var i      = 0
      while (i < common && x(i) == y(i)) i += 1
      if (i < common) (x(i) & 0xff) - (y(i) & 0xff) else x.length - y.length
    }
    def compare(b: BinaryExpression, test: Int => Boolean, differentTypes: Boolean): Option[Boolean] =
      for {
        l <- literal(b.getLeftExpression)
        r <- literal(b.getRightExpression)
      } yield (l, r) match {
        case (Left(a), Left(c))   => test(a.compare(c))
        case (Right(a), Right(c)) => test(compareUtf8(a, c))
        case _                    => differentTypes
      }
    ex match {
      case e: EqualsTo           => compare(e, _ == 0, differentTypes = false)
      case e: NotEqualsTo        => compare(e, _ != 0, differentTypes = true)
      case e: GreaterThan        => compare(e, _ > 0, differentTypes = false)
      case e: GreaterThanEquals  => compare(e, _ >= 0, differentTypes = false)
      case e: MinorThan          => compare(e, _ < 0, differentTypes = false)
      case e: MinorThanEquals    => compare(e, _ <= 0, differentTypes = false)
      case _                     => None
    }
  }

  // `rawPath` maps the left-hand side to the document path (the column resolver of the statement)
  // $not wraps an operator expression of a field (no $not itself)
  private[sql] def isNegatableOperatorMap(value: Any): Boolean = value match {
    case m: scala.collection.Map[_, _] => m.nonEmpty && m.keys.forall(k => k.toString.startsWith("$") && k != "$not")
    case _                             => false
  }

  // the nesting depth of the WHERE conditions (NOT and parentheses count, a chain of the same operator is flat)
  private[sql] var whereDepth: Int = 0

  private[sql] def parseWhere(
    ex: Expression,
    queryMap: mutable.Map[String, Any],
    statementToIgnore: List[Expression],
    rawPath: Expression => String = _.toString
  ): Unit = {
    whereDepth += 1
    try {
      if (whereDepth > MongoSqlQueryHolder.MaxWhereDepth) {
        throw new IllegalArgumentException(s"The WHERE condition is nested deeper than ${MongoSqlQueryHolder.MaxWhereDepth} levels")
      }
      // redundant parentheses around a condition add no nesting to the filter
      parseWhereNode(unwrapSingle(ex), queryMap, statementToIgnore, rawPath)
    }
    finally whereDepth -= 1
  }

  // the operands of a chain of the same operator in the order of the SQL, found iteratively (no recursion per term)
  private[sql] def flattenChain(ex: Expression, isSameOperator: Expression => Boolean, statementToIgnore: List[Expression]): List[Expression] = {
    val operands = ArrayBuffer[Expression]()
    val pending  = mutable.Stack[Expression](ex)
    while (pending.nonEmpty) {
      val current = pending.pop()
      if (isSameOperator(current) && !statementToIgnore.exists(_ eq current)) {
        val binary = current.asInstanceOf[BinaryExpression]
        pending.push(binary.getRightExpression)
        pending.push(binary.getLeftExpression)
      }
      else operands += current
    }
    operands.toList
  }

  private[sql] def parseOperand(operand: Expression, statementToIgnore: List[Expression], path: Expression => String): mutable.Map[String, Any] = {
    val result = mutable.Map[String, Any]()
    parseWhere(operand, result, statementToIgnore, path)
    result
  }

  private[sql] def parseWhereNode(
    ex: Expression,
    queryMap: mutable.Map[String, Any],
    statementToIgnore: List[Expression],
    rawPath: Expression => String = _.toString
  ): Unit = {
    // a document or array parameter as the left side (column) would become a field name
    val path: Expression => String = {
      e =>
        e match {
          case p: JdbcNamedParameter =>
            throw new StructuredParameterException(s"${parameterKind(p.getName)} is only supported as the value on the right side of a comparison (column = ?)")
          case _ =>
        }
        if (isConcat(e)) {
          throw new InvalidStatementException("CONCAT and || are only supported on the right side of a comparison")
        }
        rawPath(e)
    }
    if (!statementToIgnore.exists(_ eq ex) && constantComparison(ex).isDefined) {
      // a comparison of two literals (`1 = 0`, a schema probe with explicit columns) is a constant condition
      queryMap.put("$expr", constantComparison(ex).get)
    }
    else if (!statementToIgnore.exists(_ eq ex)) {
      ex match {
        case b: BinaryExpression if b.getLeftExpression.isInstanceOf[JdbcNamedParameter] =>
          val name = b.getLeftExpression.asInstanceOf[JdbcNamedParameter].getName
          throw new StructuredParameterException(s"${parameterKind(name)} is only supported as the value on the right side of a comparison (column = ?)")
        case _ =>
      }
      ex match {
        case e: EqualsTo =>
          rejectNullComparison(e.getRightExpression, "=")
          queryMap.put(path(e.getLeftExpression), Map("$eq" -> convertFilterValue(e.getRightExpression)))
        case e: NotEqualsTo =>
          rejectNullComparison(e.getRightExpression, "<>")
          queryMap.put(path(e.getLeftExpression), Map("$ne" -> convertFilterValue(e.getRightExpression)))
        case e: GreaterThan =>
          queryMap.put(path(e.getLeftExpression), Map("$gt" -> convertFilterValue(e.getRightExpression)))
        case e: GreaterThanEquals =>
          queryMap.put(path(e.getLeftExpression), Map("$gte" -> convertFilterValue(e.getRightExpression)))
        case e: MinorThan =>
          queryMap.put(path(e.getLeftExpression), Map("$lt" -> convertFilterValue(e.getRightExpression)))
        case e: Between =>
          val fieldName = path(e.getLeftExpression)
          if (e.isNot) {
            queryMap.put(
              "$or",
              List(
                Map(fieldName -> Map("$lt" -> convertFilterValue(e.getBetweenExpressionStart))),
                Map(fieldName -> Map("$gt" -> convertFilterValue(e.getBetweenExpressionEnd)))
              )
            )
          }
          else {
            queryMap.put(
              "$and",
              List(
                Map(fieldName -> Map("$gte" -> convertFilterValue(e.getBetweenExpressionStart))),
                Map(fieldName -> Map("$lte" -> convertFilterValue(e.getBetweenExpressionEnd)))
              )
            )
          }
        case e: MinorThanEquals =>
          queryMap.put(path(e.getLeftExpression), Map("$lte" -> convertFilterValue(e.getRightExpression)))
        case e: OrExpression =>
          queryMap.put("$or", flattenChain(e, _.isInstanceOf[OrExpression], statementToIgnore).map(parseOperand(_, statementToIgnore, path)))
        case e: NotExpression =>
          val right = mutable.Map[String, Any]()
          parseWhere(e.getExpression, right, statementToIgnore, path)
          right.keys.toList match {
            case k :: Nil if k == "$expr" && right(k).isInstanceOf[Boolean] =>
              queryMap.put(k, !right(k).asInstanceOf[Boolean])
            case k :: Nil if !k.startsWith("$") && isNegatableOperatorMap(right(k)) =>
              queryMap.put(k, Map("$not" -> right(k)))
            case _ =>
              // $not is only valid on a field with operators: everything else (AND, OR, BETWEEN, a nested NOT) is negated by $nor
              queryMap.put("$nor", List(right))
          }
        case e: AndExpression =>
          queryMap.put("$and", flattenChain(e, _.isInstanceOf[AndExpression], statementToIgnore).map(parseOperand(_, statementToIgnore, path)))
        case _: ParenthesedExpressionList[?] =>
          // a single condition in parentheses is unwrapped before; a list (`WHERE (a = 1, b = 2)`) is a row value, of which only the last condition would count
          throw new InvalidStatementException("a row value or a list of conditions in parentheses is not supported in WHERE, combine the conditions with AND or OR")
        case e: InExpression =>
          val value = e.getRightExpression match {
            case l: ParenthesedExpressionList[?] =>
              l.asInstanceOf[java.util.List[Expression]].asScala.foreach(rejectNullComparison(_, if (e.isNot) "NOT IN" else "IN"))
              l.asInstanceOf[java.util.List[Expression]].asScala.map(convertFilterValue)
            case i: Any                                   => throw new IllegalArgumentException(s"${i.getClass.getSimpleName} not supported")
          }
          val functionName = if (e.isNot) "$nin" else "$in"
          queryMap.put(path(e.getLeftExpression), Map(functionName -> value))
        case e: LikeExpression =>
          val pattern = unwrapSingle(e.getRightExpression) match {
            case s: StringValue => s.getNotExcapedValue
            case c if isConcat(c)                             => concatFilterText(c)
            case other =>
              throw new IllegalArgumentException(
                s"LIKE requires a string literal on the right-hand side, but found ${other.getClass.getSimpleName} '$other'; columns, functions and other expressions are not supported"
              )
          }
          val escape = Option(e.getEscape).map {
            case s: StringValue if s.getNotExcapedValue.length == 1 => s.getNotExcapedValue.charAt(0)
            case _ => throw new IllegalArgumentException("LIKE ESCAPE requires a single character string literal")
          }
          val value = Map("$regex" -> MongoSqlQueryHolder.likeToRegex(pattern, escape), "$options" -> "is")
          if (e.isNot) {
            queryMap.put(path(e.getLeftExpression), Map("$not" -> value))
          }
          else {
            queryMap.put(path(e.getLeftExpression), value)
          }
        case e: IsNullExpression =>
          if (e.isNot) {
            queryMap.put(path(e.getLeftExpression), Map("$ne" -> null))
          }
          else {
            queryMap.put(path(e.getLeftExpression), Map("$eq" -> null))
          }
        case _ =>
          throw new IllegalArgumentException("not supported where expression")
      }
    }
  }

  // `= NULL` is never true in SQL, but `{col: null}` in MongoDB matches the documents without the field: a NULL (also a parameter bound with setNull) is rejected
  private[sql] def rejectNullComparison(value: Expression, operator: String): Unit = unwrapSingle(value) match {
    case _: NullValue =>
      throw new InvalidStatementException(s"a comparison with NULL ($operator NULL) is not supported, use IS NULL or IS NOT NULL")
    case _ =>
  }

  // the left side of a comparison in the WHERE of UPDATE and DELETE: a column is resolved like the target of SET, every other expression keeps its text
  private[sql] def whereColumnPath(expression: Expression): String = {
    val unwrapped = unwrapSingle(expression)
    rejectExpressionInWhere(unwrapped)
    unwrapped match {
      case c: net.sf.jsqlparser.schema.Column => updateColumnPath(c)
      case other                              => other.toString
    }
  }

  // a function or an arithmetic expression on the left side of a comparison would be a field named like its text and match no or every document
  private[sql] def rejectExpressionInWhere(expression: Expression): Unit = unwrapSingle(expression) match {
    case _: SqlFunction | _: TrimFunction => throw new InvalidStatementException("functions in WHERE are not supported, compare a column")
    case _: Addition | _: Subtraction | _: Multiplication | _: Division | _: Modulo | _: SignedExpression | _: net.sf.jsqlparser.expression.CastExpression |
        _: net.sf.jsqlparser.expression.CaseExpression =>
      throw new InvalidStatementException("expressions in WHERE are not supported, compare a column")
    // a column is the only valid left side (comparisons of two literals are folded before): a literal, NULL, a date, a bound parameter (`? IS NULL`, `? = name`), a variable, an array, a row or a subselect would be a field named like its text
    case _: net.sf.jsqlparser.schema.Column => ()
    case _ => throw new InvalidStatementException("the left side of a comparison in WHERE must be a column")
  }
}
