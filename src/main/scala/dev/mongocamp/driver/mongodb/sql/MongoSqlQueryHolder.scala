package dev.mongocamp.driver.mongodb.sql

import com.github.benmanes.caffeine.cache.Cache
import com.github.benmanes.caffeine.cache.Caffeine
import com.mongodb.client.cursor.TimeoutMode
import com.mongodb.client.model.DropIndexOptions
import dev.mongocamp.driver.mongodb._
import dev.mongocamp.driver.mongodb.database.ConfigHelper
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
import net.sf.jsqlparser.expression.NotExpression
import net.sf.jsqlparser.expression.SignedExpression
import net.sf.jsqlparser.expression.TrimFunction
import net.sf.jsqlparser.parser.CCJSqlParser
import net.sf.jsqlparser.parser.StringProvider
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

/** A document or array parameter used where it is not supported, or a placeholder without a value. Not masked by the generic messages of the INSERT conversion. */
private[mongodb] class StructuredParameterException(message: String) extends IllegalArgumentException(message)

/** An INSERT or UPDATE with wrong input (value count, duplicate column, INSERT ... SELECT, CONCAT of unsupported arguments). Not masked by the generic messages of the INSERT conversion. */
private[mongodb] class InvalidStatementException(message: String) extends IllegalArgumentException(message)

class MongoSqlQueryHolder {
  private val aggregatePipeline: ArrayBuffer[Document]       = ArrayBuffer()
  private var sqlTable: Table                                = _
  private var alias: Option[String]                          = None
  private var sqlCommandType: SQLCommandType                 = _
  private var updateOrDeleteFilter: Option[Map[String, Any]] = None
  private var setElement: Option[Bson]                       = None
  private var updatePipeline: Option[List[Document]]         = None
  private val documentsToInsert: ArrayBuffer[Document]       = ArrayBuffer.empty
  private var indexOptions: Option[IndexOptions]             = None
  private var callFunction: Option[String]                   = None
  private var keepOneDocument: Boolean                       = false
  private var functionInSelect: Boolean                      = false
  private val keysFromSelect: mutable.ListBuffer[String]     = mutable.ListBuffer.empty
  private val selectColumns: mutable.ListBuffer[String]      = mutable.ListBuffer.empty
  private var selectsAllColumns: Boolean                      = false
  // internal fields of a SELECT pipeline: the merged row of a join, group keys and aggregates that need a generated name
  private val MergedRowField = "_mongocamp_row"
  private val GroupKeyPrefix = "_mongocamp_group_"
  private val AggregatePrefix = "_mongocamp_aggregate_"
  private val ComputedPrefix = "_mongocamp_computed_"
  // the functions that are $group accumulators; every other function is rejected after grouping
  // lower case SQL name -> the $group accumulator (MongoDB operators are case sensitive); also the whitelist of the aggregate functions
  private val AggregateAccumulators: Map[String, String] = Map(
    "count"      -> "$sum",
    "sum"        -> "$sum",
    "avg"        -> "$avg",
    "min"        -> "$min",
    "max"        -> "$max",
    "first"      -> "$first",
    "last"       -> "$last",
    "push"       -> "$push",
    "addtoset"   -> "$addToSet",
    "stddevpop"  -> "$stdDevPop",
    "stddevsamp" -> "$stdDevSamp"
  )
  // GROUP BY or DISTINCT: an empty input has no row (without them an aggregate over no rows is one row)
  private var groupsByColumns: Boolean                            = false
  // structured JDBC parameters (document, array) by the name of their placeholder; set before the statement is converted
  private var structuredParameters: Map[String, org.bson.BsonValue] = Map.empty
  private val countLabels: mutable.ListBuffer[String]             = mutable.ListBuffer.empty

  private[mongodb] def this(statement: net.sf.jsqlparser.statement.Statement, parameters: Map[String, org.bson.BsonValue]) = {
    this()
    this.structuredParameters = parameters
    convertStatementGuarded(statement)
    ""
  }

  // a statement that is nested too deep for the stack is an invalid statement like one that cannot be parsed
  private def convertStatementGuarded(statement: net.sf.jsqlparser.statement.Statement): Unit = {
    try convertStatement(statement)
    catch {
      case e: StackOverflowError => throw new SQLException("The given SQL is nested too deep.", e)
    }
  }

  private def convertStatement(statement: net.sf.jsqlparser.statement.Statement): Unit = {
    if (classOf[Select].isAssignableFrom(statement.getClass)) {
      val select = statement.asInstanceOf[Select]
      convertSelectStatement(select)
    }
    else if (classOf[Insert].isAssignableFrom(statement.getClass)) {
      val insert = statement.asInstanceOf[Insert]
      convertInsertStatement(insert)
    }
    else if (classOf[Update].isAssignableFrom(statement.getClass)) {
      val update = statement.asInstanceOf[Update]
      convertUpdateStatement(update)
    }
    else if (classOf[Delete].isAssignableFrom(statement.getClass)) {
      val delete = statement.asInstanceOf[Delete]
      convertDeleteStatement(delete)
    }
    else if (classOf[CreateIndex].isAssignableFrom(statement.getClass)) {
      val createIndex = statement.asInstanceOf[CreateIndex]
      convertCreateIndexStatement(createIndex)
    }
    else if (classOf[Drop].isAssignableFrom(statement.getClass)) {
      val drop = statement.asInstanceOf[Drop]
      drop.getType.toUpperCase match {
        case "TABLE" =>
          sqlCommandType = SQLCommandType.DropTable
          sqlTable = drop.getName
        case "INDEX" =>
          sqlCommandType = SQLCommandType.DropIndex
          sqlTable = drop.getName
          if (!getCollection.contains(CollectionSeparator)) {
            throw new SqlCommandNotSupportedException("not supported drop index without collection specified in the name")
          }
        case "DATABASE" =>
          sqlCommandType = SQLCommandType.DropDatabase
          sqlTable = drop.getName
        case _ =>
          throw new SqlCommandNotSupportedException("not supported drop command type")
      }
    }
    else if (classOf[Truncate].isAssignableFrom(statement.getClass)) {
      val truncate = statement.asInstanceOf[Truncate]
      sqlCommandType = SQLCommandType.Delete
      sqlTable = truncate.getTable
    }
    else if (classOf[ShowTablesStatement].isAssignableFrom(statement.getClass)) {
      sqlCommandType = SQLCommandType.ShowTables
    }
    else if (classOf[Execute].isAssignableFrom(statement.getClass)) {
      sqlCommandType = SQLCommandType.Execute
      callFunction = Some(statement.asInstanceOf[Execute].getName)
    }
    else if (classOf[CreateTable].isAssignableFrom(statement.getClass)) {
      val createTable = statement.asInstanceOf[CreateTable]
      sqlCommandType = SQLCommandType.CreateTable
      sqlTable = createTable.getTable
    }
    else if (classOf[Alter].isAssignableFrom(statement.getClass)) {
      sqlCommandType = SQLCommandType.AlterTable
    }
    else if (classOf[ShowStatement].isAssignableFrom(statement.getClass)) {
      val unsupportedStatement = statement.asInstanceOf[ShowStatement]
      unsupportedStatement.getName.trim.toUpperCase match {
        case "DATABASES" =>
          sqlCommandType = SQLCommandType.ShowDatabases
        case "SCHEMAS" =>
          sqlCommandType = SQLCommandType.ShowDatabases
        case _ =>
      }
    }
    else {
      throw new SqlCommandNotSupportedException(s"not supported sql command type <${statement.getClass.getSimpleName}>")
    }
  }

  def this(statement: net.sf.jsqlparser.statement.Statement) = {
    this(statement, Map.empty[String, org.bson.BsonValue])
  }

  def getCollection: String = {
    // every part is unquoted like a column name ("x""y" is x"y); the parts are joined with the collection separator
    Option(sqlTable).map(t => splitName(t.getFullyQualifiedName).map(part => unquoteName(part.trim).replace("'", "")).mkString(CollectionSeparator)).orNull
  }

  def run(provider: DatabaseProvider, allowDiskUsage: Boolean = true, maxRows: Int = 0): Observable[Document] =
    runWithTimeout(provider, allowDiskUsage, maxRows, None, RunOptions())

  /**
    * Like `run`, but every server operation gets `maxTime` as operation timeout: the driver sends it as `maxTimeMS`, so the server stops the operation
    * after that time (error `MaxTimeMSExpired`, a `MongoOperationTimeoutException` in the driver). `Duration.Inf` or zero means no limit.
    */
  def run(provider: DatabaseProvider, allowDiskUsage: Boolean, maxRows: Int, maxTime: Duration): Observable[Document] =
    runWithTimeout(provider, allowDiskUsage, maxRows, Some(maxTime).filter(t => t.isFinite && t > Duration.Zero), RunOptions())

  private[mongodb] def run(provider: DatabaseProvider, allowDiskUsage: Boolean, maxRows: Int, maxTime: Duration, options: RunOptions): Observable[Document] =
    runWithTimeout(provider, allowDiskUsage, maxRows, Some(maxTime).filter(t => t.isFinite && t > Duration.Zero), options)

  private def runWithTimeout(provider: DatabaseProvider, allowDiskUsage: Boolean, maxRows: Int, maxTime: Option[Duration], options: RunOptions): Observable[Document] = {
    def collection(name: String): MongoCollection[Document] = {
      val plain = provider.collection(name)
      maxTime.fold(plain)(plain.withTimeout(_))
    }
    sqlCommandType match {
      case SQLCommandType.Insert =>
        collection(getCollection)
          .insertMany(documentsToInsert.toList)
          .map(
            e => {
              val map = e.getInsertedIds.asScala
                .map(
                  d => d._1.toString -> d._2
                )
                .toMap
              val document = org.mongodb.scala.Document("wasAcknowledged" -> e.wasAcknowledged(), "insertedIds" -> Document(map), "insertedCount" -> map.size)
              document
            }
          )

      case SQLCommandType.Select =>
        // a further $limit stage keeps an explicit smaller SQL LIMIT (the minimum wins)
        val pipeline   = buildPipeline(options.excludeUnselectedId, maxRows)
        val aggregated = collection(getCollection).aggregate(pipeline).allowDiskUse(allowDiskUsage)
        options.batchSize.fold(aggregated) {
          size =>
            val batched = aggregated.batchSize(size)
            // CSOT is an alpha API of the driver, used through the Scala wrapper only: with a time limit each batch gets its own timeout
            if (maxTime.isDefined) batched.timeoutMode(TimeoutMode.ITERATION) else batched
        }

      case SQLCommandType.Update =>
        val updated = updatePipeline match {
          case Some(stages) =>
            collection(getCollection).updateMany(getUpdateOrDeleteFilter, stages)
          case None =>
            val updateSet = setElement.getOrElse(throw new IllegalArgumentException("update set element must be defined"))
            collection(getCollection).updateMany(getUpdateOrDeleteFilter, Map("$set" -> updateSet))
        }
        updated.map(
          e => org.mongodb.scala.Document("modifiedCount" -> e.getModifiedCount, "matchedCount" -> e.getMatchedCount, "wasAcknowledged" -> e.wasAcknowledged())
        )

      case SQLCommandType.Delete =>
        collection(getCollection)
          .deleteMany(getUpdateOrDeleteFilter)
          .map(
            e => org.mongodb.scala.Document("deletedCount" -> e.getDeletedCount, "wasAcknowledged" -> e.wasAcknowledged())
          )

      case SQLCommandType.CreateIndex =>
        collection(getCollection)
          .createIndex(setElement.get, indexOptions.get)
          .map(
            e => org.mongodb.scala.Document("indexName" -> e)
          )

      case SQLCommandType.DropIndex =>
        val collectionName = unquoteName(sqlTable.getSchemaName.trim)
        val indexName      = unquoteName(sqlTable.getName.trim)
        // without a statement timeout the index drop waits at most one minute on the server
        val dropped =
          if (maxTime.isDefined) collection(collectionName).dropIndex(indexName)
          else collection(collectionName).dropIndex(indexName, new DropIndexOptions().maxTime(1, TimeUnit.MINUTES))
        dropped
          .map(
            _ => org.mongodb.scala.Document("indexName" -> indexName)
          )

      case SQLCommandType.ShowTables =>
        provider.collections()

      case SQLCommandType.ShowDatabases =>
        provider.databases

      case SQLCommandType.DropTable =>
        collection(getCollection)
          .drop()
          .map(
            _ => org.mongodb.scala.Document("wasAcknowledged" -> true)
          )

      case SQLCommandType.CreateTable =>
        collection(getCollection)
          .createIndex(Map("_id" -> 1))
          .map(
            _ => org.mongodb.scala.Document("created" -> true)
          )

      case SQLCommandType.AlterTable =>
        SingleObservable(org.mongodb.scala.Document("changed" -> "true"))

      case SQLCommandType.Execute =>
        SingleObservable(
          callFunction
            .map(
              function => {
                if (function.equalsIgnoreCase("current_schema")) {
                  org.mongodb.scala.Document("currentSchema" -> provider.DefaultDatabaseName)
                }
                else {
                  throw new SqlCommandNotSupportedException("not supported function")
                }
              }
            )
            .getOrElse(Document())
        )
      case _ =>
        throw new SqlCommandNotSupportedException("not supported sql command type")
    }
  }

