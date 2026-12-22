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
import org.mongodb.scala.model.Indexes
import org.mongodb.scala.model.Sorts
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

private[sql] trait DmlConverter {
  self: MongoSqlQueryHolder =>
  import ConcatText._
  import SqlNames._

  // the field path of a column in the UPDATE: quotes are removed, the qualifier (the alias, or the table name without an alias) is dropped,
  // the qualified name of an unaliased table too, any other qualifier is a nested path; a part that is empty or starts with $ is rejected (it would be an operator or a variable)
  private[sql] def updateColumnPath(column: net.sf.jsqlparser.schema.Column): String = columnPathParts(column).mkString(".")

  private[sql] def columnPathParts(column: net.sf.jsqlparser.schema.Column): List[String] = {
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

  private[sql] def convertInsertStatement(insert: Insert): Unit = {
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

  private[sql] def convertUpdateStatement(update: Update): Unit = {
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

  private[sql] def convertDeleteStatement(delete: Delete): Unit = {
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

  private[sql] def convertCreateIndexStatement(createIndex: CreateIndex): Unit = {
    sqlTable = createIndex.getTable
    sqlCommandType = SQLCommandType.CreateIndex
    val mongoIndexOptions = IndexOptions()
    val indexToCreate     = Option(createIndex.getIndex).getOrElse(throw new IllegalArgumentException("index must be defined"))
    mongoIndexOptions.name(Option(indexToCreate.getName).map(unquoteParts).orNull)
    // only the plain and the UNIQUE index exist in MongoDB: other types (FULLTEXT, SPATIAL, ...) and a USING method (HASH, BTREE) are not silently ignored
    Option(indexToCreate.getType).map(_.trim).filter(_.nonEmpty).map(_.toUpperCase(java.util.Locale.ROOT)) match {
      case Some("UNIQUE") => mongoIndexOptions.unique(true)
      case Some(other)    => throw new SqlCommandNotSupportedException(s"CREATE $other INDEX is not supported, only INDEX and UNIQUE INDEX")
      case None           => ()
    }
    Option(indexToCreate.getUsing).map(_.trim).filter(_.nonEmpty).foreach {
      using => throw new SqlCommandNotSupportedException(s"CREATE INDEX ... USING $using is not supported")
    }
    // a trailing `USING HASH` is parsed as tail parameter of the statement
    Option(createIndex.getTailParameters).filter(!_.isEmpty).foreach {
      tail => throw new SqlCommandNotSupportedException(s"CREATE INDEX ... ${tail.asScala.mkString(" ")} is not supported")
    }
    indexOptions = Some(mongoIndexOptions)
    // every column is ascending or, with DESC, descending
    val keys = indexToCreate.getColumns.asScala.map {
      c =>
        val descending = Option(c.getSortOrder).exists(_.toString.equalsIgnoreCase("DESC")) ||
          Option(c.getParams).exists(_.asScala.exists(_.equalsIgnoreCase("DESC")))
        if (descending) Sorts.descending(unquoteParts(c.getColumnName)) else Sorts.ascending(unquoteParts(c.getColumnName))
    }
    setElement = Some(Indexes.compoundIndex(keys.toSeq*))
  }
}
