package dev.mongocamp.driver.mongodb.jdbc.resultSet

import dev.mongocamp.driver.mongodb._
import dev.mongocamp.driver.mongodb.jdbc.MongoJdbcCatalog
import java.sql.ResultSetMetaData
import java.sql.SQLException
import org.mongodb.scala.bson.BsonBoolean
import org.mongodb.scala.bson.BsonDateTime
import org.mongodb.scala.bson.BsonDecimal128
import org.mongodb.scala.bson.BsonInt32
import org.mongodb.scala.bson.BsonInt64
import org.mongodb.scala.bson.BsonNumber
import org.mongodb.scala.bson.BsonObjectId
import org.mongodb.scala.bson.BsonString
import org.mongodb.scala.bson.BsonTimestamp
import org.mongodb.scala.Document

class MongoDbResultSetMetaData extends ResultSetMetaData {
  private var document: Document                = null
  private var collectionDao: MongoDAO[Document] = null
  private var keySet: List[String]              = List.empty

  // test seam: the row copies (NestedPath.copyWith) made while the metadata was built, must stay 0
  private[jdbc] var rowCopies: Int = 0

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

  // `nested` are the nested path labels of the select list: their type comes from the first row that has the value, the rows are not copied
  private[jdbc] def this(dao: MongoDAO[Document], data: Iterable[Document], keySet: List[String], nested: Array[(String, Array[String])]) = {
    this()
    // without rows the columns come from the select list, a `*` has no field to expand and gives no column
    val copiesBefore  = NestedPath.copiesOnThisThread
    val row: Document = if (data.isEmpty) Document() else extractDocumentFromDataList(data, nested)
    this.rowCopies = (NestedPath.copiesOnThisThread - copiesBefore).toInt
    this.document = row
    this.collectionDao = dao
    this.keySet = keySet
  }

  private[jdbc] def this(dao: MongoDAO[Document], data: Vector[Document], keySet: List[String]) = {
    this(dao, data: Iterable[Document], keySet, Array.empty[(String, Array[String])])
  }

  def this(dao: MongoDAO[Document], data: List[Document], keySet: List[String]) = {
    this(dao, data.toVector, keySet)
  }

  private def extractDocumentFromDataList(data: Iterable[Document], nested: Array[(String, Array[String])] = Array.empty): Document = {
    if (data.isEmpty) throw new SQLException("No data in ResultSet")
    // one pass: the first non-null value of a key decides (a null stays only for a key without any value), the order is the order of first appearance;
    // only the rows the result set holds are read
    val union = scala.collection.mutable.LinkedHashMap.empty[String, org.mongodb.scala.bson.BsonValue]
    data.foreach(
      doc =>
        doc.iterator.foreach {
          case (key, value) => if (!union.get(key).exists(!_.isNull)) union.put(key, value)
        }
    )
    val bson = new org.bson.BsonDocument()
    union.foreach {
      case (key, value) => bson.put(key, value)
    }
    // a nested path label takes the first hit in row order (the literal key or the nested value), written directly into the union
    nested.foreach {
      case (label, path) =>
        val values = data.iterator
          .map(
            doc => doc.get(label).orElse(NestedPath.resolve(doc, path))
          )
          .collect {
            case Some(v) => v
          }
        // the first non-null value, else the first value
        val first = if (values.hasNext) Some(values.next()) else None
        first.foreach(
          f => bson.put(label, if (!f.isNull) f else values.find(!_.isNull).getOrElse(f))
        )
    }
    Document(bson)
  }

  private def isStarMarker(key: String): Boolean = key == "*" || key.endsWith(".*")

  // the columns in select order: aliases and columns by label, `*` and `t.*` expand to the remaining fields of the rows
  // the field names in document order (`Document.keys` is a Set, which loses the order for more than four fields)
  private def documentKeys: Vector[String] = document.iterator.map(_._1).toVector