  private def selectLabel(expression: String, qualifiers: List[String]): String =
    qualifiers
      .find(
        q => expression.length > q.length + 1 && expression.regionMatches(true, 0, q + ".", 0, q.length + 1)
      )
      .map(
        q => expression.substring(q.length + 1)
      )
      .getOrElse(expression)

  def getKeysFromSelect: List[String] = keysFromSelect.toList

  /**
    * The select list in order: the label of every column (the alias, otherwise the column name without its table qualifier) and the markers `*` and `alias.*`
    * for the expanded columns. Used for the column labels of the JDBC ResultSetMetaData.
    */
  def getSelectColumns: List[String] = selectColumns.toList

  // a qualified or nested suffix match (e.g. `x._id`) is intentionally treated as the field itself;
  // `*` selects every field. An aliased expression (`_id AS docId`) is returned under its alias, so the source field is not kept.
  def selectsField(name: String): Boolean =
    selectsAllColumns || keysFromSelect.exists(
      key => key.equalsIgnoreCase(name) || key.substring(key.lastIndexOf('.') + 1).equalsIgnoreCase(name)
    )

  /**
    * The select list contains a function call: an aggregate function or another function like `lower(name)`, also inside a function or arithmetic.
    * Always false with DISTINCT.
    */
  def hasFunctionCallInSelect: Boolean = functionInSelect

  /**
    * The select list contains an aggregate function (`count(*)`, `max(age)`), also inside a function or arithmetic (`round(avg(age))`). Without
    * GROUP BY and DISTINCT such a query is one row. Always false with DISTINCT.
    */
  def hasAggregateInSelect: Boolean = keepOneDocument

  /** The statement is an INSERT. */
  private[mongodb] def isInsert: Boolean = sqlCommandType == SQLCommandType.Insert

  /** The documents of an INSERT (one per `VALUES` row). */
  private[mongodb] def insertDocuments: Seq[Document] = documentsToInsert.toList

  /** The statement is a SELECT (only a SELECT can be read as a stream). */
  private[mongodb] def isSelect: Boolean = sqlCommandType == SQLCommandType.Select

  /** The statement returns rows (a query, SHOW TABLES/DATABASES and EXECUTE/CALL); every other statement has an update count. */
  private[mongodb] def returnsRows: Boolean =
    sqlCommandType == SQLCommandType.Select || sqlCommandType == SQLCommandType.ShowTables || sqlCommandType == SQLCommandType.ShowDatabases ||
      sqlCommandType == SQLCommandType.Execute

  /** GROUP BY or DISTINCT: an empty input gives no row. */
  private[mongodb] def hasGroupingColumns: Boolean = groupsByColumns

  /** The pipeline stages built for the query. */
  private[mongodb] def getAggregatePipeline: List[Document] = aggregatePipeline.toList

  /** The pipeline stages including the stages of the run options (`excludeUnselectedId`). */
  private[mongodb] def getAggregatePipeline(excludeUnselectedId: Boolean): List[Document] = buildPipeline(excludeUnselectedId, 0)

  // the stages of the query, a further $limit for maxRows and, for a SELECT that does not select _id, the removal of _id as last stage
  private def buildPipeline(excludeUnselectedId: Boolean, maxRows: Int): List[Document] = {
    val limited = if (maxRows > 0) aggregatePipeline.toList :+ Document("$limit" -> maxRows) else aggregatePipeline.toList
    if (excludeUnselectedId && sqlCommandType == SQLCommandType.Select && !selectsField("_id")) limited :+ Document("$project" -> Document("_id" -> 0))
    else limited
  }

  /** The labels of the count(...) columns, which are 0 for an empty input without GROUP BY. */
  private[mongodb] def getCountColumns: List[String] = countLabels.toList

  private def getUpdateOrDeleteFilter: Bson = {
    updateOrDeleteFilter.getOrElse(Map.empty).toMap
  }

  private def convertValue(expression: Expression): Any = {
    expression match {
      case e: net.sf.jsqlparser.expression.LongValue   => e.getValue
      case e: net.sf.jsqlparser.expression.DoubleValue => e.getValue
      case e: net.sf.jsqlparser.expression.StringValue =>
        e.getNotExcapedValue
      case e: net.sf.jsqlparser.expression.BooleanValue   => e.getValue
      case e: net.sf.jsqlparser.expression.DateValue      => e.getValue
      case e: net.sf.jsqlparser.expression.TimeValue      => e.getValue
      case e: net.sf.jsqlparser.expression.TimestampValue => e.getValue
      case e: net.sf.jsqlparser.expression.DateTimeLiteralExpression if e.getType != net.sf.jsqlparser.expression.DateTimeLiteralExpression.DateTime.TIME =>
        dateTimeLiteralToDate(e.getValue.stripPrefix("'").stripSuffix("'"))
      case _: net.sf.jsqlparser.expression.NullValue => null
      case e: Concat                                 => Map("$concat" -> List(convertValue(e.getLeftExpression), convertValue(e.getRightExpression)))
      case t: net.sf.jsqlparser.expression.TimeKeyExpression =>
        t.getStringValue.toUpperCase match {
          case "CURRENT_TIMESTAMP" => new Date()
          case "NOW"               => new Date()
          case _                   => t.getStringValue
        }
      case e: net.sf.jsqlparser.schema.Column =>
        // the parser splits a quoted "x.y" at the dot: the whole quoted text is the value, a bare b.c keeps the last part
        val raw    = e.getColumnName
        val full   = e.getFullyQualifiedName
        val quoted = full.nonEmpty && "\"`[".contains(full.head)
        val name   = if (quoted) unquoteParts(full) else unquoteName(raw)
        // a quoted value stays text, only a bare word is converted to a number or boolean
        if (name != raw) name else Try(name.toInt).toOption.getOrElse(Try(name.toBoolean).toOption.getOrElse(name))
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
      case e: net.sf.jsqlparser.expression.JdbcNamedParameter =>
        structuredParameters.getOrElse(e.getName, throw new StructuredParameterException(s"unknown parameter <:${e.getName}>"))
      case _ =>
        throw new IllegalArgumentException("not supported value type")
    }
  }

