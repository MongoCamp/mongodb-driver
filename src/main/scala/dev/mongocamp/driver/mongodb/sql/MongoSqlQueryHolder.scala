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

/** A document or array parameter used where it is not supported, or a placeholder without a value. Not masked by the generic messages of the INSERT conversion. */
private[mongodb] class StructuredParameterException(message: String) extends IllegalArgumentException(message)

/** An INSERT or UPDATE with wrong input (value count, duplicate column, INSERT ... SELECT, CONCAT of unsupported arguments). Not masked by the generic messages of the INSERT conversion. */
private[mongodb] class InvalidStatementException(message: String) extends IllegalArgumentException(message)

class MongoSqlQueryHolder extends SqlValues with ConcatText with SelectCalc with WhereConverter with DmlConverter with SelectPlanner {
  import ConcatText._
  import SelectCalc._
  import SelectPlanner._
  import WhereConverter._
  import SqlNames._
  private[sql] val aggregatePipeline: ArrayBuffer[Document]       = ArrayBuffer()
  // the WHERE stages (top level), which refreshRow drops: the row is selected by its _id
  private[sql] val whereStages: ArrayBuffer[Document]            = ArrayBuffer()
  private[sql] var sqlTable: Table                                = null
  // the one row of a SELECT without FROM (`SELECT 1`)
  private[sql] var constantRow: Option[Document]                  = None
  private[sql] var alias: Option[String]                          = None
  private[sql] var sqlCommandType: SQLCommandType                 = null
  private[sql] var updateOrDeleteFilter: Option[Map[String, Any]] = None
  private[sql] var setElement: Option[Bson]                       = None
  private[sql] var updatePipeline: Option[List[Document]]         = None
  private[sql] val documentsToInsert: ArrayBuffer[Document]       = ArrayBuffer.empty
  private[sql] var indexOptions: Option[IndexOptions]             = None
  private[sql] var callFunction: Option[String]                   = None
  private[sql] var keepOneDocument: Boolean                       = false
  private[sql] var functionInSelect: Boolean                      = false
  private[sql] val keysFromSelect: mutable.ListBuffer[String]     = mutable.ListBuffer.empty
  private[sql] val selectColumns: mutable.ListBuffer[String]      = mutable.ListBuffer.empty
  private[sql] var selectsAllColumns: Boolean                      = false
  // a SELECT whose rows are documents of one collection: ResultSet.updateRow/deleteRow can address them by _id
  private[mongodb] var updatableSource: Boolean                    = false
  // result label -> field of the collection for the plain columns of the select list; the labels of expressions have no source field
  private[sql] val updatePaths: mutable.LinkedHashMap[String, String] = mutable.LinkedHashMap.empty
  private[sql] val expressionLabels: mutable.Set[String]              = mutable.Set.empty

  /** The field of the collection a result column reads (the target of `ResultSet.update*`), `None` for an expression or an unknown label. */
  private[mongodb] def updateSourcePath(label: String): Option[String] =
    updatePaths.get(label).orElse(if (selectsAllColumns && !expressionLabels.contains(label)) Some(label) else None)
  // GROUP BY or DISTINCT: an empty input has no row (without them an aggregate over no rows is one row)
  private[sql] var groupsByColumns: Boolean                            = false
  // structured JDBC parameters (document, array) by the name of their placeholder; set before the statement is converted
  private[sql] var structuredParameters: Map[String, org.bson.BsonValue] = Map.empty
  private[sql] val countLabels: mutable.ListBuffer[String]             = mutable.ListBuffer.empty
  // the table of the UPDATE: the name and the alias (a table with an alias can only be qualified with the alias)
  private[sql] var updateTableName: String          = ""
  private[sql] var updateTableAlias: Option[String] = None
  private[sql] var updateTableParts: List[String]   = List.empty

  private[mongodb] def this(statement: net.sf.jsqlparser.statement.Statement, parameters: Map[String, org.bson.BsonValue]) = {
    this()
    this.structuredParameters = parameters
    convertStatementGuarded(statement)
  }

  // a statement that is nested too deep for the stack is an invalid statement like one that cannot be parsed
  private[sql] def convertStatementGuarded(statement: net.sf.jsqlparser.statement.Statement): Unit = {
    try convertStatement(statement)
    catch {
      case e: StackOverflowError => throw new SQLException("The given SQL is nested too deep.", e)
    }
  }

