package dev.mongocamp.driver.mongodb.jdbc.resultSet

import dev.mongocamp.driver.mongodb._
import dev.mongocamp.driver.mongodb.bson.BsonConverter
import dev.mongocamp.driver.mongodb.jdbc.MongoJdbcCloseable
import dev.mongocamp.driver.mongodb.jdbc.SqlDateTimeConverter
import java.io.ByteArrayInputStream
import java.io.InputStream
import java.io.Reader
import java.io.StringReader
import java.net.URI
import java.net.URL
import java.nio.charset.StandardCharsets
import java.sql
import java.sql.Blob
import java.sql.Clob
import java.sql.Date
import java.sql.NClob
import java.sql.Ref
import java.sql.ResultSet
import java.sql.ResultSetMetaData
import java.sql.RowId
import java.sql.SQLException
import java.sql.SQLWarning
import java.sql.SQLXML
import java.sql.Statement
import java.sql.Time
import java.sql.Timestamp
import java.time.Instant
import java.util
import java.util.Calendar
import java.util.concurrent.TimeUnit
import javax.sql.rowset.serial.SerialBlob
import javax.sql.rowset.serial.SerialClob
import org.bson.conversions.Bson
import org.mongodb.scala.bson.collection.immutable.Document
import org.mongodb.scala.model.Filters
import org.mongodb.scala.MongoCollection
import org.mongodb.scala.bson.BsonDouble
import org.mongodb.scala.bson.BsonInt32
import org.mongodb.scala.bson.BsonInt64
import org.mongodb.scala.bson.BsonObjectId
import org.mongodb.scala.bson.BsonString
import org.mongodb.scala.documentToUntypedDocument
import scala.concurrent.duration.Duration
import scala.util.Try

