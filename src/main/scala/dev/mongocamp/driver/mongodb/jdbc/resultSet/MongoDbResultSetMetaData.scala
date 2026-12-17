package dev.mongocamp.driver.mongodb.jdbc.resultSet

import dev.mongocamp.driver.mongodb._
import java.sql.ResultSetMetaData
import java.sql.SQLException
import org.mongodb.scala.bson.BsonBoolean
import org.mongodb.scala.bson.BsonInt32
import org.mongodb.scala.bson.BsonInt64
import org.mongodb.scala.bson.BsonNumber
import org.mongodb.scala.bson.BsonString
import org.mongodb.scala.Document

class MongoDbResultSetMetaData extends ResultSetMetaData {
  private var document: Document                = _
  private var collectionDao: MongoDAO[Document] = _
  private var keySet: List[String]              = List.empty

  def this(dao: MongoDAO[Document]) = {
    this()
    val row: Document = extractDocumentFromDataList(dao.findAggregated(List(Map("$sample" -> Map("size" -> 500)))).resultList())
    this.document = row
    this.collectionDao = dao
  }

  def this(dao: MongoDAO[Document], document: Document) = {
    this()
    this.document = document
    this.collectionDao = dao
  }

  def this(dao: MongoDAO[Document], data: List[Document]) = {
    this()
    val row: Document = extractDocumentFromDataList(data)
    this.document = row
    this.collectionDao = dao
  }

  def this(dao: MongoDAO[Document], data: List[Document], keySet: List[String]) = {
    this()
    // without rows the columns come from the select list (unless a `*` needs the fields of a row)
    val row: Document = if (data.isEmpty && keySet.nonEmpty && !keySet.exists(isStarMarker)) Document() else extractDocumentFromDataList(data)
    this.document = row
    this.collectionDao = dao
    this.keySet = keySet
  }

  private def extractDocumentFromDataList(data: List[Document]) = {
    var row          = data.headOption.getOrElse(throw new SQLException("No data in ResultSet")).copy()
    val distinctKeys = data.flatMap(_.keys).distinct
    val missingKeys  = distinctKeys.diff(row.keys.toSeq)
    missingKeys.foreach(
      key => {
        data
          .find(_.get(key).nonEmpty)
          .map(
            doc => row = row.updated(key, doc.get(key).get)
          )
      }
    )
    row
  }

  private def isStarMarker(key: String): Boolean = key == "*" || key.endsWith(".*")

  // the columns in select order: aliases and columns by label, `*` and `t.*` expand to the remaining fields of the rows
  private lazy val columns: List[String] = {
    if (keySet.isEmpty) {
      document.keys.toList
    }
    else {
      val cleaned = keySet.map(
        key => {
          var label = key
          if (label.startsWith("(")) {
            label = label.substring(1, label.length - 1)
          }
          if (label.endsWith("(")) {
            label = label.substring(0, label.length - 1)
          }
          label
        }
      )
      val explicit = cleaned.filterNot(isStarMarker).toSet
      val expanded = document.keys.filterNot(explicit.contains).toList
      cleaned.flatMap(
        key => if (isStarMarker(key)) expanded else List(key)
      ).distinct
    }
  }

  override def getColumnCount: Int = columns.size

  override def getColumnLabel(column: Int): String = {
    if (column < 1 || column > columns.size) {
      throw new SQLException("Column index out of range: " + column)
    }
    columns(column - 1)
  }

  override def getColumnName(column: Int): String = getColumnLabel(column)

  override def isAutoIncrement(column: Int): Boolean = false

  override def isCaseSensitive(column: Int): Boolean = true

  override def isSearchable(column: Int): Boolean = true

  override def isCurrency(column: Int): Boolean = false

  override def isNullable(column: Int): Int = ResultSetMetaData.columnNullable

  override def isSigned(column: Int): Boolean = false

  override def getColumnDisplaySize(column: Int): Int = Int.MaxValue

  override def getSchemaName(column: Int): String = collectionDao.databaseName

  override def getPrecision(column: Int): Int = 0

  override def getScale(column: Int): Int = 0

  override def getTableName(column: Int): String = collectionDao.name

  override def getCatalogName(column: Int): String = collectionDao.name

  override def getColumnType(column: Int): Int = {
    document.get(getColumnLabel(column)).orNull match {
      case _: BsonInt32   => java.sql.Types.INTEGER
      case _: BsonInt64   => java.sql.Types.BIGINT
      case _: BsonNumber  => java.sql.Types.DOUBLE
      case _: BsonString  => java.sql.Types.VARCHAR
      case _: BsonBoolean => java.sql.Types.BOOLEAN
//      case _: Document    => java.sql.Types.STRUCT // todo: check if this is correct
      case _ => java.sql.Types.NULL
    }
  }

  override def getColumnTypeName(column: Int): String = {
    getColumnType(column) match {
      case java.sql.Types.INTEGER => "INTEGER"
      case java.sql.Types.BIGINT  => "BIGINT"
      case java.sql.Types.DOUBLE  => "DOUBLE"
      case java.sql.Types.VARCHAR => "VARCHAR"
      case java.sql.Types.BOOLEAN => "BOOLEAN"
      case java.sql.Types.STRUCT  => "STRUCT"
      case _                      => "NULL"
    }
  }

  override def isReadOnly(column: Int): Boolean = false

  override def isWritable(column: Int): Boolean = true

  override def isDefinitelyWritable(column: Int): Boolean = true

  override def getColumnClassName(column: Int): String = {
    getColumnType(column) match {
      case java.sql.Types.INTEGER => classOf[java.lang.Integer].getName
      case java.sql.Types.BIGINT  => classOf[java.lang.Long].getName
      case java.sql.Types.DOUBLE  => classOf[java.lang.Double].getName
      case java.sql.Types.VARCHAR => classOf[java.lang.String].getName
      case java.sql.Types.BOOLEAN => classOf[java.lang.Boolean].getName
      case java.sql.Types.STRUCT  => classOf[java.lang.Object].getName
      case _                      => classOf[java.lang.String].getName
    }
  }

  override def unwrap[T](iface: Class[T]): T = null.asInstanceOf[T]

  override def isWrapperFor(iface: Class[_]): Boolean = false

  def getColumnIndex(columnLabel: String): Int = columns.indexOf(columnLabel) + 1
}