  private lazy val columns: Vector[String] = {
    if (keySet.isEmpty) {
      documentKeys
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
      val expanded = documentKeys.filterNot(explicit.contains)
      cleaned
        .flatMap(
          key => if (isStarMarker(key)) expanded else Vector(key)
        )
        .distinct
        .toVector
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

  override def isSigned(column: Int): Boolean = getColumnType(column) match {
    case java.sql.Types.INTEGER | java.sql.Types.BIGINT | java.sql.Types.DOUBLE | java.sql.Types.DECIMAL => true
    case _                                                                                               => false
  }

  override def getColumnDisplaySize(column: Int): Int = Int.MaxValue

  override def getSchemaName(column: Int): String = if (collectionDao == null) "" else collectionDao.databaseName

  override def getPrecision(column: Int): Int = 0

  override def getScale(column: Int): Int = 0

  override def getTableName(column: Int): String = if (collectionDao == null) "" else collectionDao.name

  override def getCatalogName(column: Int): String = if (collectionDao == null) "" else MongoJdbcCatalog.Name

  override def getColumnType(column: Int): Int = {
    document.get(getColumnLabel(column)).orNull match {
      case _: BsonInt32      => java.sql.Types.INTEGER
      case _: BsonInt64      => java.sql.Types.BIGINT
      case _: BsonDecimal128 => java.sql.Types.DECIMAL
      case _: BsonNumber     => java.sql.Types.DOUBLE
      case _: BsonString     => java.sql.Types.VARCHAR
      case _: BsonBoolean    => java.sql.Types.BOOLEAN
      case _: BsonDateTime   => java.sql.Types.TIMESTAMP
      case _: BsonTimestamp  => java.sql.Types.TIMESTAMP
      case _: BsonObjectId   => java.sql.Types.VARCHAR
      case _                 => java.sql.Types.NULL
    }
  }

  override def getColumnTypeName(column: Int): String = {
    getColumnType(column) match {
      case java.sql.Types.INTEGER   => "INTEGER"
      case java.sql.Types.BIGINT    => "BIGINT"
      case java.sql.Types.DOUBLE    => "DOUBLE"
      case java.sql.Types.VARCHAR   => "VARCHAR"
      case java.sql.Types.BOOLEAN   => "BOOLEAN"
      case java.sql.Types.TIMESTAMP => "TIMESTAMP"
      case java.sql.Types.DECIMAL   => "DECIMAL"
      case java.sql.Types.STRUCT    => "STRUCT"
      case _                        => "NULL"
    }
  }

  override def isReadOnly(column: Int): Boolean = false

  override def isWritable(column: Int): Boolean = true

  override def isDefinitelyWritable(column: Int): Boolean = true

  override def getColumnClassName(column: Int): String = {
    // an ObjectId column is a VARCHAR, but getObject returns the ObjectId
    if (document.get(getColumnLabel(column)).orNull.isInstanceOf[BsonObjectId]) return classOf[org.bson.types.ObjectId].getName
    getColumnType(column) match {
      case java.sql.Types.INTEGER   => classOf[java.lang.Integer].getName
      case java.sql.Types.BIGINT    => classOf[java.lang.Long].getName
      case java.sql.Types.DOUBLE    => classOf[java.lang.Double].getName
      case java.sql.Types.VARCHAR   => classOf[java.lang.String].getName
      case java.sql.Types.BOOLEAN   => classOf[java.lang.Boolean].getName
      case java.sql.Types.TIMESTAMP => classOf[java.sql.Timestamp].getName
      case java.sql.Types.DECIMAL   => classOf[java.math.BigDecimal].getName
      case java.sql.Types.STRUCT    => classOf[java.lang.Object].getName
      case _                        => classOf[java.lang.String].getName
    }
  }

  override def unwrap[T](iface: Class[T]): T = {
    if (iface != null && iface.isInstance(this)) iface.cast(this) else throw new java.sql.SQLException("not a wrapper for " + iface)
  }

  override def isWrapperFor(iface: Class[?]): Boolean = iface != null && iface.isInstance(this)

  private lazy val labelIndex: Map[String, Int] = columns.zipWithIndex.map {
    case (label, position) => label -> (position + 1)
  }.toMap

  def getColumnIndex(columnLabel: String): Int = labelIndex.getOrElse(columnLabel, 0)
}

private[jdbc] object NestedPath {

  // row copies per thread, read by the metadata as a test seam (one increment per copied row)
  private val copies = new ThreadLocal[Array[Long]] {
    override def initialValue(): Array[Long] = Array(0L)
  }

  private[jdbc] def copiesOnThisThread: Long = copies.get()(0)

  /** The row with the values of nested path labels added: a shallow copy. Every row copy of the result set and its metadata goes through here, so it is
    * counted.
    */
  def copyWith(row: Document, additions: Seq[(String, org.mongodb.scala.bson.BsonValue)]): Document = {
    copies.get()(0) += 1
    row ++ additions
  }

  /** The value at the path (`address.city` as `Array("address", "city")`) in the row, if every step is a document. */
  def resolve(row: Document, path: Array[String]): Option[org.mongodb.scala.bson.BsonValue] =
    path.foldLeft(Option(row.toBsonDocument: org.mongodb.scala.bson.BsonValue))(
      (node, key) =>
        node
          .filter(_.isDocument)
          .flatMap(
            n => Option(n.asDocument().get(key))
          )
    )
}