  private[sql] def convertStatement(statement: net.sf.jsqlparser.statement.Statement): Unit = {
    UnsupportedClauses.check(statement)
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
      drop.getType.toUpperCase(java.util.Locale.ROOT) match {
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
      unsupportedStatement.getName.trim.toUpperCase(java.util.Locale.ROOT) match {
        case "DATABASES" =>
          sqlCommandType = SQLCommandType.ShowDatabases
        case "SCHEMAS" =>
          sqlCommandType = SQLCommandType.ShowDatabases
        case other =>
          throw new SqlCommandNotSupportedException(s"not supported sql command <SHOW $other>")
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

  private[sql] def runWithTimeout(provider: DatabaseProvider, allowDiskUsage: Boolean, maxRows: Int, maxTime: Option[Duration], options: RunOptions): Observable[Document] = {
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
        if (constantRow.isDefined) {
          SingleObservable(constantRow.get)
        }
        else {
          // a further $limit stage keeps an explicit smaller SQL LIMIT (the minimum wins)
          val pipeline   = buildPipeline(options.excludeUnselectedId, maxRows, options.rowId)
          val aggregated = collection(getCollection).aggregate(pipeline).allowDiskUse(allowDiskUsage)
          options.batchSize.fold(aggregated) {
            size =>
              val batched = aggregated.batchSize(size)
              // CSOT is an alpha API of the driver, used through the Scala wrapper only: with a time limit each batch gets its own timeout
              if (maxTime.isDefined) batched.timeoutMode(TimeoutMode.ITERATION) else batched
          }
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
  private[sql] def buildPipeline(excludeUnselectedId: Boolean, maxRows: Int, rowId: Option[org.bson.BsonValue] = None): List[Document] = {
    // one row by its _id: the stages that pick rows by position (OFFSET, LIMIT) would drop it, the order does not matter
    // the WHERE is dropped as well: the row is read as stored (JDBC refreshRow: the latest value in the database), also after updateRow changed a column of the WHERE
    val stages  = rowId.fold(aggregatePipeline.toList)(
      id =>
        Document("$match" -> Document("_id" -> id)) :: aggregatePipeline.toList.filterNot(
          stage => stage.keys.exists(Set("$skip", "$limit", "$sort").contains) || whereStages.exists(_ eq stage)
        )
    )
    val limited = if (maxRows > 0) stages :+ Document("$limit" -> maxRows) else stages
    if (excludeUnselectedId && sqlCommandType == SQLCommandType.Select && !selectsField("_id")) limited :+ Document("$project" -> Document("_id" -> 0))
    else limited
  }

  /** The labels of the count(...) columns, which are 0 for an empty input without GROUP BY. */
  private[mongodb] def getCountColumns: List[String] = countLabels.toList

  private[sql] def getUpdateOrDeleteFilter: Bson = {
    updateOrDeleteFilter.getOrElse(Map.empty).toMap
  }

}

object MongoSqlQueryHolder {

  // quoted text and quoted names: the definitions live in SqlNames
  private[mongodb] val QuotedTextPattern = SqlNames.QuotedTextPattern

  private[mongodb] val KeywordPattern = SqlNames.KeywordPattern
  private[mongodb] val KeywordFunctions = SqlNames.KeywordFunctions

  /** The maximum nesting depth of a WHERE condition (a chain of AND or OR terms is flat and counts as one level). */
  val MaxWhereDepth: Int = 100

  /** The maximum nesting depth of parentheses in a SQL text, checked before the text is handed to the parser (its lookahead is super-linear). */
  val MaxParenthesisDepth: Int = 200

  private[mongodb] val MaxBracketScanLength: Long = SqlParsing.MaxBracketScanLength

  private[mongodb] def bracketScanLength(sql: String): Long = SqlParsing.bracketScanLength(sql)

  private[mongodb] def maxParenthesisDepth(sql: String): Int = SqlParsing.maxParenthesisDepth(sql)

  // number of SQL texts handed to the parser (test seam)
  private[mongodb] def parseCount: java.util.concurrent.atomic.AtomicLong = SqlParsing.parseCount

  // test seam: runs the body with a parse cache of the given size and restores the previous one afterwards
  private[mongodb] def withParseCache[T](size: Long)(body: => T): T = SqlParsing.withParseCache(size)(body)

  // test seam
  private[mongodb] def parseCacheEstimatedSize: Long = SqlParsing.parseCacheEstimatedSize

  // test seam
  private[mongodb] def parseCacheKeys: Set[String] = SqlParsing.parseCacheKeys

  // the definition lives in WhereConverter
  private[mongodb] def likeToRegex(
      pattern: String,
      escape: Option[Char] = None,
      lenientEscape: Boolean = false,
      maxWildcards: Option[Int] = Some(WhereConverter.MaxLikeWildcards)
  ): String = WhereConverter.likeToRegex(pattern, escape, lenientEscape, maxWildcards)

  /** Parses a SQL text without using the parse cache (one-off texts, e.g. JDBC batch entries). */
  private[mongodb] def parseUncached(sql: String): MongoSqlQueryHolder = new MongoSqlQueryHolder(SqlParsing.parse(sql))

  /**
    * Like `apply(sql)`, the placeholders named `:name` of the SQL text are resolved with the structured values (documents and arrays of JDBC parameters), the
    * parsed statement is shared through the parse cache.
    */
  private[mongodb] def withParameters(sql: String, parameters: Map[String, org.bson.BsonValue]): MongoSqlQueryHolder =
    new MongoSqlQueryHolder(SqlParsing.cachedStatement(sql), parameters)

  /** Like `parseUncached`, with structured parameter values. */
  private[mongodb] def parseUncached(sql: String, parameters: Map[String, org.bson.BsonValue]): MongoSqlQueryHolder =
    new MongoSqlQueryHolder(SqlParsing.parse(sql), parameters)

  /** Parses the SQL text without the parse cache and returns a fresh statement every time. */
  def stringToStatement(sql: String): Statement = SqlParsing.parse(sql)

  @deprecated("the charset is ignored since 4.0.0, the SQL string is parsed directly", "4.0.0")
  def stringToStatement(sql: String, charset: String = "UTF-8"): Statement = stringToStatement(sql)

  def apply(statement: net.sf.jsqlparser.statement.Statement): MongoSqlQueryHolder = new MongoSqlQueryHolder(statement)

  def apply(sql: String): MongoSqlQueryHolder = new MongoSqlQueryHolder(SqlParsing.cachedStatement(sql))

  @deprecated("the charset is ignored since 4.0.0, the SQL string is parsed directly", "4.0.0")
  def apply(sql: String, charset: String = "UTF-8"): MongoSqlQueryHolder = apply(sql)

}

/** Options of the JDBC read path: remove an unselected `_id`, the batch size of the cursor and `rowId`: the query runs for the one row with this `_id` (refreshRow). */
private[mongodb] case class RunOptions(excludeUnselectedId: Boolean = false, batchSize: Option[Int] = None, rowId: Option[org.bson.BsonValue] = None)