  // the sign of a number literal (`-5`) is a SignedExpression around the number; a value that is no number keeps its old behaviour (the sign is ignored)
  private def negate(value: Any): Any = value match {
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

  private def negateDecimal128(d: org.bson.types.Decimal128): org.bson.types.Decimal128 = {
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
  private def parameterKind(name: String): String = structuredParameters.get(name) match {
    case Some(_: org.bson.BsonDocument) | Some(_: org.bson.BsonArray) | None => "a document or array parameter"
    case Some(_: org.bson.BsonBinary)                                        => "a byte array parameter"
    case _                                                                   => "a bound NaN, Infinity or decimal parameter"
  }

  // a document or array parameter inside an array literal (`[?, 2]`, `[[?], 2]`)
  private def containsPlaceholder(expression: Expression): Boolean = expression match {
    case _: net.sf.jsqlparser.expression.JdbcNamedParameter => true
    case a: ArrayConstructor                                => a.getExpressions.asScala.exists(e => containsPlaceholder(e.asInstanceOf[Expression]))
    case _                                                  => false
  }

  // a placeholder of a document or array parameter in a clause that cannot take it (select list, GROUP BY, ORDER BY, JOIN) would become a field name
  private def rejectPlaceholders(clause: String, text: Option[String], scalarsAllowed: Boolean = false): Unit = {
    if (structuredParameters.nonEmpty) {
      text.foreach {
        t =>
          // quoted text and quoted names are no placeholders
          val unquoted = "'[^']*+(?:''[^']*+)*+'|\"[^\"]*+(?:\"\"[^\"]*+)*+\"|`[^`]*`".r.replaceAllIn(t, "")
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
  private def scalarParameter(name: String): Option[org.bson.BsonValue] = structuredParameters.get(name).filter {
    case _: org.bson.BsonDouble | _: org.bson.BsonDecimal128 => true
    case _                                                    => false
  }

  // the text of a double or decimal parameter as Java prints it (a decimal keeps its scale: 1.50)
  private def scalarParameterText(value: org.bson.BsonValue): String = value match {
    case d: org.bson.BsonDecimal128 => d.getValue.toString
    case d: org.bson.BsonDouble     => d.getValue.toString
    case other                      => other.toString
  }

  // LIMIT and OFFSET take a number: a document or array parameter is rejected with a clear message, a decimal or double is converted when it is an integer
  private def convertScalarValue(expression: Expression): Any = {
    expression match {
      case p: net.sf.jsqlparser.expression.JdbcNamedParameter if scalarParameter(p.getName).isDefined =>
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
      case p: net.sf.jsqlparser.expression.JdbcNamedParameter =>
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

  private def isIntegral(n: java.lang.Number): Boolean = n match {
    case _: java.lang.Long | _: java.lang.Integer | _: java.lang.Short | _: java.lang.Byte => true
    case _                                                                                 => false
  }

  // values without time zone offset are interpreted in the default time zone like SQL TIMESTAMP without time zone in JDBC
  private def dateTimeLiteralToDate(value: String): Date = {
    val isoValue = value.trim.replace(' ', 'T')
    val instant = Try(OffsetDateTime.parse(isoValue).toInstant)
      .orElse(Try(LocalDateTime.parse(isoValue).atZone(ZoneId.systemDefault()).toInstant))
      .orElse(Try(LocalDate.parse(isoValue).atStartOfDay(ZoneId.systemDefault()).toInstant))
      .getOrElse(throw new IllegalArgumentException(s"not supported date value <$value>"))
    Date.from(instant)
  }

  // the value of a comparison in WHERE and HAVING: `||` and CONCAT(...) of literals are the concatenated text (3.3.7 compared with the document {"$concat": [...]}
  // and never matched), a column or placeholder is rejected; every other value is converted as before
  private def convertFilterValue(expression: Expression): Any = expression match {
    case c if isConcat(c)                               => concatFilterText(c)
    case _: SqlFunction | _: TrimFunction               => throw new InvalidStatementException("functions in WHERE are not supported, compare a column with a value")
    case p: ParenthesedExpressionList[?] if p.size == 1 => convertFilterValue(p.get(0).asInstanceOf[Expression])
    case other                                          => convertValue(other)
  }

  // the text of a concatenation in WHERE and HAVING; a NULL argument is rejected (`code = ? || '-x'` with a null parameter would match every document without the field)
  private def concatFilterText(expression: Expression): String =
    convertStoredValue(expression, columnsAllowed = false) match {
      case text: String => text
      case _            => throw new InvalidStatementException("CONCAT or || in WHERE/HAVING evaluates to NULL (a NULL argument); use IS NULL")
    }

  private def unwrapSingle(expression: Expression): Expression = expression match {
    case p: ParenthesedExpressionList[?] if p.size == 1 => unwrapSingle(p.get(0).asInstanceOf[Expression])
    case other                                          => other
  }

  // two literals (numbers, also signed, or strings) compared with each other are a constant (in WHERE and HAVING); numbers compare as numbers, strings by their
  // UTF-8 bytes (like the default collation of MongoDB), values of different types are never equal and never ordered (BSON type order is not mirrored)
  private def constantComparison(ex: Expression): Option[Boolean] = {
    def number(e: Expression): Option[BigDecimal] = e match {
      case l: net.sf.jsqlparser.expression.LongValue   => Some(BigDecimal(l.getStringValue))
      // the text of the literal keeps values beyond the double range (1e400); a text that is no number is not folded
      case d: net.sf.jsqlparser.expression.DoubleValue => scala.util.Try(BigDecimal(d.toString)).toOption
      case _                                           => None
    }
    def literal(e: Expression): Option[Either[BigDecimal, String]] = unwrapSingle(e) match {
      case s: net.sf.jsqlparser.expression.StringValue => Some(Right(s.getNotExcapedValue))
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
    def compare(b: net.sf.jsqlparser.expression.BinaryExpression, test: Int => Boolean, differentTypes: Boolean): Option[Boolean] =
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
  private def isNegatableOperatorMap(value: Any): Boolean = value match {
    case m: scala.collection.Map[_, _] => m.nonEmpty && m.keys.forall(k => k.toString.startsWith("$") && k != "$not")
    case _                             => false
  }

  // the nesting depth of the WHERE conditions (NOT and parentheses count, a chain of the same operator is flat)
  private var whereDepth: Int = 0

  private def parseWhere(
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

  // SQL LIMIT 0 returns no rows, MongoDB rejects $limit 0
  private def limitStage(rowCount: Expression): Map[String, Any] =
    convertScalarValue(rowCount) match {
      case n: java.lang.Number if n.longValue() == 0 => Map("$match" -> Map("$expr" -> false))
      case other                                    => Map("$limit" -> other)
    }

  // the operands of a chain of the same operator in the order of the SQL, found iteratively (no recursion per term)
  private def flattenChain(ex: Expression, isSameOperator: Expression => Boolean, statementToIgnore: List[Expression]): List[Expression] = {
    val operands = ArrayBuffer[Expression]()
    val pending  = mutable.Stack[Expression](ex)
    while (pending.nonEmpty) {
      val current = pending.pop()
      if (isSameOperator(current) && !statementToIgnore.exists(_ eq current)) {
        val binary = current.asInstanceOf[net.sf.jsqlparser.expression.BinaryExpression]
        pending.push(binary.getRightExpression)
        pending.push(binary.getLeftExpression)
      }
      else operands += current
    }
    operands.toList
  }

  private def parseOperand(operand: Expression, statementToIgnore: List[Expression], path: Expression => String): mutable.Map[String, Any] = {
    val result = mutable.Map[String, Any]()
    parseWhere(operand, result, statementToIgnore, path)
    result
  }

  private def parseWhereNode(
    ex: Expression,
    queryMap: mutable.Map[String, Any],
    statementToIgnore: List[Expression],
    rawPath: Expression => String = _.toString
  ): Unit = {
    // a document or array parameter as the left side (column) would become a field name
    val path: Expression => String = {
      e =>
        e match {
          case p: net.sf.jsqlparser.expression.JdbcNamedParameter =>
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
        case b: net.sf.jsqlparser.expression.BinaryExpression if b.getLeftExpression.isInstanceOf[net.sf.jsqlparser.expression.JdbcNamedParameter] =>
          val name = b.getLeftExpression.asInstanceOf[net.sf.jsqlparser.expression.JdbcNamedParameter].getName
          throw new StructuredParameterException(s"${parameterKind(name)} is only supported as the value on the right side of a comparison (column = ?)")
        case _ =>
      }
      ex match {
        case e: EqualsTo =>
          queryMap.put(path(e.getLeftExpression), Map("$eq" -> convertFilterValue(e.getRightExpression)))
        case e: NotEqualsTo =>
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
        case e: ParenthesedExpressionList[Expression] =>
          e.asScala.foreach(
            ex => parseWhere(ex, queryMap, statementToIgnore, path)
          )
        case e: InExpression =>
          val value = e.getRightExpression match {
            case l: ParenthesedExpressionList[Expression] => l.asScala.map(convertFilterValue)
            case i: Any                                   => throw new IllegalArgumentException(s"${i.getClass.getSimpleName} not supported")
          }
          val functionName = if (e.isNot) "$nin" else "$in"
          queryMap.put(path(e.getLeftExpression), Map(functionName -> value))
        case e: LikeExpression =>
          val pattern = unwrapSingle(e.getRightExpression) match {
            case s: net.sf.jsqlparser.expression.StringValue => s.getNotExcapedValue
            case c if isConcat(c)                             => concatFilterText(c)
            case other =>
              throw new IllegalArgumentException(
                s"LIKE requires a string literal on the right-hand side, but found ${other.getClass.getSimpleName} '$other'; columns, functions and other expressions are not supported"
              )
          }
          val escape = Option(e.getEscape).map {
            case s: net.sf.jsqlparser.expression.StringValue if s.getNotExcapedValue.length == 1 => s.getNotExcapedValue.charAt(0)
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

  /**
    * The stage that renames internal fields to their labels (a label with a dot cannot be a field name of $addFields / $project). Only MongoDB 4.4
    * operators: the row without the internal fields is concatenated with the (field, label) pairs of the fields that exist, so a missing internal
    * field leaves the row unchanged. The renamed fields come last in the row, in the given order.
    */
  private def renameStage(renames: List[(String, String)]): Map[String, Any] = {
    val internalFields = renames.map(_._1)
    val kept = Map(
      "$filter" -> Map(
        "input" -> Map("$objectToArray" -> "$$ROOT"),
        "as"    -> "entry",
        "cond"  -> Map("$not" -> List(Map("$in" -> List("$$entry.k", internalFields))))
      )
    )
    val renamed = Map(
      "$filter" -> Map(
        "input" -> renames.map {
          case (field, label) => Map("k" -> Map("$literal" -> label), "v" -> ("$" + field))
        },
        "as"   -> "pair",
        "cond" -> Map("$ne" -> List(Map("$type" -> "$$pair.v"), "missing"))
      )
    )
    Map("$replaceRoot" -> Map("newRoot" -> Map("$arrayToObject" -> Map("$concatArrays" -> List(kept, renamed)))))
  }

  private def convertSelectStatement(select: Select): Unit = {
    select.getSelectBody match {
      case plainSelect: PlainSelect =>
        val selectItems   = Option(plainSelect.getSelectItems).map(_.asScala).getOrElse(List.empty)
        val maybeDistinct = Option(plainSelect.getDistinct)
        rejectPlaceholders("the select list", Option(plainSelect.getSelectItems).map(_.toString), scalarsAllowed = true)
        rejectPlaceholders("GROUP BY", Option(plainSelect.getGroupBy).map(_.toString))
        rejectPlaceholders("ORDER BY", Option(plainSelect.getOrderByElements).map(_.toString))
        rejectPlaceholders("JOIN", Option(plainSelect.getJoins).map(_.toString))

        // DISTINCT groups by the selected columns: a computed expression cannot be such a key
        if (maybeDistinct.nonEmpty && selectItems.exists(sI => isComputedExpression(unwrapSingle(sI.getExpression.asInstanceOf[Expression])))) {
          throw new IllegalArgumentException("DISTINCT is not supported with functions or arithmetic in the select list")
        }
        selectItems.foreach(
          sI => {
            val item = unwrapSingle(sI.getExpression.asInstanceOf[Expression])
            if (containsFunctionCall(item)) {
              functionInSelect = maybeDistinct.isEmpty
            }
            // an aggregate function (also inside a function or arithmetic) makes the query one group
            if (aggregatesIn(item).nonEmpty) {
              keepOneDocument = maybeDistinct.isEmpty
            }
            sI match {
              case se: SelectItem[Expression] =>
                val expressionName = se.getExpression.toString
                Option(se.getAlias).map(a => unquoteName(a.getName)).filter(_.startsWith("$")).foreach {
                  _ => throw new InvalidStatementException("an output label must not start with $")
                }
                // the same label as labelOfItem (a parenthesis around the item is no part of it)
                val keyFromSelect =
                  Option(se.getAlias).map(a => unquoteName(a.getName)).getOrElse(if (item.isInstanceOf[Column]) unquoteParts(item.toString) else item.toString)
                if (keyFromSelect != "*" && !keyFromSelect.endsWith(".*")) {
                  keysFromSelect += keyFromSelect
                }
                if (expressionName == "*" || expressionName.endsWith(".*")) {
                  selectsAllColumns = true
                }
            }
          }
        )
        val aliasList = ArrayBuffer[String]()
        sqlCommandType = SQLCommandType.Select
        def convertFromItemToTable(fromItem: FromItem): Table = fromItem match {
          // keep the parsed table: new Table(String) re-quotes `a`.`b` wrongly; the fully qualified name has no alias
          case t: Table => t
          case other    => convertOtherFromItem(other)
        }
        def convertOtherFromItem(fromItem: FromItem): Table = {
          val tableName = Option(fromItem.getAlias)
            .map(
              a => fromItem.toString.replace(a.toString, "")
            )
            .getOrElse(fromItem)
            .toString
          new Table(tableName)
        }
        sqlTable = convertFromItemToTable(plainSelect.getFromItem)
        alias = Option(plainSelect.getFromItem.getAlias).map(
          alias => {
            val aliasName = unquoteName(alias.getName)
            aliasList += aliasName
            aggregatePipeline += Map("$project" -> Map("_id" -> 0, aliasName -> "$$ROOT"))
            aliasName
          }
        )
        val baseAliased = alias.nonEmpty
        // an unaliased base table of a join is addressed by its table name like an alias
        if (alias.isEmpty && Option(plainSelect.getJoins).exists(!_.isEmpty)) {
          val tableAlias = unquoteName(sqlTable.getName.trim)
          alias = Some(tableAlias)
          aliasList += tableAlias
          aggregatePipeline += Map("$project" -> Map("_id" -> 0, tableAlias -> "$$ROOT"))
        }
        val matchedJoinStatements                  = ArrayBuffer[Expression]()
        val joinNames                              = ArrayBuffer[String]()
        val baseTableName                          = unquoteName(sqlTable.getName.trim)
        // the parts of the qualified name of an unaliased base table (`db.people`): the full name is a qualifier like the table name
        val baseFullParts = if (baseAliased) List.empty[String] else splitName(sqlTable.getFullyQualifiedName).map(unquoteName)
        def stripBaseSchema(parts: List[String]): List[String] =
          if (baseFullParts.size > 1 && parts.size > baseFullParts.size && parts.zip(baseFullParts).forall(p => p._1.equalsIgnoreCase(p._2))) baseTableName :: parts.drop(baseFullParts.size)
          else parts
        // table names that have an alias are no qualifiers any more
        val aliasedTableNames = ArrayBuffer[String]()
        if (baseAliased) aliasedTableNames += baseTableName
        var usesMergedRow = false
        // The column resolver of every clause (select list, ON, WHERE, GROUP BY, aggregate arguments, HAVING, ORDER BY).
        // Returns the document path before any $group and whether the column was qualified by a table or alias.
        // - single table without alias: the row is the document, `people.col` and `col` are `col`
        // - alias or join: every table is nested under its alias (or table name); `t.col` is `t.col`,
        //   an unqualified `col` is `alias.col` for a single table and the merged row of all tables in FROM order
        //   (a later table wins on the same field name, like `*`) for a join
        // - a dotted name whose prefix is no table or alias is a nested field (`address.city`)
        // - a table name used after it got an alias is an error
        // a part that is empty or starts with $ would be an operator or a variable in a field path
        def rejectInvalidParts(parts: List[String]): Unit =
          if (parts.exists(part => part.isEmpty || part.startsWith("$"))) {
            concatReject(s"the column <${parts.mkString(".")}> is not a valid field path")
          }
        def resolveColumn(name: String, tables: Seq[String]): (String, Boolean) = {
          // every part is unquoted ("people".name, "address"."city"); only the first part is compared with a table or alias
          val parts     = stripBaseSchema(splitName(name).map(unquoteName))
          rejectInvalidParts(parts)
          val dot       = parts.size > 1
          val qualifier = if (dot) parts.head else ""
          val rest      = parts.tail.mkString(".")
          val plain     = parts.mkString(".")
          tables.find(_.equalsIgnoreCase(qualifier)) match {
            case Some(table) => (table + "." + rest, true)
            case None =>
              if (dot && alias.isEmpty && qualifier.equalsIgnoreCase(baseTableName)) (rest, true)
              else if (dot && aliasedTableNames.exists(_.equalsIgnoreCase(qualifier))) throw new IllegalArgumentException(s"unknown table or alias $qualifier")
              else if (alias.isEmpty) (plain, false)
              else if (joinNames.isEmpty) (alias.get + "." + plain, false)
              else {
                usesMergedRow = true
                (MergedRowField + "." + plain, false)
              }
          }
        }
        def columnPath(expression: Expression): String =
          expression match {
            case c: Column => resolveColumn(c.toString, alias.toList ++ joinNames)._1
            case other     => other.toString
          }
        Option(plainSelect.getJoins)
          .map(_.asScala)
          .getOrElse(List.empty)
          .foreach(
            join => {
              var lookupMap = Map[String, Any]()
              // the collection of the joined table from its parsed name (unquoted, no alias; a single quote is dropped like in getCollection)
              val joinCollection = join.getRightItem match {
                case t: Table =>
                  if (t.getSchemaName != null) {
                    throw new InvalidStatementException("a JOIN on a collection of another database is not supported, $lookup reads collections of the same database")
                  }
                  splitName(t.getFullyQualifiedName).map(part => unquoteName(part.trim).replace("'", "")).mkString(".")
                case _: net.sf.jsqlparser.statement.select.ParenthesedSelect =>
                  throw new InvalidStatementException("a subquery in JOIN is not supported")
                case other => unquoteParts(Option(other.getAlias).fold(other.toString)(a => other.toString.replace(a.toString, "")).trim)
              }
              join.getRightItem.getAlias match {
                case null =>
                  lookupMap += "from" -> joinCollection
                  lookupMap += "as"   -> joinCollection
                case _ =>
                  lookupMap += "from" -> joinCollection
                  lookupMap += "as"   -> unquoteName(join.getRightItem.getAlias.getName)
                  aliasedTableNames += (join.getFromItem match {
                    case t: Table => unquoteName(t.getName.trim)
                    case _        => unquoteName(lookupMap("from").toString.trim)
                  })
              }
              val joinName             = lookupMap("as").toString
              val earlierTables        = alias.toList ++ joinNames
              joinNames += joinName
              // the field of a column qualified by a table (quotes removed, qualifier matched ignoring case): "j""k".pid is pid for the table j"k
              def fieldOf(c: Column, table: String): Option[String] = {
                val fieldParts = stripBaseSchema(splitName(c.getFullyQualifiedName).map(unquoteName))
                rejectInvalidParts(fieldParts)
                val text = fieldParts.mkString(".")
                if (text.length > table.length + 1 && text.regionMatches(true, 0, table + ".", 0, table.length + 1)) Some(text.substring(table.length + 1))
                else None
              }

              if (join.getOnExpressions != null && !join.getOnExpressions.isEmpty) {
                join.getOnExpressions.asScala.foreach(
                  e => {
                    val equalsTo = e.asInstanceOf[EqualsTo]
                    aliasList += joinName
                    // one side is a column of the joined table, the other a qualified column of an earlier table
                    val (joinSide, otherSide) = List(equalsTo.getLeftExpression, equalsTo.getRightExpression).partition {
                      case c: Column => fieldOf(c, joinName).isDefined
                      case _         => false
                    }
                    val localField = otherSide match {
                      case List(c: Column) => Some(resolveColumn(c.toString, earlierTables)).filter(_._2).map(_._1)
                      case _               => None
                    }
                    (joinSide, localField) match {
                      case (List(foreign: Column), Some(local)) =>
                        lookupMap += "localField"   -> local
                        lookupMap += "foreignField" -> fieldOf(foreign, joinName).getOrElse("")
                      case _ =>
                        throw new IllegalArgumentException("join on expression must contain collection and lookup collection")
                    }
                  }
                )
              }
              else {
                // comma join: every `a.x = b.y` of the WHERE clause (AND only) that compares a column of the joined table with a qualified
                // column of an earlier table is a condition of this lookup, in either order; it is not part of the $match
                def qualifiedBy(c: Column, table: String): Boolean = fieldOf(c, table).isDefined
                val conditions = findEqualStatements(plainSelect.getWhere).toList.flatMap {
                  stmt =>
                    (stmt.getLeftExpression, stmt.getRightExpression) match {
                      case (l: Column, r: Column) =>
                        def earlier(c: Column) = earlierTables.exists(qualifiedBy(c, _))
                        if (qualifiedBy(l, joinName) && earlier(r)) Some((stmt, r, l))
                        else if (qualifiedBy(r, joinName) && earlier(l)) Some((stmt, l, r))
                        else None
                      case _ => None
                    }
                }
                matchedJoinStatements ++= conditions.map(_._1)
                lookupMap += "let" -> conditions.zipWithIndex.map {
                  case ((_, local, _), i) => s"localVariable$i" -> ("$" + resolveColumn(local.toString, earlierTables)._1)
                }.toMap
                val matches = conditions.zipWithIndex.map {
                  case ((_, _, foreign), i) => Map("$eq" -> List("$$localVariable" + i, "$" + fieldOf(foreign, joinName).getOrElse("")))
                }
                // without a condition the comma join is a cross join
                lookupMap += "pipeline" -> (if (matches.isEmpty) List.empty else List(Map("$match" -> Map("$expr" -> Map("$and" -> matches)))))
              }

              if (!aliasList.contains(lookupMap("as").toString)) {
                aliasList += lookupMap("as").toString
              }
              aggregatePipeline += Map("$lookup" -> lookupMap)
              aggregatePipeline += Map("$unwind" -> Map("path" -> s"$$${lookupMap("as")}", "preserveNullAndEmptyArrays" -> false))
            }
          )
        // a merged row of all tables is added here when an unqualified column of a join is used (see resolveColumn)
        val rowStageIndex = aggregatePipeline.size
        // a function on the left side of a WHERE comparison would be a field named like the call and match nothing
        def wherePath(expression: Expression): String = {
          val unwrapped = unwrapSingle(expression)
          rejectExpressionInWhere(unwrapped)
          columnPath(unwrapped)
        }
        Option(plainSelect.getWhere).foreach {
          where =>
            val filterQuery = mutable.Map[String, Any]()
            parseWhere(where, filterQuery, matchedJoinStatements.toList, wherePath)
            aggregatePipeline += Map("$match" -> filterQuery)
        }
        val maybeGroupByElement = Option(plainSelect.getGroupBy)
        def isAllColumns(item: Any): Boolean = item.toString.equalsIgnoreCase("*") || item.toString.endsWith(".*")
        val hasAllColumns = selectItems.exists(
          i => isAllColumns(i)
        )
        val qualifiers = ((if (baseFullParts.size > 1) List(baseFullParts.mkString(".")) else List.empty[String]) ++ alias.toList ++ List(baseTableName) ++ joinNames).filter(_.nonEmpty)
        def isStar(se: SelectItem[?]): Boolean = isAllColumns(se)
        // `distinct(name)` selects the column name
        def itemExpression(se: SelectItem[?]): Expression = unwrapSingle(se.getExpression.asInstanceOf[Expression])
        def isFunction(expression: Expression): Boolean = expression.isInstanceOf[net.sf.jsqlparser.expression.Function]
        def isComputedItem(se: SelectItem[?]): Boolean = isComputedExpression(itemExpression(se))
        // GROUP BY, DISTINCT (grouped by the selected columns) and aggregate functions without GROUP BY group the rows
        val grouped = maybeGroupByElement.nonEmpty || maybeDistinct.nonEmpty || keepOneDocument || plainSelect.getHaving != null
        // no fallback row in the JDBC statement: a HAVING decides about the single group of an aggregate query (see the $facet below)
        groupsByColumns = maybeGroupByElement.nonEmpty || maybeDistinct.nonEmpty || plainSelect.getHaving != null
        // an aggregate without GROUP BY and DISTINCT returns at most one row: its whole ORDER BY cannot change the order and is
        // ignored (as in 3.3.7), whatever it contains; HAVING is still validated
        val singleRow = maybeGroupByElement.isEmpty && maybeDistinct.isEmpty && grouped
        if (grouped && hasAllColumns) {
          selectItems.find(se => !isStar(se) && !se.getExpression.isInstanceOf[Column]).foreach {
            se => throw new IllegalArgumentException(s"expression '${se.getExpression}' next to * is not supported, select columns or aliased columns only")
          }
          throw new IllegalArgumentException("* cannot be combined with GROUP BY, DISTINCT or aggregate functions")
        }
        // without grouping every item is a column, a function or arithmetic expression, or a literal (the grouped items are checked below)
        if (!grouped) {
          selectItems.filterNot(isStar(_)).foreach {
            se =>
              itemExpression(se) match {
                case _: Column => ()
                case e if isComputedExpression(e) => ()
                case other => selectReject(s"${constructName(other)} is not supported in the select list")
              }
          }
        }
        def labelOf(expression: Expression): String =
          if (expression.isInstanceOf[Column]) selectLabel(unquoteParts(expression.toString), qualifiers) else expression.toString
        def labelOfItem(se: SelectItem[?]): String = Option(se.getAlias).map(a => unquoteName(a.getName)).getOrElse(labelOf(itemExpression(se)))
        // `t.*` expands to the fields of t only: the nested document of the base alias or the joined collection
        def expandTable(qualifier: String): Any = {
          val joined = (alias.toList ++ joinNames).find(_.equalsIgnoreCase(unquoteName(qualifier)))
          joined match {
            case Some(name) => "$" + name
            case None =>
              if (unquoteName(qualifier).equalsIgnoreCase(baseTableName) && alias.isEmpty) "$$ROOT"
              else throw new IllegalArgumentException(s"unknown table or alias $qualifier in select list")
          }
        }
        // with an alias or a join a column that names no table is read from its resolved path and copied to its label
        def rowResolved(expression: Expression): Boolean =
          alias.nonEmpty && !grouped && (expression match {
            case c: Column => !resolveColumn(c.toString, alias.toList ++ joinNames)._2
            case _         => false
          })
        // the keys: the GROUP BY columns, with DISTINCT the selected columns (DISTINCT with GROUP BY and without aggregates:
        // the selected GROUP BY columns, so an unselected GROUP BY column does not split the rows)
        val selectedColumns = selectItems.toList.map(itemExpression).filterNot(isFunction).distinctBy(columnPath)
        maybeGroupByElement.foreach {
          groupBy =>
            groupBy.getGroupByExpressionList.getExpressions.asScala.toList.map(e => unwrapSingle(e)).foreach {
              case _: Column => ()
              case e if isLiteralValue(e) => selectReject("positions and literals are not supported in GROUP BY, group by a column")
              case _ => selectReject("expressions in GROUP BY are not supported, group by a column")
            }
        }
        val keyExpressions: List[Expression] = maybeGroupByElement.map(_.getGroupByExpressionList.getExpressions.asScala.toList.map(e => unwrapSingle(e))) match {
          case Some(groupBy) if maybeDistinct.nonEmpty && !selectItems.exists(se => isFunction(itemExpression(se))) =>
            selectedColumns.foreach {
              c =>
                if (!groupBy.exists(g => columnPath(g) == columnPath(c))) {
                  throw new IllegalArgumentException(s"column '$c' must be in GROUP BY or inside an aggregate function")
                }
            }
            selectedColumns
          case Some(groupBy)                     => groupBy
          case None if maybeDistinct.nonEmpty    => selectedColumns
          case None                              => List.empty
        }
        // group key field after $group -> resolved path before $group; a key keeps its plain name unless that name
        // is used by another key, contains a dot or is `_id`, then it gets a generated field name
        val groupKeys: List[(String, String)] = {
          val labels = keyExpressions.map(labelOf)
          keyExpressions.zip(labels).zipWithIndex.map {
            case ((g, label), i) =>
              val plain = label != "_id" && !label.contains('.') && labels.count(_.equalsIgnoreCase(label)) == 1
              (if (plain) label else s"$GroupKeyPrefix$i") -> columnPath(g)
          }
        }
        // the field of a group key after $group: a column is matched by its resolved path
        def groupKeyOf(expression: Expression): Option[String] =
          expression match {
            case c: Column if groupKeys.nonEmpty =>
              val path = columnPath(c)
              groupKeys.find(_._2 == path).map(_._1)
            case _ => None
          }
        // ORDER BY and HAVING: a select alias names its item (the output column wins over a source column of the same name)
        val selectAliases: Map[String, Expression] =
          selectItems.toList.flatMap(se => Option(se.getAlias).map(a => unquoteName(a.getName).toLowerCase -> itemExpression(se))).toMap
        def aliasTarget(expression: Expression): Expression =
          unwrapSingle(expression) match {
            // the parser splits a dot inside quotes ("p.q" is the qualified column p.q), so a column with a dot is never an alias
            case c: Column if !c.toString.contains(".") => selectAliases.getOrElse(unquoteName(c.toString).toLowerCase, c)
            case other                                  => other
          }
        // The functions and the arithmetic of the select list are computed in one $addFields stage (after $group): every distinct
        // expression gets an internal field, the output column is a copy of it under its label. A function or arithmetic expression of
        // ORDER BY that is not selected is computed too (the final $project drops its field); the same expression (by its normalized text) is one field.
        val orderTargets: List[Expression] =
          Option(plainSelect.getOrderByElements).filterNot(_ => singleRow).map(_.asScala.toList).getOrElse(List.empty).map(e => aliasTarget(e.getExpression))
        // a signed literal (ORDER BY -1, -(-1), -'x') is a position like ORDER BY 1; checked here, not in isLiteralValue, so SELECT -1 stays a constant column
        def isSignedNumber(e: Expression): Boolean = e match {
          case s: SignedExpression =>
            val inner = unwrapSingle(s.getExpression)
            isLiteralValue(inner) || isSignedNumber(inner)
          case _ => false
        }
        // a position (ORDER BY 1) or a literal (also NULL) sorts by no field: it is rejected instead of ignored (also when the ORDER BY of an aggregate query is not used);
        // the raw element is checked, a label that stands for a literal (SELECT 'x' AS k ... ORDER BY k) is a column
        Option(plainSelect.getOrderByElements).map(_.asScala.toList).getOrElse(List.empty).map(e => unwrapSingle(e.getExpression)).find(e => isLiteralValue(e) || isSignedNumber(e)).foreach {
          _ => selectReject("positions and literals are not supported in ORDER BY, order by a column")
        }
        // an aggregate needs a group: without grouping it would sort by a field named like the call
        orderTargets.find(e => aggregatesIn(e).nonEmpty).foreach {
          e => if (!grouped) selectReject(s"an aggregate function in ORDER BY needs GROUP BY or an aggregate select list, '$e' is not supported here")
        }
        def isOrderComputed(e: Expression): Boolean = isComputedExpression(e) && !isLiteralValue(e)
        val computedExpressions: List[Expression] = (selectItems.toList.map(itemExpression).filter(isComputedExpression) ++ orderTargets.filter(isOrderComputed)).distinctBy(expressionKey)
        val computedFields: Map[String, String] = computedExpressions.zipWithIndex.map { case (e, i) => expressionKey(e) -> s"$ComputedPrefix$i" }.toMap
        def computedField(expression: Expression): Option[String] = if (isComputedExpression(expression)) computedFields.get(expressionKey(expression)) else None
        // the aggregate functions of a HAVING condition
        def functionsIn(expression: Expression): List[net.sf.jsqlparser.expression.Function] =
          aliasTarget(expression) match {
            case f: net.sf.jsqlparser.expression.Function if isConcat(f) =>
              Option(f.getParameters).map(_.asScala.toList.map(_.asInstanceOf[Expression])).getOrElse(List.empty).flatMap(a => functionsIn(a))
            case f: net.sf.jsqlparser.expression.Function                    => List(f)
            case b: net.sf.jsqlparser.expression.BinaryExpression           => functionsIn(b.getLeftExpression) ++ functionsIn(b.getRightExpression)
            case n: NotExpression                                           => functionsIn(n.getExpression)
            case b: Between                                                 => functionsIn(b.getLeftExpression)
            case i: InExpression                                            => functionsIn(i.getLeftExpression)
            case i: IsNullExpression                                        => functionsIn(i.getLeftExpression)
            case p: ParenthesedExpressionList[?]                            => p.asScala.toList.flatMap(e => functionsIn(e))
            case _                                                          => List.empty
          }
        // every aggregate of the query (select list, HAVING, ORDER BY), matched by its text with lower case function names (the column names keep their case); its field after $group
        // is its text, or a generated name when the text contains a dot (not allowed in a field name)
        val aggregates: List[net.sf.jsqlparser.expression.Function] =
          if (!grouped) List.empty
          else
            (selectItems.toList.map(itemExpression).flatMap(aggregatesIn) ++ orderTargets.filter(isOrderComputed).flatMap(aggregatesIn) ++
              (Option(plainSelect.getHaving).toList.flatMap(functionsIn) ++ orderTargets).collect {
                // a selected function or arithmetic expression (also by its alias) is computed, not an aggregate
                case f: net.sf.jsqlparser.expression.Function if computedField(f).isEmpty => f
              }).distinctBy(expressionKey)
        // only aggregate functions can be evaluated after grouping, other functions of HAVING and ORDER BY (lower(name), ...) are rejected
        aggregates.find(f => !AggregateAccumulators.contains(f.getName.toLowerCase)).foreach {
          f => throw new IllegalArgumentException(s"function '$f' is not an aggregate function and is not supported with GROUP BY, DISTINCT, HAVING or aggregate functions")
        }
        val aggregateFields: Map[String, String] = aggregates.zipWithIndex.map {
          case (f, i) => expressionKey(f) -> (if (f.toString.contains(".")) s"$AggregatePrefix$i" else f.toString)
        }.toMap
        def aggregateField(expression: Expression): String = aggregateFields.getOrElse(expressionKey(expression), expression.toString)
        // the field of a group key or an aggregate after $group
        def groupedField(expression: Expression): Option[String] =
          groupKeyOf(expression).orElse(if (isAggregateFunction(expression)) Some(aggregateField(expression)) else None)
        def outputPath(se: SelectItem[?]): String =
          computedField(itemExpression(se)).getOrElse(
            if (grouped) groupedField(itemExpression(se)).getOrElse(columnPath(itemExpression(se))) else columnPath(itemExpression(se))
          )
        // an aggregate function as $group accumulator, plus the value computed from the collected set for DISTINCT (SQL: NULL is no value):
        // count(*) / count(1) count rows, count(x) the rows where x is not NULL, sum/avg/min/max/... are the accumulator of the same name
        def accumulator(f: net.sf.jsqlparser.expression.Function, field: String): (Any, Option[Any]) = {
          val name = f.getName.toLowerCase
          val arguments: List[Expression] = Option(f.getParameters).map(_.asScala.toList.map(e => unwrapSingle(e))).getOrElse(List.empty)
          arguments match {
            case Nil if name == "count" && !f.isDistinct                                                            => (Map("$sum" -> 1), None)
            case List(a) if name == "count" && !f.isDistinct && (a.toString == "*" || a.isInstanceOf[net.sf.jsqlparser.expression.LongValue]) =>
              (Map("$sum" -> 1), None)
            case List(c: Column) =>
              val path = "$" + columnPath(c)
              if (f.isDistinct && name != "min" && name != "max") {
                val values = Map("$filter" -> Map("input" -> ("$" + field), "cond" -> Map("$ne" -> List("$$this", null))))
                val value = name match {
                  case "count"         => Map("$size" -> values)
                  case "sum" | "avg"   => Map(AggregateAccumulators(name) -> values)
                  case _               => throw new IllegalArgumentException(s"DISTINCT is not supported in the aggregate function '$f'")
                }
                (Map("$addToSet" -> path), Some(value))
              }
              else if (name == "count") {
                (Map("$sum" -> Map("$cond" -> List(Map("$eq" -> List(Map("$ifNull" -> List(path, null)), null)), 0, 1))), None)
              }
              else {
                (Map(AggregateAccumulators(name) -> path), None)
              }
            case _ => throw new IllegalArgumentException(s"aggregate function '$f' needs a column as argument")
          }
        }
        if (grouped) {
          selectItems.foreach {
            se =>
              itemExpression(se) match {
                case c: Column =>
                  if (groupKeyOf(c).isEmpty) {
                    throw new IllegalArgumentException(s"column '$c' must be in GROUP BY or inside an aggregate function")
                  }
                case e if isAggregateFunction(e) =>
                // functions and arithmetic are checked when they are computed
                case e if isComputedExpression(e) =>
                case other =>
                  throw new IllegalArgumentException(s"expression '$other' is not supported with GROUP BY, DISTINCT or aggregate functions")
              }
          }
          val computed     = aggregates.map(f => aggregateField(f) -> accumulator(f, aggregateField(f)))
          val accumulators = computed.map { case (field, (acc, _)) => field -> acc }
          val groupId      = ListMap.from(groupKeys.map { case (field, path) => field -> ("$" + path) })
          val firsts       = groupKeys.map { case (field, path) => field -> Map("$first" -> ("$" + path)) }
          val groupMap     = ListMap[String, Any]("_id" -> groupId) ++ accumulators ++ firsts
          val distinctValues = computed.collect { case (field, (_, Some(value))) => field -> value }
          val groupStages: List[Map[String, Any]] =
            List(Map[String, Any]("$group" -> groupMap)) ++ (if (distinctValues.nonEmpty) List(Map[String, Any]("$addFields" -> ListMap.from(distinctValues))) else Nil)
          if (singleRow && (plainSelect.getHaving != null || computedExpressions.nonEmpty)) {
            // HAVING without GROUP BY: an empty input is one group of the empty aggregate (count 0, every other aggregate NULL) that
            // the HAVING condition decides about; $facet always outputs one document, so the group falls back to that row.
            // The same for a function or arithmetic expression over aggregates (`coalesce(max(age), 0)`, `count(*) * 2`): it is computed on the empty aggregate
            val emptyAggregate = ListMap.from(aggregates.map(f => aggregateField(f) -> (if (f.getName.equalsIgnoreCase("count")) 0 else null)))
            aggregatePipeline += Map("$facet" -> Map("g" -> groupStages))
            aggregatePipeline += Map("$unwind" -> Map("path" -> "$g", "preserveNullAndEmptyArrays" -> true))
            aggregatePipeline += Map("$replaceRoot" -> Map("newRoot" -> Map("$ifNull" -> List("$g", Map("$literal" -> emptyAggregate)))))
          }
          else {
            groupStages.foreach(stage => aggregatePipeline += stage)
          }
        }
        // functions and arithmetic: columns are the resolved path before $group, with $group only a group key (a column outside GROUP BY is
        // not defined for the group), an aggregate function is its accumulator field
        val computedStage: Option[Map[String, Any]] = if (computedExpressions.isEmpty) None
        else {
          val stage = computedExpressions.map {
            item =>
              def column(c: Column): String = {
                if (grouped) {
                  "$" + groupKeyOf(c).getOrElse(selectReject(s"'$item' uses the column '$c' which is not in GROUP BY"))
                }
                else {
                  val path = columnPath(c)
                  // a numeric part is no array index in an aggregation expression
                  if (path.split('.').exists(part => part.nonEmpty && part.forall(ch => ch >= '0' && ch <= '9'))) {
                    selectReject("an array index is not supported in a column of a function or arithmetic in the select list")
                  }
                  "$" + path
                }
              }
              // a number, a boolean or NULL as the whole expression is a literal ($addFields takes a text as a field path)
              val expression = selectCalc(item, column, f => aggregateField(f)).expression match {
                case value if value == null || value.isInstanceOf[Number] || value.isInstanceOf[Boolean] => Map("$literal" -> value)
                case other                                                                               => other
              }
              computedFields(expressionKey(item)) -> expression
          }
          Some(Map("$addFields" -> ListMap.from(stage)))
        }
        // without ORDER BY or HAVING on a computed field the non-grouped query computes the fields after $sort, $skip and $limit (only the returned rows)
        val lateComputed = !grouped && !hasAllColumns && computedStage.nonEmpty && !orderTargets.exists(t => computedField(t).isDefined)
        if (!lateComputed) computedStage.foreach(stage => aggregatePipeline += stage)
        // before $group the resolved path, after $group the field of the group key or aggregate; a computed expression is its internal field
        def orderPath(expression: Expression): String = {
          val target = aliasTarget(expression)
          if (computedField(target).isDefined) computedField(target).get
          else if (grouped) {
            groupedField(target).getOrElse(
              throw new IllegalArgumentException(s"expression '$target' is not supported in ORDER BY or HAVING with GROUP BY, DISTINCT or aggregate functions, use a group column, an aggregate function or an alias")
            )
          }
          else columnPath(target)
        }
        Option(plainSelect.getHaving()).foreach {
          having =>
            val filterQuery = mutable.Map[String, Any]()
            parseWhere(having, filterQuery, List.empty, orderPath)
            aggregatePipeline += Map("$match" -> filterQuery)
        }
        // DISTINCT with GROUP BY and aggregates: the rows are grouped by every GROUP BY column first, then the rows that are equal
        // in all selected output fields collapse (without aggregates the selected GROUP BY columns are the keys, see keyExpressions)
        if (maybeDistinct.nonEmpty && maybeGroupByElement.nonEmpty && selectItems.exists(se => isFunction(itemExpression(se)))) {
          val fields = selectItems.toList.map(outputPath).distinct
          aggregatePipeline += Map(
            "$group" -> (ListMap[String, Any]("_id" -> ListMap.from(fields.map(f => f -> ("$" + f)))) ++ fields.map(f => f -> Map("$first" -> ("$" + f))))
          )
        }
        // with DISTINCT only the selected output exists after $group: ORDER BY must name a selected column, alias or aggregate (standard SQL)
        def selected(expression: Expression): Boolean =
          selectItems.exists {
            se =>
              (itemExpression(se), expression) match {
                case (c: Column, o: Column) => columnPath(c) == columnPath(o)
                case (item, o)              => isFunction(item) && expressionKey(item) == expressionKey(o)
              }
          }
        Option(plainSelect.getOrderByElements).foreach {
          orderBy =>
            if (maybeDistinct.nonEmpty) {
              orderBy.asScala.map(_.getExpression).find(e => !selected(aliasTarget(e))).foreach {
                e => throw new IllegalArgumentException(s"ORDER BY with DISTINCT needs a selected column, '$e' is not selected")
              }
            }
            val elements = if (singleRow) List.empty else orderBy.asScala.toList
            // a column, an aggregate function, a function or arithmetic expression (computed) or a literal; everything else would sort by no field
            orderTargets.foreach {
              case _: Column => ()
              case e if isComputedExpression(e) || isAggregateFunction(e) => ()
              case other => selectReject(s"${constructName(other)} is not supported in ORDER BY")
            }
            val keys = elements.map(e => orderPath(e.getExpression) -> (if (e.isAsc) 1 else -1))
            // in ORDER BY order, the first occurrence of a field decides
            if (keys.nonEmpty) aggregatePipeline += Map("$sort" -> ListMap.from(keys.distinctBy(_._1)))
        }
        if (lateComputed) {
          Option(plainSelect.getOffset).foreach(offset => aggregatePipeline += Map("$skip" -> convertScalarValue(offset.getOffset)))
          Option(plainSelect.getLimit).foreach(limit => aggregatePipeline += limitStage(limit.getRowCount))
          computedStage.foreach(stage => aggregatePipeline += stage)
        }
        val seenLabels = mutable.Map[String, String]()
        selectItems.foreach {
          case se: SelectItem[?] =>
            val expression = se.getExpression.toString
            if (isStar(se)) {
              selectColumns += expression
            }
            else {
              val label = labelOfItem(se)
              // the same resolved column twice is one column, different columns with the same label are ambiguous
              val source = itemExpression(se) match {
                case c: Column => columnPath(c)
                case other     => expressionKey(other)
              }
              seenLabels.get(label.toLowerCase).filterNot(_ == source).foreach {
                _ => throw new IllegalArgumentException(s"ambiguous column '$label', use an alias")
              }
              seenLabels += label.toLowerCase -> source
              itemExpression(se) match {
                case f: net.sf.jsqlparser.expression.Function if f.getName.equalsIgnoreCase("count") => countLabels += label
                case _                                                                          =>
              }
              selectColumns += label
            }
        }
        // a select list with `*` or `t.*` is built in select order, a later item wins over an earlier field of the same name;
        // `*` expands every table of the FROM clause in order
        if (hasAllColumns) {
          val parts = selectItems.zipWithIndex.flatMap {
            case (se: SelectItem[?], index) =>
              val expression = se.getExpression.toString
              if (expression == "*") (alias.getOrElse(baseTableName) :: joinNames.toList).map(expandTable)
              else if (expression.endsWith(".*")) List(expandTable(expression.substring(0, expression.length - 2)))
              else {
                if (!se.getExpression.isInstanceOf[Column]) {
                  throw new IllegalArgumentException(s"expression '$expression' next to * is not supported, select columns or aliased columns only")
                }
                val label = selectColumns(index)
                if (label.contains(".")) {
                  throw new IllegalArgumentException(s"column '$label' next to * needs an alias (the label must not contain a dot)")
                }
                List(Map(label -> ("$" + outputPath(se))))
              }
          }
          aggregatePipeline += Map("$replaceWith" -> Map("$mergeObjects" -> parts.toList))
          // the fields of an ORDER BY expression are no part of the output (`select * from people order by lower(name)`)
          if (computedFields.nonEmpty) aggregatePipeline += Map("$project" -> ListMap.from(computedFields.values.toList.sorted.map(f => f -> 0)))
        }
        // an aggregate label with a dot (`sum(p.age)`) cannot be a field name of $addFields / $project: the row holds it under its
        // internal field, which the rename stage below renames to the label
        def flatAggregateLabel(se: SelectItem[?]): Boolean = grouped && se.getAlias == null && isAggregateFunction(itemExpression(se)) && labelOfItem(se).contains(".")
        // the label of a computed expression with a dot (also an alias) would create a nested document: its field is renamed like an aggregate
        def flatLabel(se: SelectItem[?]): Boolean = flatAggregateLabel(se) || (isComputedItem(se) && labelOfItem(se).contains("."))
        val flatLabels = selectItems.toList.filter(flatLabel)
        if (selectItems.nonEmpty && !hasAllColumns) {
          // a column whose output field is not its label (alias, unqualified column of a nested row, renamed group key) is copied to the label
          def copied(se: SelectItem[?]): Boolean =
            !flatLabel(se) && (se.getAlias != null || isComputedItem(se) || rowResolved(itemExpression(se)) || (grouped && groupedField(itemExpression(se)).exists(_ != labelOfItem(se))))
          val fields: Map[String, Any] = selectItems.toList
            .filter(copied)
            .map(
              se => labelOfItem(se) -> ("$" + outputPath(se))
            )
            .toMap

          if (fields.nonEmpty) {
            aggregatePipeline += Map("$addFields" -> fields)
          }
          aggregatePipeline += Map(
            "$project" -> selectItems.toList
              .map(
                se => (if (copied(se)) labelOfItem(se) else outputPath(se)) -> 1
              )
              .toMap
          )

        }
        if (aliasList.nonEmpty && !hasAllColumns) {
          aliasList += "$$ROOT"
          aggregatePipeline += Map(
            "$replaceWith" -> Map(
              "$mergeObjects" -> aliasList
                .map(
                  string => if (string.startsWith("$")) string else "$" + string
                )
                .toList
            )
          )
        }
        // the internal field of a label with a dot is renamed to the label inside the pipeline (MongoDB 4.4 compatible, a missing field stays missing)
        if (flatLabels.nonEmpty) {
          // a case variant of the same aggregate or expression shares the internal field and label: only the first is kept
          aggregatePipeline += renameStage(flatLabels.map(se => outputPath(se) -> labelOfItem(se)).distinctBy(pair => (pair._1, pair._2.toLowerCase)))
        }
        if (usesMergedRow) {
          aggregatePipeline.insert(
            rowStageIndex,
            Map("$addFields" -> Map(MergedRowField -> Map("$mergeObjects" -> (alias.toList ++ joinNames).map("$" + _))))
          )
        }
        if (!lateComputed) {
          Option(plainSelect.getOffset).foreach {
            offset =>
              aggregatePipeline += Map("$skip" -> convertScalarValue(offset.getOffset))
          }
          Option(plainSelect.getLimit).foreach {
            limit =>
              aggregatePipeline += limitStage(limit.getRowCount)
          }
        }
      case _ => throw new IllegalArgumentException("not supported sql command type")
    }
  }

  private def findEqualStatements(getWhere: Expression) = {
    val equalStatements = ArrayBuffer[EqualsTo]()
    def findEqualStatementsRec(expression: Expression): Unit = {
      expression match {
        case e: EqualsTo =>
          equalStatements += e
        case e: AndExpression =>
          findEqualStatementsRec(e.getLeftExpression)
          findEqualStatementsRec(e.getRightExpression)
        case e: ParenthesedExpressionList[?] if e.size == 1 =>
          findEqualStatementsRec(e.get(0))
        case _ =>
          ""
      }
    }
    findEqualStatementsRec(getWhere)
    equalStatements
  }

  // a stored value that has to be evaluated by the server: the update pipeline expression of a CONCAT over columns
  private case class PipelineExpression(expression: Any)

  private sealed trait ConcatPiece
  private case class TextPiece(text: Option[String]) extends ConcatPiece
  private case class ExpressionPiece(expression: Any) extends ConcatPiece

  // the table of the UPDATE: the name and the alias (a table with an alias can only be qualified with the alias)
  private var updateTableName: String          = ""
  private var updateTableAlias: Option[String] = None
  private var updateTableParts: List[String]     = List.empty

  // the value of an INSERT or UPDATE SET: `||` and CONCAT(...) of literals are the concatenated text (3.3.7 stored the document {"$concat": [...]}),
  // in an UPDATE SET a column is allowed too (PipelineExpression)
  private def convertStoredValue(expression: Expression, columnsAllowed: Boolean): Any = expression match {
    case _: Concat | _: net.sf.jsqlparser.expression.Function if isConcat(expression) =>
      concatPiece(expression, columnsAllowed) match {
        case TextPiece(text)         => text.orNull
        case ExpressionPiece(result) => PipelineExpression(result)
      }
    case p: ParenthesedExpressionList[?] if p.size == 1 => convertStoredValue(p.get(0).asInstanceOf[Expression], columnsAllowed)
    case other => convertValue(other)
  }

  private def isConcat(expression: Expression): Boolean = expression match {
    case _: Concat                                  => true
    case f: net.sf.jsqlparser.expression.Function => f.getName != null && f.getName.equalsIgnoreCase("concat")
    case _                                          => false
  }

  private def concatReject(message: String): Nothing = throw new InvalidStatementException(message)

  private def numberText(expression: Expression): Option[String] = expression match {
    case e: net.sf.jsqlparser.expression.LongValue   => Some(e.getStringValue)
    case e: net.sf.jsqlparser.expression.DoubleValue => Some(e.toString)
    case _                                           => None
  }

  // a text piece is a literal (a NULL argument gives NULL, SQL standard and MySQL; PostgreSQL's CONCAT would skip it), anything else needs the server
  private def concatPiece(expression: Expression, columnsAllowed: Boolean): ConcatPiece = {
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
    case e: net.sf.jsqlparser.expression.LongValue    => TextPiece(Some(e.getStringValue))
    case e: net.sf.jsqlparser.expression.DoubleValue  => TextPiece(Some(e.toString))
    case e: net.sf.jsqlparser.expression.StringValue  => TextPiece(Some(e.getNotExcapedValue))
    case e: net.sf.jsqlparser.expression.BooleanValue => TextPiece(Some(e.getValue.toString))
    case _: net.sf.jsqlparser.expression.NullValue    => TextPiece(None)
    case _: net.sf.jsqlparser.expression.JdbcParameter =>
      concatReject("CONCAT and || got an unbound parameter (?)")
    case p: net.sf.jsqlparser.expression.JdbcNamedParameter if scalarParameter(p.getName).isDefined =>
      TextPiece(Some(scalarParameterText(scalarParameter(p.getName).get)))
    case p: net.sf.jsqlparser.expression.JdbcNamedParameter =>
      concatReject(s"CONCAT and || are only supported for $allowed, not for ${parameterKind(p.getName)}")
    case _: ArrayConstructor =>
      concatReject(s"CONCAT and || are only supported for $allowed, not for document or array parameters")
    case _: net.sf.jsqlparser.expression.DateValue | _: net.sf.jsqlparser.expression.TimeValue | _: net.sf.jsqlparser.expression.TimestampValue |
        _: net.sf.jsqlparser.expression.DateTimeLiteralExpression | _: net.sf.jsqlparser.expression.TimeKeyExpression =>
      concatReject("CONCAT and || are not supported for date and time values")
    case _ =>
      concatReject(s"CONCAT and || are only supported for string, number and boolean $allowed")
    }
  }

  private def combinePieces(pieces: List[ConcatPiece]): ConcatPiece = {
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

  // --- functions and arithmetic in the select list ---

  private type SqlFunction = net.sf.jsqlparser.expression.Function

  private sealed trait CalcKind
  private case object CalcText   extends CalcKind
  private case object CalcNumber extends CalcKind
  private case object CalcOther  extends CalcKind

  // an aggregation expression with the kind of its value (a text or a number is known, a column can hold anything) and whether it can be NULL
  private case class Calc(expression: Any, kind: CalcKind, nullable: Boolean)

  private def selectReject(message: String): Nothing = throw new InvalidStatementException(message)

  private def isAggregateFunction(expression: Expression): Boolean = expression match {
    case f: SqlFunction => f.getName != null && AggregateAccumulators.contains(f.getName.toLowerCase)
    case _              => false
  }

  private def isLiteralValue(expression: Expression): Boolean = expression match {
    case _: net.sf.jsqlparser.expression.LongValue | _: net.sf.jsqlparser.expression.DoubleValue | _: net.sf.jsqlparser.expression.StringValue |
        _: net.sf.jsqlparser.expression.BooleanValue | _: net.sf.jsqlparser.expression.NullValue =>
      true
    case p: net.sf.jsqlparser.expression.JdbcNamedParameter => scalarParameter(p.getName).isDefined
    case _                                                  => false
  }

  // a function that is no aggregate function, `||`, the arithmetic operators and a literal (a constant column) of the select list
  private def isComputedExpression(expression: Expression): Boolean = expression match {
    case _: SqlFunction => !isAggregateFunction(expression)
    case _: TrimFunction | _: Concat | _: Addition | _: Subtraction | _: Multiplication | _: Division | _: Modulo | _: SignedExpression => true
    case other => isLiteralValue(other)
  }

  // a function call (an aggregate or another function) anywhere in the expression
  private def containsFunctionCall(expression: Expression): Boolean = expression match {
    case _: SqlFunction | _: TrimFunction => true
    case other                            => computedOperands(other).exists(containsFunctionCall)
  }

  // the construct of an expression that the select list, ORDER BY and GROUP BY do not support, for the message
  private def constructName(expression: Expression): String = expression match {
    case _: net.sf.jsqlparser.expression.CastExpression     => "CAST"
    case _: net.sf.jsqlparser.expression.CaseExpression     => "CASE"
    case _: net.sf.jsqlparser.expression.AnalyticExpression => "a window function (OVER)"
    case other                                              => s"expression '$other'"
  }

  // the words that are no column names: the function names (before a parenthesis) are case insensitive, the keywords of TRIM and SUBSTRING too, but
  // only inside such a call (a column named From or Both keeps its case); quoted text and quoted names are matched first and kept as they are
  private val KeywordPattern = "'[^']*+(?:''[^']*+)*+'|\"[^\"]*+(?:\"\"[^\"]*+)*+\"|`[^`]*`|[A-Za-z_]+(?=\\s*\\()|\\b(?i:from|for|both|leading|trailing)\\b|[()]".r
  private val KeywordFunctions = Set("trim", "substring", "substr")

  // the text of an expression with lower case function names and keywords: `LOWER(name)` and `lower(name)` are the same computed field
  private def expressionKey(expression: Expression): String = {
    val text = expression.toString
    val out  = new StringBuilder
    // for every open parenthesis: does it belong to a function that has keywords
    var open            = List.empty[Boolean]
    var keywordFunction = false
    var last            = 0
    KeywordPattern.findAllMatchIn(text).foreach {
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
        else if (text.substring(m.end).trim.startsWith("(")) {
          keywordFunction = KeywordFunctions.contains(word.toLowerCase)
          out.append(word.toLowerCase)
        }
        else if (open.headOption.contains(true)) out.append(word.toLowerCase)
        else out.append(word)
    }
    out.append(text.substring(last))
    out.toString
  }

  private def functionArguments(f: SqlFunction): List[Expression] =
    Option(f.getParameters).map(_.asScala.toList.map(_.asInstanceOf[Expression])).getOrElse(List.empty) ++
      Option(f.getNamedParameters).map(_.asScala.toList.map(_.asInstanceOf[Expression])).getOrElse(List.empty)

  // the operands of a computed expression (and of a parenthesis)
  private def computedOperands(expression: Expression): List[Expression] = expression match {
    case f: SqlFunction                                                       => functionArguments(f)
    case t: TrimFunction                                                      => List(t.getExpression, t.getFromExpression).filter(_ != null)
    case b: net.sf.jsqlparser.expression.BinaryExpression if isComputedExpression(b) => List(b.getLeftExpression, b.getRightExpression)
    case s: SignedExpression                                                  => List(s.getExpression)
    case p: ParenthesedExpressionList[?] if p.size == 1                       => List(p.get(0).asInstanceOf[Expression])
    case _                                                                    => List.empty
  }

  // the aggregate functions of an expression, also inside functions and arithmetic (ROUND(AVG(age), 1))
  private def aggregatesIn(expression: Expression): List[SqlFunction] =
    expression match {
      case f: SqlFunction if isAggregateFunction(f) => List(f)
      case other                                    => computedOperands(other).flatMap(aggregatesIn)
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
  private val textMaxDepth = 8

  private val textEscapes: List[List[String]] = {
    val short = List("\\" -> "\\\\", "\"" -> "\\\"", "\b" -> "\\b", "\f" -> "\\f", "\n" -> "\\n", "\r" -> "\\r", "\t" -> "\\t")
    val other = (0 to 31).filterNot(Set(8, 9, 10, 12, 13)).map(c => c.toChar.toString -> ("\\" + "u" + "%04x".format(c)))
    (short ++ other).map { case (find, by) => List(find, by) }
  }

  // a shortcut: the text of a null, boolean, int or long constant in Scala, None for everything else (a double is converted by the server, its text differs from Java)
  private def constantText(value: Any): Option[Option[String]] = value match {
    case null       => Some(None)
    case b: Boolean => Some(Some(b.toString))
    case i: Int     => Some(Some(i.toString))
    case l: Long    => Some(Some(l.toString))
    case _ => None
  }

  private def textOf(input: Any): Any = {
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

  // The aggregation expression of a function or an arithmetic expression of the select list. Columns and aggregate functions are
  // resolved by the caller (`column` and `aggregate` return the field path with its leading $). SQL semantics: a NULL or missing operand gives
  // NULL; MongoDB would return "" for $toLower, $toUpper and $substrCP and fail for $strLenCP, so these are wrapped. Everything that works on a text
  // converts a number to its text first (textOf, an array or a document is JSON text).
  private def selectCalc(expression: Expression, column: Column => String, aggregate: SqlFunction => String): Calc = {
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
          case l: net.sf.jsqlparser.expression.LongValue   => l.getValue > 0
          case d: net.sf.jsqlparser.expression.DoubleValue => d.getValue > 0
          case _                                           => false
        })
      case _ => false
    }
    // SUBSTRING(s, start [, length]) and SUBSTRING(s FROM start [FOR length]) as in standard SQL: start is 1-based and the characters are the positions
    // from start to start + length - 1 (`substring('Cheryl', 0, 3)` is 'Ch'); without a length the rest from the start (at least position 1). A negative
    // literal length is rejected, a computed negative length is 0.
    def substring(f: SqlFunction, arguments: List[Expression]): Calc = {
      val names = Option(f.getNamedParameters).map(_.getNames.asScala.toList.map(n => Option(n).getOrElse("").toLowerCase)).getOrElse(List.empty)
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
      val name      = f.getName.toLowerCase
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
        val operator = Option(t.getTrimSpecification).map(_.toString.toUpperCase) match {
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
          case ('-', l: net.sf.jsqlparser.expression.LongValue)   => Calc(integer(-l.getValue), CalcNumber, nullable = false)
          case ('-', d: net.sf.jsqlparser.expression.DoubleValue) => Calc(-d.getValue, CalcNumber, nullable = false)
          case ('-', other) =>
            val value = calc(other)
            Calc(Map("$multiply" -> List(-1, number(value, "a sign"))), CalcNumber, value.nullable)
          case (_, other) =>
            val value = calc(other)
            number(value, "a sign")
            value
        }
      case e: net.sf.jsqlparser.expression.LongValue    => Calc(integer(e.getValue), CalcNumber, nullable = false)
      case e: net.sf.jsqlparser.expression.DoubleValue  => Calc(e.getValue, CalcNumber, nullable = false)
      case e: net.sf.jsqlparser.expression.StringValue  => Calc(Map("$literal" -> e.getNotExcapedValue), CalcText, nullable = false)
      case e: net.sf.jsqlparser.expression.BooleanValue => Calc(e.getValue, CalcOther, nullable = false)
      case _: net.sf.jsqlparser.expression.NullValue    => Calc(null, CalcOther, nullable = true)
      case p: net.sf.jsqlparser.expression.JdbcNamedParameter if scalarParameter(p.getName).isDefined =>
        Calc(scalarParameter(p.getName).get, CalcNumber, nullable = false)
      case other => selectReject(s"expression '$other' is not supported in a function or arithmetic of the select list")
    }
  }

  // the parts of a dotted name; a dot inside "..", `..` or [..] belongs to the part
  private def splitName(name: String): List[String] = {
    val parts   = mutable.ListBuffer[String]()
    val current = new StringBuilder
    val noQuote = 0.toChar
    var closing = noQuote
    name.foreach {
      c =>
        if (closing != noQuote) {
          current.append(c)
          if (c == closing) closing = noQuote
        }
        else if (c == '.') {
          parts += current.toString
          current.clear()
        }
        else {
          if (c == '"' || c == '`') closing = c
          else if (c == '[') closing = ']'
          current.append(c)
        }
    }
    parts += current.toString
    parts.toList
  }

  // a dotted name without the quotes of its parts
  private def unquoteParts(name: String): String = splitName(name).map(unquoteName).mkString(".")

  // a doubled quote inside the quotes stands for one quote: "x""y" is x"y, `x``y` is x`y
  private def unquoteName(part: String): String =
    if (part.length >= 2) {
      val inner = part.substring(1, part.length - 1)
      if (part.head == '"' && part.last == '"') inner.replace("\"\"", "\"")
      else if (part.head == '`' && part.last == '`') inner.replace("``", "`")
      else if (part.head == '[' && part.last == ']') inner
      else part
    }
    else part

  // the field path of a column in the UPDATE: quotes are removed, the qualifier (the alias, or the table name without an alias) is dropped,
  // the qualified name of an unaliased table too, any other qualifier is a nested path; a part that is empty or starts with $ is rejected (it would be an operator or a variable)
  private def updateColumnPath(column: net.sf.jsqlparser.schema.Column): String = columnPathParts(column).mkString(".")

  private def columnPathParts(column: net.sf.jsqlparser.schema.Column): List[String] = {
    val parts = splitName(column.getFullyQualifiedName).map(unquoteName)
    // like in SELECT: the first part is compared (ignoring the case); the qualified name of an unaliased table (db.t.col for the table db.t) is
    // the table qualifier, the table name after an alias is an error
    val schemaQualified =
      updateTableAlias.isEmpty && updateTableParts.size > 1 && parts.size > updateTableParts.size &&
        parts.zip(updateTableParts).forall(p => p._1.equalsIgnoreCase(p._2))
    val path =
      if (schemaQualified) parts.drop(updateTableParts.size)
      else if (parts.size > 1 && updateTableAlias.exists(_.equalsIgnoreCase(parts.head))) parts.tail
      else if (parts.size > 1 && updateTableName.equalsIgnoreCase(parts.head)) {
        if (updateTableAlias.isDefined) throw new IllegalArgumentException(s"unknown table or alias ${parts.head}")
        parts.tail
      }
      else parts
    if (path.exists(part => part.isEmpty || part.startsWith("$"))) {
      concatReject(s"the column <${path.mkString(".")}> is not a valid field path")
    }
    path
  }

  private def convertInsertStatement(insert: Insert): Unit = {
    val baseExpressionList: ExpressionList[?] = insert.getSelect match {
      case v: net.sf.jsqlparser.statement.select.Values => v.getExpressions
      case null                                         => throw new InvalidStatementException("INSERT needs a VALUES list")
      case _                                            => throw new InvalidStatementException("INSERT ... SELECT is not supported")
    }
    updateTableName = Option(insert.getTable).flatMap(t => Option(t.getName)).map(unquoteName).getOrElse("")
    updateTableAlias = Option(insert.getTable).flatMap(t => Option(t.getAlias)).map(a => unquoteName(a.getName))
    updateTableParts = Option(insert.getTable).map(t => splitName(t.getFullyQualifiedName).map(unquoteName)).getOrElse(List.empty)
    // the field path of a column: like the target of UPDATE SET the table qualifier is dropped, any other qualifier is a nested path (address.city)
    val paths: List[List[String]] = Option(insert.getColumns).map(_.asScala).getOrElse(List.empty).map(columnPathParts).toList
    if (paths.isEmpty) {
      throw new IllegalArgumentException("column names must be specified")
    }
    paths.groupBy(identity).collectFirst { case (path, occurrences) if occurrences.size > 1 => path }.foreach {
      path => throw new InvalidStatementException(s"INSERT lists the column <${path.mkString(".")}> more than once")
    }
    paths.zipWithIndex.foreach {
      case (path, index) =>
        paths.take(index).find(other => path.startsWith(other) || other.startsWith(path)).foreach {
          other => throw new InvalidStatementException(s"INSERT sets the field <${path.mkString(".")}> and the overlapping field <${other.mkString(".")}>")
        }
    }
    // one list of values per row: a parenthesed list is one row, a list of parenthesed lists (`VALUES (..), (..)`) has one row per element, any other list is one row
    def valuesOf(list: java.util.List[?]): List[Expression] = list.asScala.toList.map(_.asInstanceOf[Expression])
    val rows: List[List[Expression]] = baseExpressionList match {
      case single: ParenthesedExpressionList[?] => List(valuesOf(single))
      case list =>
        val elements = list.asScala.toList
        if (elements.nonEmpty && elements.forall(_.isInstanceOf[ParenthesedExpressionList[?]])) elements.map(e => valuesOf(e.asInstanceOf[ParenthesedExpressionList[?]]))
        else List(elements.map(_.asInstanceOf[Expression]))
    }
    rows.zipWithIndex.foreach {
      case (row, index) =>
        if (row.size != paths.size) {
          throw new InvalidStatementException(s"INSERT has ${paths.size} columns but ${row.size} values in row ${index + 1}")
        }
    }
    val documents = rows.map {
      row =>
        val document = mutable.LinkedHashMap[String, Any]()
        paths.zip(row).foreach {
          case (path, value) =>
            // a.b.c becomes {a: {b: {c: value}}}; paths with a shared prefix merge into the same sub-document (overlapping paths are rejected above)
            val parent = path.init.foldLeft(document) {
              (current, part) => current.getOrElseUpdate(part, mutable.LinkedHashMap[String, Any]()).asInstanceOf[mutable.LinkedHashMap[String, Any]]
            }
            parent += path.last -> convertStoredValue(value, columnsAllowed = false)
        }
        Converter.toDocument(document)
    }
    documentsToInsert ++= documents

    sqlCommandType = SQLCommandType.Insert
    sqlTable = insert.getTable
  }

  private def convertUpdateStatement(update: Update): Unit = {
    if (update.getStartJoins != null && !update.getStartJoins.isEmpty) throw new InvalidStatementException("UPDATE with a JOIN is not supported")
    if (update.getJoins != null && !update.getJoins.isEmpty) throw new InvalidStatementException("UPDATE with a JOIN is not supported")
    if (update.getFromItem != null) throw new InvalidStatementException("UPDATE ... FROM is not supported")
    if (update.getLimit != null) throw new InvalidStatementException("LIMIT in UPDATE is not supported")
    if (update.getOrderByElements != null && !update.getOrderByElements.isEmpty) throw new InvalidStatementException("ORDER BY in UPDATE is not supported")
    updateTableName = Option(update.getTable).flatMap(t => Option(t.getName)).map(unquoteName).getOrElse("")
    updateTableAlias = Option(update.getTable).flatMap(t => Option(t.getAlias)).map(a => unquoteName(a.getName))
    updateTableParts = Option(update.getTable).map(t => splitName(t.getFullyQualifiedName).map(unquoteName)).getOrElse(List.empty)
    val filter = Option(update.getWhere)
      .map {
        where =>
          val filterQuery = mutable.Map[String, Any]()
          parseWhere(where, filterQuery, List.empty, whereColumnPath)
          filterQuery.toMap
      }
      .getOrElse(Map.empty)
    updateOrDeleteFilter = Some(filter)

    val assignments = ArrayBuffer[(String, Any)]()
    val seen        = ArrayBuffer[String]()
    Option(update.getUpdateSets)
      .map(_.asScala)
      .getOrElse(List.empty)
      .foreach(
        set => {
          val columnList = Option(set.getColumns).map(_.asScala).getOrElse(List.empty)
          if (columnList.isEmpty) {
            throw new IllegalArgumentException("column names must be specified")
          }
          // the field path of the target: the table qualifier is dropped, any other qualifier is a nested path (address.city)
          val columns: List[String] = columnList.map(updateColumnPath).toList
          val values: List[Expression] = Option(set.getValues).map(_.asScala.toList.map(_.asInstanceOf[Expression])).getOrElse(List.empty)
          if (values.exists(_.isInstanceOf[Select])) {
            throw new InvalidStatementException("a subquery in UPDATE SET is not supported")
          }
          if (values.size != columns.size) {
            throw new InvalidStatementException(s"UPDATE SET has ${columns.size} columns but ${values.size} values")
          }
          columns
            .zip(values)
            .foreach {
              case (colName, value) =>
                if (seen.contains(colName)) {
                  throw new InvalidStatementException(s"UPDATE SET lists the column <$colName> more than once")
                }
                seen.find(other => other.startsWith(colName + ".") || colName.startsWith(other + ".")).foreach {
                  other => throw new InvalidStatementException(s"UPDATE SET sets the field <$colName> and the overlapping field <$other>")
                }
                seen += colName
                assignments += colName -> convertStoredValue(value, columnsAllowed = true)
            }
        }
      )
    if (assignments.exists(_._2.isInstanceOf[PipelineExpression])) {
      // the aggregation $set replaces a parent that is no document and maps arrays, where the classic $set reports an error
      if (assignments.exists(_._1.contains('.'))) {
        throw new InvalidStatementException("a nested field in UPDATE SET is not supported together with CONCAT of columns; use two statements")
      }
      // a column in a CONCAT needs an update pipeline (MongoDB 4.2); every other value is a $literal, so a document or a text with a leading $ is stored as it is
      val fields: Map[String, Any] = assignments.map {
        case (colName, PipelineExpression(expression)) => colName -> expression
        case (colName, value)                          => colName -> Map("$literal" -> value)
      }.toMap
      updatePipeline = Some(List[Document](Map[String, Any]("$set" -> fields)))
    }
    else if (assignments.nonEmpty) {
      this.setElement = Some(assignments.toMap)
    }
    sqlCommandType = SQLCommandType.Update
    sqlTable = update.getTable
  }

  // the left side of a comparison in the WHERE of UPDATE and DELETE: a column is resolved like the target of SET, every other expression keeps its text
  private def whereColumnPath(expression: Expression): String = {
    val unwrapped = unwrapSingle(expression)
    rejectExpressionInWhere(unwrapped)
    unwrapped match {
      case c: net.sf.jsqlparser.schema.Column => updateColumnPath(c)
      case other                              => other.toString
    }
  }

  // a function or an arithmetic expression on the left side of a comparison would be a field named like its text and match no or every document
  private def rejectExpressionInWhere(expression: Expression): Unit = unwrapSingle(expression) match {
    case _: SqlFunction | _: TrimFunction => throw new InvalidStatementException("functions in WHERE are not supported, compare a column")
    case _: Addition | _: Subtraction | _: Multiplication | _: Division | _: Modulo | _: SignedExpression | _: net.sf.jsqlparser.expression.CastExpression |
        _: net.sf.jsqlparser.expression.CaseExpression =>
      throw new InvalidStatementException("expressions in WHERE are not supported, compare a column")
    // a column is the only valid left side (comparisons of two literals are folded before): a literal, NULL, a date, a bound parameter (`? IS NULL`, `? = name`), a variable, an array, a row or a subselect would be a field named like its text
    case _: net.sf.jsqlparser.schema.Column => ()
    case _ => throw new InvalidStatementException("the left side of a comparison in WHERE must be a column")
  }

  private def convertDeleteStatement(delete: Delete): Unit = {
    if (delete.getJoins != null && !delete.getJoins.isEmpty) throw new InvalidStatementException("DELETE with a JOIN is not supported")
    if (delete.getUsingFromItemList != null && !delete.getUsingFromItemList.isEmpty) throw new InvalidStatementException("DELETE ... USING is not supported")
    if (delete.getTables != null && !delete.getTables.isEmpty && !(delete.getTables.size == 1 && delete.getTable != null && delete.getTables.get(0).toString == delete.getTable.toString)) {
      throw new InvalidStatementException("DELETE of several tables is not supported")
    }
    if (delete.getLimit != null) throw new InvalidStatementException("LIMIT in DELETE is not supported")
    if (delete.getOrderByElements != null && !delete.getOrderByElements.isEmpty) throw new InvalidStatementException("ORDER BY in DELETE is not supported")
    updateTableName = Option(delete.getTable).flatMap(t => Option(t.getName)).map(unquoteName).getOrElse("")
    updateTableAlias = Option(delete.getTable).flatMap(t => Option(t.getAlias)).map(a => unquoteName(a.getName))
    updateTableParts = Option(delete.getTable).map(t => splitName(t.getFullyQualifiedName).map(unquoteName)).getOrElse(List.empty)
    val filter = Option(delete.getWhere)
      .map {
        where =>
          val filterQuery = mutable.Map[String, Any]()
          parseWhere(where, filterQuery, List.empty, whereColumnPath)
          filterQuery.toMap
      }
      .getOrElse(Map.empty)
    updateOrDeleteFilter = Some(filter)
    sqlCommandType = SQLCommandType.Delete
    sqlTable = delete.getTable
  }

  private def convertCreateIndexStatement(createIndex: CreateIndex): Unit = {
    sqlTable = createIndex.getTable
    sqlCommandType = SQLCommandType.CreateIndex
    val mongoIndexOptions = IndexOptions()
    val indexToCreate     = Option(createIndex.getIndex).getOrElse(throw new IllegalArgumentException("index must be defined"))
    mongoIndexOptions.name(Option(indexToCreate.getName).map(unquoteParts).orNull)
    indexToCreate.getType match {
      case "UNIQUE" =>
        mongoIndexOptions.unique(true)
      case _ =>
        ""
    }
    indexOptions = Some(mongoIndexOptions)
    setElement = Some(ascending(indexToCreate.getColumns.asScala.map(c => unquoteParts(c.getColumnName)).toSeq: _*))
  }
}

object MongoSqlQueryHolder {

  /** The maximum nesting depth of a WHERE condition (a chain of AND or OR terms is flat and counts as one level). */
  val MaxWhereDepth: Int = 100

  /** The maximum nesting depth of parentheses in a SQL text, checked before the text is handed to the parser (its lookahead is super-linear). */
  val MaxParenthesisDepth: Int = 200

  /** The maximum number of characters the lexer may scan ahead for unterminated `[` quoted identifiers (each scans to the end of the text). */
  private[mongodb] val MaxBracketScanLength: Long = 10000000L

  // The lexer of the parser reads `[` as the start of a quoted identifier and scans to the next `]`: every `[` after the last `]` scans to the
  // end of the text and fails, so a long run of them is quadratic. One linear pass sums that scan length.
  private[mongodb] def unterminatedBracketScanLength(sql: String): Long = {
    val lastClose = sql.lastIndexOf(']')
    var total     = 0L
    var i         = lastClose + 1
    while (i < sql.length) {
      if (sql.charAt(i) == '[') total += sql.length - i
      i += 1
    }
    total
  }

  // one linear pass over the tokens of the parser's own lexer (so comments, literals and quoted identifiers are skipped exactly like the parser does):
  // the maximum parenthesis depth. A lexer error is not handled here, the normal parse reports it.
  private[mongodb] def maxParenthesisDepth(sql: String): Int = {
    var depth = 0
    var max   = 0
    try {
      val tokenManager = new net.sf.jsqlparser.parser.CCJSqlParserTokenManager(new net.sf.jsqlparser.parser.SimpleCharStream(new net.sf.jsqlparser.parser.StringProvider(sql)))
      var token        = tokenManager.getNextToken()
      while (token != null && token.kind != net.sf.jsqlparser.parser.CCJSqlParserConstants.EOF) {
        token.image match {
          case "(" =>
            depth += 1
            if (depth > max) max = depth
          case ")" =>
            if (depth > 0) depth -= 1
          case _ =>
        }
        token = tokenManager.getNextToken()
      }
    }
    catch {
      case _: net.sf.jsqlparser.parser.TokenMgrException => ()
      case _: java.io.IOException                        => ()
    }
    max
  }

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

  private val MaxLikeWildcards = 10

  private val ParseCacheConfigPath = "dev.mongocamp.mongodb.sql"
  private val ParseCacheDefaultSize = 256

  private object ParseCacheConfig extends ConfigHelper

  private def newParseCache(size: Long): Option[Cache[String, Statement]] =
    if (size > 0) Some(Caffeine.newBuilder().maximumSize(size).build[String, Statement]()) else None

  // key: the SQL text, value: the parsed statement. The cache shares the Statement between holders, so a holder must never mutate the AST
  // (no setter of the parsed statement is called). Parse errors are not cached. Size 0 turns the cache off.
  @volatile private var parseCache: Option[Cache[String, Statement]] =
    newParseCache(configuredParseCacheSize)

  // an invalid value (not a number) falls back to the default; zero or a negative value turns the cache off
  private def configuredParseCacheSize: Long =
    try ParseCacheConfig.intConfig(ParseCacheConfigPath, "parseCacheSize", ParseCacheDefaultSize).toLong
    catch {
      case _: com.typesafe.config.ConfigException => ParseCacheDefaultSize.toLong
    }

  // texts longer than this are not cached (one-off texts with big literals would only fill the cache)
  private val MaxCachedSqlLength = 16 * 1024

  // number of SQL texts handed to the parser (test seam)
  private[mongodb] val parseCount: java.util.concurrent.atomic.AtomicLong = new java.util.concurrent.atomic.AtomicLong(0)

  // test seam: runs the body with a parse cache of the given size and restores the previous one afterwards
  private[mongodb] def withParseCache[T](size: Long)(body: => T): T = synchronized {
    val previous = parseCache
    parseCache = newParseCache(size)
    try body
    finally parseCache = previous
  }

  // test seam
  private[mongodb] def parseCacheEstimatedSize: Long = parseCache.map {
    c =>
      c.cleanUp()
      c.estimatedSize()
  }.getOrElse(0L)

  // test seam
  private[mongodb] def parseCacheKeys: Set[String] = parseCache.map {
    c =>
      import scala.jdk.CollectionConverters._
      c.asMap().keySet().asScala.toSet
  }.getOrElse(Set.empty)

  /** Parses a SQL text without using the parse cache (one-off texts, e.g. JDBC batch entries). */
  private[mongodb] def parseUncached(sql: String): MongoSqlQueryHolder = new MongoSqlQueryHolder(parse(sql))

  /**
    * Like `apply(sql)`, the placeholders named `:name` of the SQL text are resolved with the structured values (documents and arrays of JDBC parameters), the
    * parsed statement is shared through the parse cache.
    */
  private[mongodb] def withParameters(sql: String, parameters: Map[String, org.bson.BsonValue]): MongoSqlQueryHolder =
    new MongoSqlQueryHolder(cachedStatement(sql), parameters)

  /** Like `parseUncached`, with structured parameter values. */
  private[mongodb] def parseUncached(sql: String, parameters: Map[String, org.bson.BsonValue]): MongoSqlQueryHolder =
    new MongoSqlQueryHolder(parse(sql), parameters)

  /** Parses the SQL text without the parse cache and returns a fresh statement every time. */
  def stringToStatement(sql: String): Statement = parse(sql)

  @deprecated("the charset is ignored since 4.0.0, the SQL string is parsed directly", "4.0.0")
  def stringToStatement(sql: String, charset: String = "UTF-8"): Statement = stringToStatement(sql)

  // identical texts (up to 16 KB) are served from the parse cache
  private def cachedStatement(sql: String): Statement =
    parseCache match {
      case Some(cache) if sql.length <= MaxCachedSqlLength =>
        cache.get(sql, (key: String) => parse(key))
      case _ => parse(sql)
    }

  private def parse(sql: String): Statement = {
    parseCount.incrementAndGet()
    if (unterminatedBracketScanLength(sql) > MaxBracketScanLength) {
      throw new SQLException("The given SQL has too many unterminated [ brackets.")
    }
    if (maxParenthesisDepth(sql) > MaxParenthesisDepth) {
      throw new SQLException(s"The given SQL is nested too deep (more than $MaxParenthesisDepth parentheses).")
    }
    try {
      val jSqlParser = new CCJSqlParser(new StringProvider(sql))
      val statements = jSqlParser.Statements().getStatements.asScala
      if (statements.size != 1) {
        throw new IllegalArgumentException("only one statement is supported")
      }
      statements.head
    }
    catch {
      case e: net.sf.jsqlparser.parser.ParseException =>
        throw new SQLException("The given SQL is not parsable.", e)
      case e: net.sf.jsqlparser.parser.TokenMgrException =>
        throw new SQLException(s"The given SQL is not parsable: ${e.getMessage}", e)
      case e: StackOverflowError =>
        throw new SQLException("The given SQL is nested too deep.", e)
    }
  }

  def apply(statement: net.sf.jsqlparser.statement.Statement): MongoSqlQueryHolder = new MongoSqlQueryHolder(statement)

  def apply(sql: String): MongoSqlQueryHolder = new MongoSqlQueryHolder(cachedStatement(sql))

  @deprecated("the charset is ignored since 4.0.0, the SQL string is parsed directly", "4.0.0")
  def apply(sql: String, charset: String = "UTF-8"): MongoSqlQueryHolder = apply(sql)

}

/** Options of the JDBC read path: remove an unselected `_id` and the batch size of the cursor. */
private[mongodb] case class RunOptions(excludeUnselectedId: Boolean = false, batchSize: Option[Int] = None)
