package dev.mongocamp.driver.mongodb.sql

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
import net.sf.jsqlparser.expression.operators.arithmetic.Concat
import net.sf.jsqlparser.expression.operators.conditional.AndExpression
import net.sf.jsqlparser.expression.operators.conditional.OrExpression
import net.sf.jsqlparser.expression.operators.relational._
import net.sf.jsqlparser.expression.ArrayConstructor
import net.sf.jsqlparser.expression.Expression
import net.sf.jsqlparser.expression.NotExpression
import net.sf.jsqlparser.expression.SignedExpression
import net.sf.jsqlparser.parser.CCJSqlParser
import net.sf.jsqlparser.parser.StreamProvider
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
import org.mongodb.scala.Observable
import org.mongodb.scala.SingleObservable
import scala.collection.mutable
import scala.collection.mutable.ArrayBuffer
import scala.jdk.CollectionConverters._
import scala.util.Try

class MongoSqlQueryHolder {
  private val aggregatePipeline: ArrayBuffer[Document]       = ArrayBuffer()
  private var sqlTable: Table                                = _
  private var alias: Option[String]                          = None
  private var sqlCommandType: SQLCommandType                 = _
  private var updateOrDeleteFilter: Option[Map[String, Any]] = None
  private var setElement: Option[Bson]                       = None
  private val documentsToInsert: ArrayBuffer[Document]       = ArrayBuffer.empty
  private var indexOptions: Option[IndexOptions]             = None
  private var callFunction: Option[String]                   = None
  private var keepOneDocument: Boolean                       = false
  private val keysFromSelect: mutable.ListBuffer[String]     = mutable.ListBuffer.empty
  private val selectColumns: mutable.ListBuffer[String]      = mutable.ListBuffer.empty
  private var selectsAllColumns: Boolean                      = false

  def this(statement: net.sf.jsqlparser.statement.Statement) = {
    this()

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
    ""
  }

  def getCollection: String = {
    Option(sqlTable).map(_.getFullyQualifiedName.replace(".", CollectionSeparator).replace("'", "").replace("\"", "").replace("`", "")).orNull
  }