class MongoDbResultSet private[jdbc] (collectionDao: MongoDAO[Document], source: RowSource, queryTimeOut: Int, keySet: List[String])
    extends ResultSet
    with MongoJdbcCloseable {
  def this(collectionDao: MongoDAO[Document], data: List[Document], queryTimeOut: Int, keySet: List[String] = List.empty) =
    this(collectionDao, new ListRowSource(if (data == null) Vector.empty[Document] else data.toVector), queryTimeOut, keySet)

  /** Set by the statement that created the result set: a result set of a closed connection is closed as well. */
  @volatile private[jdbc] var connectionClosed: () => Boolean = () => false

  override protected def checkClosed(): Unit = {
    super.checkClosed()
    if (connectionClosed()) {
      throw new SQLException("Closed MongoJdbcConnection")
    }
  }

  override def isClosed: Boolean = super.isClosed || connectionClosed()

  private var currentRow: Document = _
  private var rawRow: Document     = null
  private var index: Int           = 0

  private[jdbc] def fetched: Int = source.fetched

  private[jdbc] var nestedRowCopies: Int = 0

  // a selected nested path (`SELECT address.city`) is stored nested in the document but labelled with the path: make it readable by its label
  private lazy val nestedLabels: List[String] = keySet.filter(
    label => label.contains(".") && !label.endsWith(".*") && !label.startsWith("(")
  )

  // the paths are split once, not per row
  private lazy val nestedPaths: Array[(String, Array[String])] = nestedLabels.map(label => (label, label.split('.'))).toArray

  // the row with the values of the nested path labels, one shallow copy per row (the raw row itself if there is nothing to add)
  private def resolveNested(row: Document): (Document, Boolean) = {
    if (nestedPaths.isEmpty) (row, false)
    else {
      val additions = nestedPaths.flatMap {
        case (label, path) => if (row.contains(label)) None else NestedPath.resolve(row, path).map(v => label -> v)
      }
      if (additions.isEmpty) (row, false) else (NestedPath.copyWith(row, additions.toSeq), true)
    }
  }

  // test seam: called with the rows handed to the metadata (must be the rows of the source itself, not copies); keeps nothing
  private[jdbc] var onMetadataRows: Iterable[Document] => Unit = _ => ()

  // the metadata reads the raw rows, nested path labels are resolved by it without copying the rows
  private lazy val metaData = {
    val rows = source.metadataRows
    onMetadataRows(rows)
    new MongoDbResultSetMetaData(collectionDao, rows, keySet, nestedPaths)
  }

  /** The row as selected (without the values resolved for the labels of nested paths). */
  def getDocument: Document = rawRow

  // the resolved nested path labels exist only for reading, they are not part of the row that is written back
  private def writableRow: Document = {
    if (currentRow == null || rawRow == null) {
      throw new SQLException("the result set is not positioned on a row")
    }
    nestedLabels.filterNot(rawRow.contains).foldLeft(currentRow)((row, label) => row - label)
  }

  private val sourceClosed = new java.util.concurrent.atomic.AtomicBoolean(false)

  // the source is closed once (also for concurrent or repeated calls), the result set is closed even if the source throws
  override def close(): Unit = {
    try {
      if (sourceClosed.compareAndSet(false, true)) source.close()
    }
    finally super.close()
  }

  override def next(): Boolean = {
    checkClosed()
    if (source.hasNext) {
      val raw             = source.next()
      val (resolved, did) = resolveNested(raw)
      if (did) nestedRowCopies += 1
      currentRow = resolved
      rawRow = raw
      index += 1
      true
    }
    else {
      currentRow = null
      rawRow = null
      false
    }
  }

  private var lastWasNull: Boolean = false

  override def wasNull(): Boolean = {
    checkClosed()
    lastWasNull
  }

  override def getString(columnIndex: Int): String = {
    checkClosed()
    getString(metaData.getColumnName(columnIndex))
  }

  override def getBoolean(columnIndex: Int): Boolean = {
    checkClosed()
    getBoolean(metaData.getColumnName(columnIndex))
  }

  override def getByte(columnIndex: Int): Byte = {
    checkClosed()
    getInt(columnIndex).toByte
  }

  override def getShort(columnIndex: Int): Short = {
    checkClosed()
    getInt(columnIndex).toShort
  }

  override def getInt(columnIndex: Int): Int = {
    checkClosed()
    getLong(columnIndex).toInt
  }

  override def getLong(columnIndex: Int): Long = {
    checkClosed()
    getDouble(columnIndex).toLong
  }

  override def getFloat(columnIndex: Int): Float = {
    checkClosed()
    getDouble(columnIndex).toFloat
  }

  override def getDouble(columnIndex: Int): Double = {
    checkClosed()
    getDouble(metaData.getColumnName(columnIndex))
  }

  override def getBigDecimal(columnIndex: Int, scale: Int): java.math.BigDecimal = {
    checkClosed()
    getBigDecimal(metaData.getColumnName(columnIndex), scale)
  }

  override def getBytes(columnIndex: Int): Array[Byte] = {
    checkClosed()
    getBytes(metaData.getColumnName(columnIndex))
  }

  override def getDate(columnIndex: Int): Date = getDate(metaData.getColumnName(columnIndex))

  override def getTime(columnIndex: Int): Time = getTime(metaData.getColumnName(columnIndex))

  override def getTimestamp(columnIndex: Int): Timestamp = getTimestamp(metaData.getColumnName(columnIndex))

  override def getAsciiStream(columnIndex: Int): InputStream = getAsciiStream(metaData.getColumnName(columnIndex))

  override def getUnicodeStream(columnIndex: Int): InputStream = {
    checkClosed()
    null
  }

  override def getBinaryStream(columnIndex: Int): InputStream = {
    checkClosed()
    null
  }

  override def getString(columnLabel: String): String = {
    checkClosed()
    markNullState(columnLabel)
    currentRow.get(columnLabel) match {
      case Some(value) =>
        value match {
          case v: BsonString   => v.getValue
          case v: BsonObjectId => v.asObjectId().getValue.toHexString
          case _               => Option(BsonConverter.fromBson(value)).map(_.toString).orNull
        }
      case None => null
    }
  }

  private def requireColumn(columnLabel: String): Unit = {
    if (!currentRow.contains(columnLabel) && metaData.getColumnIndex(columnLabel) <= 0) {
      throw new SQLException("Column not found: " + columnLabel)
    }
  }

  // every label getter checks the column and records whether the value is SQL NULL (missing or null) for wasNull()
  private def markNullState(columnLabel: String): Unit = {
    requireColumn(columnLabel)
    lastWasNull = currentRow.get(columnLabel).forall(_.isNull)
  }

  override def getBoolean(columnLabel: String): Boolean = {
    checkClosed()
    markNullState(columnLabel)
    currentRow.getBoolean(columnLabel)
  }

  override def getByte(columnLabel: String): Byte = {
    checkClosed()
    getInt(columnLabel).toByte
  }

  override def getShort(columnLabel: String): Short = {
    checkClosed()
    getInt(columnLabel).toShort
  }

  override def getInt(columnLabel: String): Int = {
    checkClosed()
    getDouble(columnLabel).toInt
  }

  override def getLong(columnLabel: String): Long = {
    checkClosed()
    getDouble(columnLabel).toLong
  }

  override def getFloat(columnLabel: String): Float = {
    checkClosed()
    getDouble(columnLabel).toFloat
  }

  override def getDouble(columnLabel: String): Double = {
    checkClosed()
    markNullState(columnLabel)
    // the label is a key of the row (also a flat key with a dot like `sum(p.age)`), otherwise a nested path
    val value: Any = currentRow.get(columnLabel).map(BsonConverter.fromBson).getOrElse(currentRow.getValue(columnLabel))
    value match {
      case n: java.lang.Number => n.doubleValue()
      case _ =>
        Option(value)
          .flatMap(
            v => Try(v.toString.toDouble).toOption
          )
          .getOrElse(0)
    }
  }

  override def getBigDecimal(columnLabel: String, scale: Int): java.math.BigDecimal = {
    checkClosed()
    val value = getDouble(columnLabel)
    if (lastWasNull) null else new java.math.BigDecimal(value).setScale(scale)
  }

  override def getBytes(columnLabel: String): Array[Byte] = {
    checkClosed()
    val text = getString(columnLabel)
    if (text == null) {
      null
    }
    else {
      text
        .replace("[", "")
        .replace("]", "")
        .split(",")
        .filterNot(
          s => s.trim.isEmpty
        )
        .map(_.trim.toByte)
    }
  }

  override def getDate(columnLabel: String): Date = getDate(columnLabel, null.asInstanceOf[Calendar])

  override def getTime(columnLabel: String): Time = getTime(columnLabel, null.asInstanceOf[Calendar])

  override def getTimestamp(columnLabel: String): Timestamp = {
    checkClosed()
    instantOption(columnLabel).map(Timestamp.from).orNull
  }

  override def getAsciiStream(columnLabel: String): InputStream = {
    checkClosed()
    Option(getString(columnLabel)).map(text => new ByteArrayInputStream(text.getBytes(StandardCharsets.US_ASCII)): InputStream).orNull
  }

  override def getUnicodeStream(columnLabel: String): InputStream = {
    checkClosed()
    null
  }

  override def getBinaryStream(columnLabel: String): InputStream = {
    checkClosed()
    null
  }

  override def getWarnings: SQLWarning = {
    checkClosed()
    null
  }

  override def clearWarnings(): Unit = {
    checkClosed()
  }

  override def getCursorName: String = {
    checkClosed()
    null
  }

  override def getMetaData: ResultSetMetaData = {
    checkClosed()
    metaData
  }

  override def getObject(columnIndex: Int): AnyRef = {
    checkClosed()
    getObject(metaData.getColumnName(columnIndex))
  }

  override def getObject(columnLabel: String): AnyRef = {
    checkClosed()
    markNullState(columnLabel)
    currentRow.get(columnLabel) match {
      case Some(value) => BsonConverter.fromBson(value).asInstanceOf[AnyRef]
      case None        => null
    }
  }

  override def findColumn(columnLabel: String): Int = {
    checkClosed()
    val index = metaData.getColumnIndex(columnLabel)
    if (index <= 0) {
      throw new SQLException("Column not found: " + columnLabel)
    }
    index
  }

  /** Column index of the label, 0 if the result has no such column (does not throw). */
  private[jdbc] def columnIndexOrZero(columnLabel: String): Int = {
    checkClosed()
    metaData.getColumnIndex(columnLabel)
  }

  override def getCharacterStream(columnIndex: Int): Reader = getCharacterStream(metaData.getColumnName(columnIndex))

  override def getCharacterStream(columnLabel: String): Reader = {
    checkClosed()
    Option(getString(columnLabel)).map(text => new StringReader(text): Reader).orNull
  }

  override def getBigDecimal(columnIndex: Int): java.math.BigDecimal = {
    checkClosed()
    getBigDecimal(metaData.getColumnName(columnIndex))
  }

  override def getBigDecimal(columnLabel: String): java.math.BigDecimal = {
    checkClosed()
    val value = getDouble(columnLabel)
    if (lastWasNull) null else new java.math.BigDecimal(value)
  }

  override def isBeforeFirst: Boolean = {
    checkClosed()
    index == 0
  }

  override def isAfterLast: Boolean = {
    checkClosed()
    !source.hasNext
  }

  override def isFirst: Boolean = {
    checkClosed()
    index == 1
  }

  override def isLast: Boolean = {
    checkClosed()
    !source.hasNext
  }

  override def beforeFirst(): Unit = {
    checkClosed()
  }

  override def afterLast(): Unit = {
    checkClosed()
  }

  override def first(): Boolean = isBeforeFirst

  override def last(): Boolean = isLast

  override def getRow: Int = {
    checkClosed()
    if (currentRow == null) {
      0
    }
    else {
      index
    }
  }

  override def absolute(row: Int): Boolean = {
    checkClosed()
    false
  }

  override def relative(rows: Int): Boolean = {
    checkClosed()
    false
  }

  override def previous(): Boolean = {
    checkClosed()
    false
  }

  override def setFetchDirection(direction: Int): Unit = sqlFeatureNotSupported()

  override def getFetchDirection: Int = {
    checkClosed()
    ResultSet.FETCH_FORWARD
  }

  override def setFetchSize(rows: Int): Unit = {
    checkClosed()
  }

  override def getFetchSize: Int = {
    checkClosed()
    1
  }

  override def getType: Int = {
    checkClosed()
    ResultSet.TYPE_FORWARD_ONLY
  }

  override def getConcurrency: Int = sqlFeatureNotSupported()

  override def rowUpdated(): Boolean = {
    checkClosed()
    false
  }

  override def rowInserted(): Boolean = {
    checkClosed()
    false
  }

  override def rowDeleted(): Boolean = {
    checkClosed()
    false
  }

  override def updateNull(columnIndex: Int): Unit = {
    updateObject(columnIndex, null)
  }

  override def updateNull(columnLabel: String): Unit = {
    updateObject(columnLabel, null)
  }

  override def updateBoolean(columnIndex: Int, x: Boolean): Unit = {
    updateObject(columnIndex, x)
  }

  override def updateBoolean(columnLabel: String, x: Boolean): Unit = {
    updateObject(columnLabel, x)
  }

  override def updateByte(columnIndex: Int, x: Byte): Unit = {
    updateObject(columnIndex, x)
  }

  override def updateByte(columnLabel: String, x: Byte): Unit = {
    updateObject(columnLabel, x)
  }

  override def updateShort(columnIndex: Int, x: Short): Unit = {
    updateObject(columnIndex, x)
  }

  override def updateShort(columnLabel: String, x: Short): Unit = {
    updateObject(columnLabel, x)
  }

  override def updateInt(columnIndex: Int, x: Int): Unit = {
    updateObject(columnIndex, x)

  }

  override def updateInt(columnLabel: String, x: Int): Unit = {
    updateObject(columnLabel, x)
  }

  override def updateLong(columnIndex: Int, x: Long): Unit = {
    updateObject(columnIndex, x)
  }

  override def updateLong(columnLabel: String, x: Long): Unit = {
    updateObject(columnLabel, x)
  }

  override def updateFloat(columnIndex: Int, x: Float): Unit = {
    updateObject(columnIndex, x)
  }

  override def updateFloat(columnLabel: String, x: Float): Unit = {
    updateObject(columnLabel, x)
  }

  override def updateDouble(columnIndex: Int, x: Double): Unit = {
    updateObject(columnIndex, x)
  }

  override def updateDouble(columnLabel: String, x: Double): Unit = {
    updateObject(columnLabel, x)
  }

  override def updateBigDecimal(columnIndex: Int, x: java.math.BigDecimal): Unit = {
    updateObject(columnIndex, x)
  }

  override def updateBigDecimal(columnLabel: String, x: java.math.BigDecimal): Unit = {
    updateObject(columnLabel, x)
  }

  override def updateString(columnIndex: Int, x: String): Unit = {
    updateObject(columnIndex, x)
  }

  override def updateString(columnLabel: String, x: String): Unit = {
    updateObject(columnLabel, x)
  }

  override def updateBytes(columnIndex: Int, x: Array[Byte]): Unit = {
    updateObject(columnIndex, x)
  }

  override def updateBytes(columnLabel: String, x: Array[Byte]): Unit = {
    updateObject(columnLabel, x)
  }

  override def updateDate(columnIndex: Int, x: Date): Unit = {
    updateObject(columnIndex, x)
  }

  override def updateDate(columnLabel: String, x: Date): Unit = {
    updateObject(columnLabel, x)
  }

  override def updateTime(columnIndex: Int, x: Time): Unit = {
    updateObject(columnIndex, x)
  }

  override def updateTime(columnLabel: String, x: Time): Unit = {
    updateObject(columnLabel, x)
  }

  override def updateTimestamp(columnIndex: Int, x: Timestamp): Unit = {
    updateObject(columnIndex, x)
  }

  override def updateTimestamp(columnLabel: String, x: Timestamp): Unit = {
    updateObject(columnLabel, x)
  }

  override def updateAsciiStream(columnIndex: Int, x: InputStream, length: Int): Unit = sqlFeatureNotSupported()

  override def updateAsciiStream(columnLabel: String, x: InputStream, length: Int): Unit = sqlFeatureNotSupported()

  override def updateBinaryStream(columnIndex: Int, x: InputStream, length: Int): Unit = sqlFeatureNotSupported()

  override def updateBinaryStream(columnLabel: String, x: InputStream, length: Int): Unit = sqlFeatureNotSupported()

  override def updateCharacterStream(columnIndex: Int, x: Reader, length: Int): Unit = sqlFeatureNotSupported()

  override def updateCharacterStream(columnLabel: String, reader: Reader, length: Int): Unit = sqlFeatureNotSupported()

  override def updateObject(columnIndex: Int, x: Any, scaleOrLength: Int): Unit = {
    updateObject(columnIndex, x)
  }

  override def updateObject(columnLabel: String, x: Any, scaleOrLength: Int): Unit = {
    updateObject(columnLabel, x)
  }

  override def updateObject(columnIndex: Int, x: Any): Unit = {
    updateObject(metaData.getColumnName(columnIndex), x)
  }

  override def updateObject(columnLabel: String, x: Any): Unit = {
    checkClosed()
    val value = BsonConverter.toBson(x)
    currentRow = currentRow.updated(columnLabel, value)
    rawRow = rawRow.updated(columnLabel, value)
  }

  // set by the statement when setQueryTimeout was called: then the query timeout (seconds, 0 is no limit) is also the server operation timeout
  // of the row operations and the client waits a little longer; otherwise the client waits the query timeout only, as in 3.3.7
  private[jdbc] var serverTimeout: Boolean = false
  private def timedCollection: MongoCollection[Document] =
    if (serverTimeout && queryTimeOut > 0) collectionDao.collection.withTimeout(Duration(queryTimeOut.toLong, TimeUnit.SECONDS))
    else collectionDao.collection
  private def clientWait: Duration =
    if (queryTimeOut <= 0) Duration.Inf
    else Duration(queryTimeOut.toLong + (if (serverTimeout) 5 else 0), TimeUnit.SECONDS)
  private def idFilter(row: Document): Bson =
    Filters.equal("_id", row.get("_id").getOrElse(throw new SQLException("No _id field in current row")))
  private def timed[T](block: => T): T =
    try block
    catch {
      case e: SQLException                                                                => throw e
      case e: Exception if dev.mongocamp.driver.mongodb.jdbc.statement.MongoPreparedStatement.isTimeout(e) => throw new java.sql.SQLTimeoutException(e.getMessage, e)
    }

  override def insertRow(): Unit = {
    checkClosed()
    val row = writableRow
    timed(timedCollection.insertOne(row).resultOption(clientWait))
  }

  override def updateRow(): Unit = {
    checkClosed()
    val row = writableRow
    timed(timedCollection.replaceOne(idFilter(row), row).resultOption(clientWait))
  }

  override def deleteRow(): Unit = {
    checkClosed()
    val row = writableRow
    timed(timedCollection.deleteOne(idFilter(row)).resultOption(clientWait))
  }

  override def refreshRow(): Unit = {
    checkClosed()
    currentRow.get("_id") match {
      case Some(id) =>
        timed(timedCollection.find(Filters.equal("_id", id)).resultOption(clientWait)) match {
          case Some(document) =>
            currentRow = document
            rawRow = document
          case None           => throw new SQLException("Row not found")
        }
      case None => throw new SQLException("No _id field in current row")
    }
  }

  override def cancelRowUpdates(): Unit = sqlFeatureNotSupported()

  override def moveToInsertRow(): Unit = sqlFeatureNotSupported()

  override def moveToCurrentRow(): Unit = sqlFeatureNotSupported()

  override def getStatement: Statement = {
    checkClosed()
    null
  }

  override def getObject(columnIndex: Int, map: util.Map[String, Class[_]]): AnyRef = {
    checkClosed()
    if (map == null || map.isEmpty) {
      getObject(columnIndex)
    }
    else {
      sqlFeatureNotSupported()
    }
  }

  override def getObject(columnLabel: String, map: util.Map[String, Class[_]]): AnyRef = {
    checkClosed()
    if (map == null || map.isEmpty) {
      getObject(columnLabel)
    }
    else {
      sqlFeatureNotSupported()
    }
  }

  override def getObject[T](columnIndex: Int, `type`: Class[T]): T = {
    checkClosed()
    val ref = getObject(columnIndex)
    ref match {
      case null => null.asInstanceOf[T]
      case t: T => t
      case _    => throw new SQLException("Invalid type")
    }
  }

  override def getObject[T](columnLabel: String, `type`: Class[T]): T = {
    checkClosed()
    val ref = getObject(columnLabel)
    ref match {
      case null => null.asInstanceOf[T]
      case t: T => t
      case _    => throw new SQLException("Invalid type")
    }
  }

  override def getRef(columnIndex: Int): Ref = sqlFeatureNotSupported()

  override def getRef(columnLabel: String): Ref = sqlFeatureNotSupported()

  override def updateRef(columnIndex: Int, x: Ref): Unit = sqlFeatureNotSupported()

  override def updateRef(columnLabel: String, x: Ref): Unit = sqlFeatureNotSupported()

  override def getDate(columnIndex: Int, cal: Calendar): Date = getDate(metaData.getColumnName(columnIndex), cal)

  override def getDate(columnLabel: String, cal: Calendar): Date = {
    checkClosed()
    instantOption(columnLabel).map(SqlDateTimeConverter.toSqlDate(_, SqlDateTimeConverter.zoneId(cal))).orNull
  }

  override def getTime(columnIndex: Int, cal: Calendar): Time = getTime(metaData.getColumnName(columnIndex), cal)

  override def getTime(columnLabel: String, cal: Calendar): Time = {
    checkClosed()
    instantOption(columnLabel).map(SqlDateTimeConverter.toSqlTime(_, SqlDateTimeConverter.zoneId(cal))).orNull
  }

  // MongoDB stores instants, so the calendar is not needed to get the timestamp
  override def getTimestamp(columnIndex: Int, cal: Calendar): Timestamp = getTimestamp(columnIndex)

  override def getTimestamp(columnLabel: String, cal: Calendar): Timestamp = getTimestamp(columnLabel)

  private def instantOption(columnLabel: String): Option[Instant] = {
    markNullState(columnLabel)
    Option(currentRow.getDateValue(columnLabel)).map(_.toInstant)
  }

  override def getURL(columnIndex: Int): URL = {
    checkClosed()
    Option(getString(columnIndex)).map(new URI(_).toURL).orNull
  }

  override def getURL(columnLabel: String): URL = {
    checkClosed()
    Option(getString(columnLabel)).map(new URI(_).toURL).orNull
  }

  override def getRowId(columnIndex: Int): RowId                = sqlFeatureNotSupported()
  override def getRowId(columnLabel: String): RowId             = sqlFeatureNotSupported()
  override def updateRowId(columnIndex: Int, x: RowId): Unit    = sqlFeatureNotSupported()
  override def updateRowId(columnLabel: String, x: RowId): Unit = sqlFeatureNotSupported()

  override def getHoldability: Int = sqlFeatureNotSupported()

  override def updateNString(columnIndex: Int, nString: String): Unit    = sqlFeatureNotSupported()
  override def updateNString(columnLabel: String, nString: String): Unit = sqlFeatureNotSupported()
  override def getNString(columnIndex: Int): String                      = getString(columnIndex)
  override def getNString(columnLabel: String): String                   = getString(columnLabel)

  override def getNClob(columnIndex: Int): NClob                    = sqlFeatureNotSupported()
  override def getNClob(columnLabel: String): NClob                 = sqlFeatureNotSupported()
  override def updateNClob(columnIndex: Int, nClob: NClob): Unit    = sqlFeatureNotSupported()
  override def updateNClob(columnLabel: String, nClob: NClob): Unit = sqlFeatureNotSupported()

  override def getSQLXML(columnIndex: Int): SQLXML                        = sqlFeatureNotSupported()
  override def getSQLXML(columnLabel: String): SQLXML                     = sqlFeatureNotSupported()
  override def updateSQLXML(columnIndex: Int, xmlObject: SQLXML): Unit    = sqlFeatureNotSupported()
  override def updateSQLXML(columnLabel: String, xmlObject: SQLXML): Unit = sqlFeatureNotSupported()

  override def getNCharacterStream(columnIndex: Int): Reader                                   = sqlFeatureNotSupported()
  override def getNCharacterStream(columnLabel: String): Reader                                = sqlFeatureNotSupported()
  override def updateNCharacterStream(columnIndex: Int, x: Reader, length: Long): Unit         = sqlFeatureNotSupported()
  override def updateNCharacterStream(columnLabel: String, reader: Reader, length: Long): Unit = sqlFeatureNotSupported()

  override def updateAsciiStream(columnIndex: Int, x: InputStream, length: Long): Unit = {
    val text = new String(x.readAllBytes, StandardCharsets.UTF_8)
    updateString(columnIndex, text)
  }

  override def updateAsciiStream(columnLabel: String, x: InputStream, length: Long): Unit = {
    val text = new String(x.readAllBytes, StandardCharsets.UTF_8)
    updateString(columnLabel, text)
  }

  override def updateAsciiStream(columnIndex: Int, x: InputStream): Unit = {
    val text = new String(x.readAllBytes, StandardCharsets.UTF_8)
    updateString(columnIndex, text)
  }

  override def updateAsciiStream(columnLabel: String, x: InputStream): Unit = {
    val text = new String(x.readAllBytes, StandardCharsets.UTF_8)
    updateString(columnLabel, text)
  }

  override def updateBinaryStream(columnIndex: Int, x: InputStream, length: Long): Unit = {
    val text = new String(x.readAllBytes, StandardCharsets.UTF_8)
    updateString(columnIndex, text)
  }

  override def updateBinaryStream(columnLabel: String, x: InputStream, length: Long): Unit = {
    val text = new String(x.readAllBytes, StandardCharsets.UTF_8)
    updateString(columnLabel, text)
  }

  override def updateBinaryStream(columnIndex: Int, x: InputStream): Unit = {
    val text = new String(x.readAllBytes, StandardCharsets.UTF_8)
    updateString(columnIndex, text)
  }

  override def updateBinaryStream(columnLabel: String, x: InputStream): Unit = {
    val text = new String(x.readAllBytes, StandardCharsets.UTF_8)
    updateString(columnLabel, text)
  }

  override def updateCharacterStream(columnIndex: Int, x: Reader, length: Long): Unit         = sqlFeatureNotSupported()
  override def updateCharacterStream(columnLabel: String, reader: Reader, length: Long): Unit = sqlFeatureNotSupported()
  override def updateCharacterStream(columnIndex: Int, x: Reader): Unit                       = sqlFeatureNotSupported()
  override def updateCharacterStream(columnLabel: String, reader: Reader): Unit               = sqlFeatureNotSupported()

  override def updateNCharacterStream(columnIndex: Int, x: Reader): Unit         = sqlFeatureNotSupported()
  override def updateNCharacterStream(columnLabel: String, reader: Reader): Unit = sqlFeatureNotSupported()

  override def updateBlob(columnIndex: Int, inputStream: InputStream, length: Long): Unit = {
    val text = new String(inputStream.readAllBytes, StandardCharsets.UTF_8)
    updateString(columnIndex, text)
  }
  override def updateBlob(columnLabel: String, inputStream: InputStream, length: Long): Unit = {
    val text = new String(inputStream.readAllBytes, StandardCharsets.UTF_8)
    updateString(columnLabel, text)
  }
  override def updateBlob(columnIndex: Int, inputStream: InputStream): Unit = {
    val text = new String(inputStream.readAllBytes, StandardCharsets.UTF_8)
    updateString(columnIndex, text)
  }
  override def updateBlob(columnLabel: String, inputStream: InputStream): Unit = {
    val text = new String(inputStream.readAllBytes, StandardCharsets.UTF_8)
    updateString(columnLabel, text)
  }

  override def updateClob(columnIndex: Int, reader: Reader, length: Long): Unit = {
    val text = convertReaderToString(reader)
    updateString(columnIndex, text)
  }

  override def updateNClob(columnIndex: Int, reader: Reader, length: Long): Unit = {
    val text = convertReaderToString(reader)
    updateString(columnIndex, text)
  }

  override def updateNClob(columnLabel: String, reader: Reader, length: Long): Unit = {
    val text = convertReaderToString(reader)
    updateString(columnLabel, text)
  }

  override def updateNClob(columnIndex: Int, reader: Reader): Unit = {
    val text = convertReaderToString(reader)
    updateString(columnIndex, text)
  }

  override def updateNClob(columnLabel: String, reader: Reader): Unit = {
    val text = convertReaderToString(reader)
    updateString(columnLabel, text)
  }

  override def getBlob(columnIndex: Int): Blob = {
    Option(getBytes(columnIndex)).map(new SerialBlob(_): Blob).orNull
  }

  override def getBlob(columnLabel: String): Blob = {
    Option(getBytes(columnLabel)).map(new SerialBlob(_): Blob).orNull
  }

  override def updateBlob(columnIndex: Int, x: Blob): Unit = {
    val text = new String(x.getBinaryStream.readAllBytes(), StandardCharsets.UTF_8)
    updateString(columnIndex, text)
  }

  override def updateBlob(columnLabel: String, x: Blob): Unit = {
    val text = new String(x.getBinaryStream.readAllBytes(), StandardCharsets.UTF_8)
    updateString(columnLabel, text)
  }

  override def getClob(columnIndex: Int): Clob = getClob(metaData.getColumnName(columnIndex))

  override def getClob(columnLabel: String): Clob = {
    checkClosed()
    Option(getString(columnLabel)).map(text => new SerialClob(text.toCharArray): Clob).orNull
  }

  override def updateClob(columnIndex: Int, x: Clob): Unit = {
    val text = new String(x.getAsciiStream.readAllBytes(), StandardCharsets.UTF_8)
    updateString(columnIndex, text)
  }

  override def updateClob(columnLabel: String, x: Clob): Unit = {
    val text = new String(x.getAsciiStream.readAllBytes(), StandardCharsets.UTF_8)
    updateString(columnLabel, text)
  }

  override def updateClob(columnLabel: String, reader: Reader, length: Long): Unit = {
    val text = convertReaderToString(reader)
    updateString(columnLabel, text)
  }

  override def updateClob(columnIndex: Int, reader: Reader): Unit = {
    val text = convertReaderToString(reader)
    updateString(columnIndex, text)
  }

  override def updateClob(columnLabel: String, reader: Reader): Unit = {
    val text = convertReaderToString(reader)
    updateString(columnLabel, text)
  }

  override def getArray(columnIndex: Int): sql.Array = sqlFeatureNotSupported()

  override def getArray(columnLabel: String): sql.Array = sqlFeatureNotSupported()

  override def updateArray(columnIndex: Int, x: sql.Array): Unit = sqlFeatureNotSupported()

  override def updateArray(columnLabel: String, x: sql.Array): Unit = sqlFeatureNotSupported()

  override def unwrap[T](iface: Class[T]): T = null.asInstanceOf[T]

  override def isWrapperFor(iface: Class[_]): Boolean = false

  private def convertReaderToString(reader: Reader): String = {
    val buffer = new StringBuilder
    var c      = reader.read()
    while (c != -1) {
      buffer.append(c.toChar)
      c = reader.read()
    }
    buffer.toString()
  }

}