  def run(provider: DatabaseProvider, allowDiskUsage: Boolean = true, maxRows: Int = 0): Observable[Document] = {
    sqlCommandType match {
      case SQLCommandType.Insert =>
        provider
          .dao(getCollection)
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
        val pipeline           = if (maxRows > 0) aggregatePipeline.toList :+ Document("$limit" -> maxRows) else aggregatePipeline.toList
        val originalObservable = provider.dao(getCollection).findAggregated(pipeline, allowDiskUsage)
        originalObservable

      case SQLCommandType.Update =>
        val updateSet = setElement.getOrElse(throw new IllegalArgumentException("update set element must be defined"))
        provider
          .dao(getCollection)
          .updateMany(getUpdateOrDeleteFilter, Map("$set" -> updateSet))
          .map(
            e =>
              org.mongodb.scala.Document("modifiedCount" -> e.getModifiedCount, "matchedCount" -> e.getMatchedCount, "wasAcknowledged" -> e.wasAcknowledged())
          )

      case SQLCommandType.Delete =>
        provider
          .dao(getCollection)
          .deleteMany(getUpdateOrDeleteFilter)
          .map(
            e => org.mongodb.scala.Document("deletedCount" -> e.getDeletedCount, "wasAcknowledged" -> e.wasAcknowledged())
          )

      case SQLCommandType.CreateIndex =>
        provider
          .dao(getCollection)
          .createIndex(setElement.get, indexOptions.get)
          .map(
            e => org.mongodb.scala.Document("indexName" -> e)
          )

      case SQLCommandType.DropIndex =>
        val collectionName = sqlTable.getSchemaName
        val indexName      = sqlTable.getName
        provider
          .dao(collectionName)
          .dropIndexForName(indexName, new DropIndexOptions().maxTime(1, TimeUnit.MINUTES))
          .map(
            _ => org.mongodb.scala.Document("indexName" -> indexName)
          )

      case SQLCommandType.ShowTables =>
        provider.collections()

      case SQLCommandType.ShowDatabases =>
        provider.databases

      case SQLCommandType.DropTable =>
        provider
          .dao(getCollection)
          .drop()
          .map(
            _ => org.mongodb.scala.Document("wasAcknowledged" -> true)
          )

      case SQLCommandType.CreateTable =>
        provider
          .dao(getCollection)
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

  def hasFunctionCallInSelect: Boolean = keepOneDocument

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
        val name = e.getColumnName
        Try(name.toInt).toOption.getOrElse(Try(name.toBoolean).toOption.getOrElse(name))
      case e: SignedExpression => convertValue(e.getExpression)
      case e: ArrayConstructor => e.toString
      case _ =>
        throw new IllegalArgumentException("not supported value type")
    }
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

  private def parseWhere(ex: Expression, queryMap: mutable.Map[String, Any], statementToIgnore: List[Expression]): Unit = {
    if (statementToIgnore.isEmpty || statementToIgnore.filter(_ != ex).nonEmpty) {
      ex match {
        case e: EqualsTo =>
          queryMap.put(e.getLeftExpression.toString, Map("$eq" -> convertValue(e.getRightExpression)))
        case e: NotEqualsTo =>
          queryMap.put(e.getLeftExpression.toString, Map("$ne" -> convertValue(e.getRightExpression)))
        case e: GreaterThan =>
          queryMap.put(e.getLeftExpression.toString, Map("$gt" -> convertValue(e.getRightExpression)))
        case e: GreaterThanEquals =>
          queryMap.put(e.getLeftExpression.toString, Map("$gte" -> convertValue(e.getRightExpression)))
        case e: MinorThan =>
          queryMap.put(e.getLeftExpression.toString, Map("$lt" -> convertValue(e.getRightExpression)))
        case e: Between =>
          val fieldName = e.getLeftExpression.toString
          if (e.isNot) {
            queryMap.put(
              "$or",
              List(
                Map(fieldName -> Map("$lte" -> convertValue(e.getBetweenExpressionStart))),
                Map(fieldName -> Map("$gte" -> convertValue(e.getBetweenExpressionEnd)))
              )
            )
          }
          else {
            queryMap.put(
              "$and",
              List(
                Map(fieldName -> Map("$gte" -> convertValue(e.getBetweenExpressionStart))),
                Map(fieldName -> Map("$lte" -> convertValue(e.getBetweenExpressionEnd)))
              )
            )
          }
        case e: MinorThanEquals =>
          queryMap.put(e.getLeftExpression.toString, Map("$lte" -> convertValue(e.getRightExpression)))
        case e: OrExpression =>
          val left  = mutable.Map[String, Any]()
          val right = mutable.Map[String, Any]()
          parseWhere(e.getLeftExpression, left, statementToIgnore)
          parseWhere(e.getRightExpression, right, statementToIgnore)
          queryMap.put("$or", List(left, right))
        case e: NotExpression =>
          val right = mutable.Map[String, Any]()
          parseWhere(e.getExpression, right, statementToIgnore)
          right.keys.foreach(
            k => queryMap.put(k, Map("$not" -> right(k)))
          )
        case e: AndExpression =>
          val left  = mutable.Map[String, Any]()
          val right = mutable.Map[String, Any]()
          parseWhere(e.getLeftExpression, left, statementToIgnore)
          parseWhere(e.getRightExpression, right, statementToIgnore)
          queryMap.put("$and", List(left, right))
        case e: ParenthesedExpressionList[Expression] =>
          e.asScala.foreach(
            ex => parseWhere(ex, queryMap, statementToIgnore)
          )
        case e: InExpression =>
          val value = e.getRightExpression match {
            case l: ParenthesedExpressionList[Expression] => l.asScala.map(convertValue)
            case i: Any                                   => throw new IllegalArgumentException(s"${i.getClass.getSimpleName} not supported")
          }
          val functionName = if (e.isNot) "$nin" else "$in"
          queryMap.put(e.getLeftExpression.toString, Map(functionName -> value))
        case e: LikeExpression =>
          val pattern = e.getRightExpression match {
            case s: net.sf.jsqlparser.expression.StringValue => s.getNotExcapedValue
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
            queryMap.put(e.getLeftExpression.toString, Map("$not" -> value))
          }
          else {
            queryMap.put(e.getLeftExpression.toString, value)
          }
        case e: IsNullExpression =>
          if (e.isNot) {
            queryMap.put(e.getLeftExpression.toString, Map("$ne" -> null))
          }
          else {
            queryMap.put(e.getLeftExpression.toString, Map("$eq" -> null))
          }
        case _ =>
          throw new IllegalArgumentException("not supported where expression")
      }
    }
  }

  private def convertSelectStatement(select: Select): Unit = {
    select.getSelectBody match {
      case plainSelect: PlainSelect =>
        val selectItems   = Option(plainSelect.getSelectItems).map(_.asScala).getOrElse(List.empty)
        val maybeDistinct = Option(plainSelect.getDistinct)

        selectItems.foreach(
          sI => {
            if (classOf[net.sf.jsqlparser.expression.Function].isAssignableFrom(sI.getExpression.getClass)) {
              keepOneDocument = maybeDistinct.isEmpty
            }
            sI match {
              case se: SelectItem[Expression] =>
                val expressionName = se.getExpression.toString
                val keyFromSelect  = Option(se.getAlias).map(_.getName).getOrElse(expressionName)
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
        def convertFromItemToTable(fromItem: FromItem): Table = {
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
            val aliasName = alias.getName
            aliasList += aliasName
            aggregatePipeline += Map("$project" -> Map("_id" -> 0, aliasName -> "$$ROOT"))
            aliasName
          }
        )
        val baseAliased = alias.nonEmpty
        // an unaliased base table of a join is addressed by its table name like an alias
        if (alias.isEmpty && Option(plainSelect.getJoins).exists(!_.isEmpty)) {
          val tableAlias = sqlTable.getName.trim
          alias = Some(tableAlias)
          aliasList += tableAlias
          aggregatePipeline += Map("$project" -> Map("_id" -> 0, tableAlias -> "$$ROOT"))
        }
        var matchedJoinStatement: List[Expression] = List.empty
        val joinNames                              = ArrayBuffer[String]()
        Option(plainSelect.getJoins)
          .map(_.asScala)
          .getOrElse(List.empty)
          .foreach(
            join => {
              var lookupMap = Map[String, Any]()
              join.getRightItem.getAlias match {
                case null =>
                  lookupMap += "from" -> join.getRightItem.toString
                  lookupMap += "as"   -> join.getRightItem.toString
                case _ =>
                  lookupMap += "from" -> join.getRightItem.toString.replace(join.getRightItem.getAlias.toString, "")
                  lookupMap += "as"   -> join.getRightItem.getAlias.getName
              }
              joinNames += lookupMap("as").toString
              val joinCollectionPrefix = s"${lookupMap("as")}."

              if (join.getOnExpressions != null && !join.getOnExpressions.isEmpty) {
                join.getOnExpressions.asScala.foreach(
                  e => {
                    val equalsTo = e.asInstanceOf[EqualsTo]
                    aliasList += lookupMap("as").toString
                    val primaryCollectionPrefix = s"${alias.getOrElse(sqlTable)}."
                    val expressionList = List(equalsTo.getLeftExpression.toString, equalsTo.getRightExpression.toString)
                      .filter(
                        e => e.contains(joinCollectionPrefix) || e.contains(primaryCollectionPrefix)
                      )
                    if (expressionList.size == 2) {
                      expressionList.foreach {
                        exp =>
                          if (exp.contains(primaryCollectionPrefix)) {
                            lookupMap += "localField" -> exp
                          }
                          if (exp.contains(joinCollectionPrefix)) {
                            lookupMap += "foreignField" -> exp.replace(joinCollectionPrefix, "")
                          }
                      }
                    }
                    else {
                      throw new IllegalArgumentException("join on expression must contain collection and lookup collection")
                    }
                  }
                )
              }
              else {
                val joinStatemt = findEqualStatements(plainSelect.getWhere)
                  .filter(
                    stmt => stmt.getLeftExpression.isInstanceOf[Column] && stmt.getRightExpression.isInstanceOf[Column]
                  )
                  .filter(
                    stmt => {
                      val tableName     = alias.getOrElse(sqlTable.getName.trim)
                      val joinTableName = lookupMap("as").toString
                      val leftMatch = stmt.getLeftExpression
                        .asInstanceOf[Column]
                        .getTable
                        .getName
                        .equalsIgnoreCase(joinTableName) || stmt.getRightExpression.asInstanceOf[Column].getTable.getName.equalsIgnoreCase(tableName)
                      val rightMatch = stmt.getLeftExpression
                        .asInstanceOf[Column]
                        .getTable
                        .getName
                        .equalsIgnoreCase(tableName) || stmt.getRightExpression.asInstanceOf[Column].getTable.getName.equalsIgnoreCase(joinTableName)
                      leftMatch || rightMatch
                    }
                  )
                val letFields   = mutable.Map[String, Any]()
                val matchFields = ArrayBuffer[List[String]]()
                var i           = 0
                joinStatemt.foreach(
                  stmt => {
                    val variableName = s"localVariable$i"
                    letFields += variableName -> ("$" + stmt.getLeftExpression.toString.replace(joinCollectionPrefix, ""))
                    matchFields += List(variableName, stmt.getRightExpression.toString.replace(joinCollectionPrefix, ""))
                    matchedJoinStatement = List(stmt)
                    i += 1
                  }
                )
                lookupMap += "let" -> letFields
                lookupMap += "pipeline" -> List(
                  Map(
                    "$match" -> Map(
                      "$expr" ->
                        Map(
                          "$and" -> matchFields
                            .map(
                              f => Map("$eq" -> List(("$$" + f.head), ("$" + f.last)))
                            )
                            .toList
                        )
                    )
                  )
                )
              }

              if (!aliasList.contains(lookupMap("as").toString)) {
                aliasList += lookupMap("as").toString
              }
              aggregatePipeline += Map("$lookup" -> lookupMap)
              aggregatePipeline += Map("$unwind" -> Map("path" -> s"$$${lookupMap("as")}", "preserveNullAndEmptyArrays" -> false))
            }
          )
        Option(plainSelect.getWhere).foreach {
          where =>
            val filterQuery = mutable.Map[String, Any]()
            parseWhere(where, filterQuery, matchedJoinStatement)
            aggregatePipeline += Map("$match" -> filterQuery)
        }
        val maybeGroupByElement = Option(plainSelect.getGroupBy)
        def isAllColumns(item: Any): Boolean = item.toString.equalsIgnoreCase("*") || item.toString.endsWith(".*")
        val hasAllColumns = selectItems.exists(
          i => isAllColumns(i)
        )
        val baseTableName = sqlTable.getName.trim
        val qualifiers    = (alias.toList ++ List(baseTableName) ++ joinNames).filter(_.nonEmpty)
        val stripQualifier = maybeDistinct.isEmpty && (maybeGroupByElement.nonEmpty || !keepOneDocument)
        def isStar(se: SelectItem[?]): Boolean = isAllColumns(se)
        // the path of a column in the document: a column of the base collection without alias is not nested under its table name
        def sourcePathOf(expression: Expression): String =
          if (stripQualifier && alias.isEmpty && expression.isInstanceOf[Column]) selectLabel(expression.toString, List(baseTableName)) else expression.toString
        def sourcePath(se: SelectItem[?]): String = sourcePathOf(se.getExpression.asInstanceOf[Expression])
        def labelOf(expression: Expression): String =
          if (stripQualifier && expression.isInstanceOf[Column]) selectLabel(expression.toString, qualifiers) else expression.toString
        // `t.*` expands to the fields of t only: the nested document of the base alias or the joined collection
        def expandTable(qualifier: String): Any = {
          val joined = (alias.toList ++ joinNames).find(_.equalsIgnoreCase(qualifier))
          joined match {
            case Some(name) => "$" + name
            case None =>
              if (qualifier.equalsIgnoreCase(baseTableName) && alias.isEmpty) "$$ROOT"
              else throw new IllegalArgumentException(s"unknown table or alias $qualifier in select list")
          }
        }
        def qualifierOf(expression: Expression): String = expression.toString.takeWhile(_ != '.')
        // with an alias or a join the rows are still nested per table: a column that names no table is read from the merged row of all tables
        def rowResolved(expression: Expression): Boolean =
          alias.nonEmpty && stripQualifier && maybeGroupByElement.isEmpty && expression.isInstanceOf[Column] &&
            !qualifiers.exists(_.equalsIgnoreCase(qualifierOf(expression))) && !expression.toString.endsWith("*")
        def mergedRowPath(path: String): Any =
          Map(
            "$let" -> Map(
              "vars" -> Map("row" -> Map("$mergeObjects" -> (alias.toList ++ joinNames).map(expandTable))),
              "in"   -> ("$$row." + path)
            )
          )
        val groupByStrings = maybeGroupByElement.map(_.getGroupByExpressionList.getExpressions.asScala.map(_.toString).toList).getOrElse(List.empty)
        // after $group a column of the group key is found under its plain name
        def outputPath(se: SelectItem[?]): String =
          if (se.getExpression.isInstanceOf[Column] && groupByStrings.contains(se.getExpression.toString)) labelOf(se.getExpression.asInstanceOf[Expression]) else sourcePath(se)
        maybeGroupByElement.foreach(
          gbEl => {
            val groupByExpressions = gbEl.getGroupByExpressionList.getExpressions.asScala.toList
            val groupBy            = groupByExpressions.map(_.toString)
            val groupId            = mutable.Map[String, Any]()
            val group              = mutable.Map[String, Any]()
            // the key of a qualified column is its plain name, the path is read from the (nested) document
            groupByExpressions.foreach(
              g => groupId += labelOf(g) -> ("$" + sourcePathOf(g))
            )
            selectItems.foreach {
              case e: SelectItem[Expression] =>
                val expressionName = e.getExpression.toString
                if (expressionName.toLowerCase().contains("count")) {
                  group += expressionName -> Map("$sum" -> 1)
                }
                else {
                  if (!groupBy.contains(expressionName)) {
                    val espr = expressionName
                      .split('(')
                      .map(_.trim.replace(")", ""))
                      .map(
                        s => ("$" + s)
                      )
                    if (espr.head.equalsIgnoreCase("max")) {
                      group += expressionName -> Map(espr.head -> espr.last)
                    }
                    else {
                      group += expressionName -> Map(espr.head -> espr.last)
                    }
                  }
                }
            }
            val groupMap = Map("_id" -> groupId) ++ group.toMap ++ groupId
              .map {
                case (label, path) => label -> Map("$first" -> path)
              }
              .toMap
            aggregatePipeline += Map("$group" -> groupMap)
          }
        )
        if (maybeGroupByElement.isEmpty && keepOneDocument) {
          val group      = mutable.Map[String, Any]()
          val idGroupMap = mutable.Map()
          selectItems.foreach {
            case se: SelectItem[Expression] =>
              val expressionName = se.getExpression.toString
              if (expressionName.toLowerCase().contains("count")) {
                group += expressionName -> Map("$sum" -> 1)
              }
              else {
                val espr = expressionName
                  .split('(')
                  .map(_.trim.replace(")", ""))
                  .map(
                    s => ("$" + s)
                  )
                val functionName: String = espr.head.toLowerCase match {
                  case "$max" => "$last"
                  case "$min" => "$first"
                  case _      => espr.head
                }
                val expression = if (functionName.equalsIgnoreCase(espr.last)) Map("$first" -> espr.last) else Map(functionName -> espr.last)
                group += expressionName -> expression
              }
          }

          val groupMap = Map("_id" -> idGroupMap) ++ group.toMap
          aggregatePipeline += Map("$group" -> groupMap)
        }
        Option(plainSelect.getOrderByElements).foreach {
          orderBy =>
            aggregatePipeline += Map(
              "$sort" -> orderBy.asScala
                .map(
                  e => e.getExpression.toString -> (if (e.isAsc) 1 else -1)
                )
                .toMap
            )
        }
        Option(plainSelect.getHaving()).foreach {
          having =>
            val filterQuery = mutable.Map[String, Any]()
            parseWhere(having, filterQuery, matchedJoinStatement)
            aggregatePipeline += Map("$match" -> filterQuery)
        }
        val seenLabels = mutable.Map[String, String]()
        selectItems.foreach {
          case se: SelectItem[?] =>
            val expression = se.getExpression.toString
            if (isStar(se)) {
              selectColumns += expression
            }
            else {
              val label = Option(se.getAlias)
                .map(_.getName)
                .getOrElse(
                  if (stripQualifier && se.getExpression.isInstanceOf[Column]) selectLabel(expression, qualifiers) else expression
                )
              if (stripQualifier) {
                val column = se.getExpression.isInstanceOf[Column]
                val qualifier = qualifierOf(se.getExpression.asInstanceOf[Expression])
                if (column && baseAliased && qualifier.equalsIgnoreCase(baseTableName) && !qualifiers.filterNot(_.equalsIgnoreCase(baseTableName)).exists(_.equalsIgnoreCase(qualifier))) {
                  throw new IllegalArgumentException(s"unknown table or alias $qualifier in select list")
                }
                // the same column with and without qualifier is one column
                val source = if (column && se.getAlias == null && joinNames.isEmpty) label.toLowerCase else expression.toLowerCase
                seenLabels.get(label.toLowerCase).filterNot(_ == source).foreach {
                  _ => throw new IllegalArgumentException(s"ambiguous column '$label', use an alias")
                }
                seenLabels += label.toLowerCase -> source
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
                val column = se.getExpression.asInstanceOf[Expression]
                List(Map(label -> (if (rowResolved(column)) mergedRowPath(column.toString) else "$" + sourcePath(se))))
              }
          }
          aggregatePipeline += Map("$replaceWith" -> Map("$mergeObjects" -> parts.toList))
        }
        if (selectItems.nonEmpty && !hasAllColumns) {
          val addFields = selectItems.filter {
            case e: SelectItem[Expression] => e.getAlias != null || rowResolved(e.getExpression)
          }
          val fields: Map[String, Any] = addFields
            .map(_.asInstanceOf[SelectItem[Expression]])
            .map(
              e =>
                Option(e.getAlias).map(_.getName).getOrElse(e.getExpression.toString) ->
                  (if (rowResolved(e.getExpression)) mergedRowPath(e.getExpression.toString) else "$" + outputPath(e))
            )
            .toMap

          if (fields.nonEmpty) {
            aggregatePipeline += Map("$addFields" -> fields)
          }
          aggregatePipeline += Map(
            "$project" -> selectItems
              .filterNot(
                s => isAllColumns(s)
              )
              .map {
                case e: SelectItem[Expression] =>
                  e.getAlias match {
                    case null =>
                      var expressionName = outputPath(e)
                      var removedPrefix  = false
                      if (expressionName.startsWith("(")) {
                        expressionName = expressionName.substring(1)
                        removedPrefix = true
                      }
                      if (removedPrefix && expressionName.endsWith(")")) {
                        expressionName = expressionName.substring(0, expressionName.length - 1)
                      }
                      expressionName = expressionName.trim
                      expressionName -> 1
                    case _ =>
                      e.getAlias.getName -> 1
                  }
                case _ => throw new IllegalArgumentException("not supported sql command type")
              }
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
        maybeDistinct.foreach {
          _ =>
            val groupMap: mutable.Map[String, Any] = mutable.Map()
            selectItems.foreach {
              case e: SelectItem[Expression] =>
                var expressionName = e.getExpression.toString
                var prefixRemoved  = false
                if (expressionName.startsWith("(")) {
                  expressionName = expressionName.substring(1)
                  prefixRemoved = true
                }
                if (prefixRemoved && expressionName.endsWith(")")) {
                  expressionName = expressionName.substring(0, expressionName.length - 1)
                }
                expressionName = expressionName.trim
                if (expressionName.contains("count")) {
                  groupMap += expressionName -> Map("$sum" -> 1)
                }
                else {
                  val espr = expressionName
                    .split('(')
                    .map(_.trim.replace(")", ""))
                    .map(
                      s => ("$" + s)
                    )
                  if (espr.head.equalsIgnoreCase(espr.last)) {
                    groupMap += expressionName -> Map("$first" -> espr.last)
                  }
                  else {
                    groupMap += expressionName -> Map(espr.head -> espr.last)
                  }
                }
            }
            groupMap.put(
              "_id",
              groupMap.keys
                .map(
                  s => s -> ("$" + s)
                )
                .toMap
            )
            aggregatePipeline += Map("$group" -> groupMap.toMap)
            if (plainSelect.getOrderByElements != null) {
              aggregatePipeline += Map(
                "$sort" -> plainSelect.getOrderByElements.asScala
                  .map(
                    e => e.getExpression.toString -> (if (e.isAsc) 1 else -1)
                  )
                  .toMap
              )
            }
        }
        Option(plainSelect.getOffset).foreach {
          offset =>
            aggregatePipeline += Map("$skip" -> convertValue(offset.getOffset))
        }
        Option(plainSelect.getLimit).foreach {
          limit =>
            aggregatePipeline += Map("$limit" -> convertValue(limit.getRowCount))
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
        case e: OrExpression =>
          findEqualStatementsRec(e.getLeftExpression)
          findEqualStatementsRec(e.getRightExpression)
        case _ =>
          ""
      }
    }
    findEqualStatementsRec(getWhere)
    equalStatements
  }

  private def convertInsertStatement(insert: Insert): Unit = {
    val columns: List[String] = Option(insert.getColumns).map(_.asScala).getOrElse(List.empty).map(_.getColumnName).toList
    if (columns.isEmpty) {
      throw new IllegalArgumentException("column names must be specified")
    }
    var singleDocumentCreated                 = false
    val baseExpressionList: ExpressionList[_] = insert.getSelect.getValues.getExpressions
    baseExpressionList.asScala.foreach {
      case e: ParenthesedExpressionList[Expression] =>
        val document = mutable.Map[String, Any]()
        columns.foreach(
          colName => document += colName -> convertValue(e.get(columns.indexOf(colName)))
        )
        documentsToInsert += document.toMap
      case _ =>
        try {
          if (!singleDocumentCreated) {
            val document = mutable.Map[String, Any]()
            columns.foreach(
              colName => document += colName -> convertValue(baseExpressionList.get(columns.indexOf(colName)).asInstanceOf[Expression])
            )
            documentsToInsert += document.toMap
          }
          singleDocumentCreated = true
        }
        catch {
          case t: Throwable =>
            throw new IllegalArgumentException("not supported expression list")
        }
    }

    sqlCommandType = SQLCommandType.Insert
    sqlTable = insert.getTable
  }

  private def convertUpdateStatement(update: Update): Unit = {
    val filter = Option(update.getWhere)
      .map {
        where =>
          val filterQuery = mutable.Map[String, Any]()
          parseWhere(where, filterQuery, List.empty)
          filterQuery.toMap
      }
      .getOrElse(Map.empty)
    updateOrDeleteFilter = Some(filter)

    val updateSetElement = mutable.Map[String, Any]()
    Option(update.getUpdateSets)
      .map(_.asScala)
      .getOrElse(List.empty)
      .foreach(
        set => {
          val columns: List[String] = Option(set.getColumns).map(_.asScala).getOrElse(List.empty).map(_.getColumnName).toList
          if (columns.isEmpty) {
            throw new IllegalArgumentException("column names must be specified")
          }
          columns
            .foreach(
              colName => updateSetElement += colName -> convertValue(set.getValue(columns.indexOf(colName)))
            )
        }
      )
    if (updateSetElement.nonEmpty) {
      this.setElement = Some(updateSetElement.toMap)
    }
    sqlCommandType = SQLCommandType.Update
    sqlTable = update.getTable
  }

  private def convertDeleteStatement(delete: Delete): Unit = {
    val filter = Option(delete.getWhere)
      .map {
        where =>
          val filterQuery = mutable.Map[String, Any]()
          parseWhere(where, filterQuery, List.empty)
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
    mongoIndexOptions.name(indexToCreate.getName)
    indexToCreate.getType match {
      case "UNIQUE" =>
        mongoIndexOptions.unique(true)
      case _ =>
        ""
    }
    indexOptions = Some(mongoIndexOptions)
    setElement = Some(ascending(indexToCreate.getColumns.asScala.map(_.getColumnName).toSeq: _*))
  }
}

object MongoSqlQueryHolder {

  // SQL LIKE: consecutive % collapse to one .* (avoids catastrophic backtracking), _ matches one char, everything else is literal
  // With an escape character, the escape followed by %, _ or the escape itself stands for that literal character; any other use is rejected.
  private[mongodb] def likeToRegex(pattern: String, escape: Option[Char] = None): String = {
    val builder            = new StringBuilder("^")
    var previousWasPercent = false
    var i                  = 0
    def literal(c: Char): Unit = {
      previousWasPercent = false
      builder.append(RegexEscape.literal(c))
    }
    while (i < pattern.length) {
      val c = pattern.charAt(i)
      if (escape.contains(c)) {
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
        if (!previousWasPercent) builder.append(".*")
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
    builder.append("$").toString
  }

  def stringToStatement(sql: String, charset: String = "UTF-8"): Statement = {
    try {
      val stream: java.io.InputStream = new java.io.ByteArrayInputStream(sql.getBytes(charset))
      val jSqlParser                  = new CCJSqlParser(new StreamProvider(stream, charset))
      val statements                  = jSqlParser.Statements().getStatements.asScala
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
    }
  }

  def apply(statement: net.sf.jsqlparser.statement.Statement): MongoSqlQueryHolder = new MongoSqlQueryHolder(statement)

  def apply(sql: String, charset: String = "UTF-8"): MongoSqlQueryHolder = {
    new MongoSqlQueryHolder(stringToStatement(sql, charset))
  }

}
