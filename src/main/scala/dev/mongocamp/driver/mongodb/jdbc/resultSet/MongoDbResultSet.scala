package dev.mongocamp.driver.mongodb.jdbc.resultSet

import dev.mongocamp.driver.mongodb._
import dev.mongocamp.driver.mongodb.bson.BsonConverter
import dev.mongocamp.driver.mongodb.jdbc.statement.MongoPreparedStatement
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
import java.util.concurrent.TimeUnit
import java.util.Calendar
import javax.sql.rowset.serial.SerialBlob
import javax.sql.rowset.serial.SerialClob
import org.bson.conversions.Bson
import org.bson.types.Decimal128
import org.bson.BsonDecimal128
import org.bson.BsonValue
import org.mongodb.scala.bson.collection.immutable.Document
import org.mongodb.scala.bson.BsonDouble
import org.mongodb.scala.bson.BsonInt32
import org.mongodb.scala.bson.BsonInt64
import org.mongodb.scala.bson.BsonObjectId
import org.mongodb.scala.bson.BsonString
import org.mongodb.scala.documentToUntypedDocument
import org.mongodb.scala.model.Filters
import org.mongodb.scala.model.Updates
import org.mongodb.scala.MongoCollection
import scala.concurrent.duration.Duration

class MongoDbResultSet private[jdbc] (collectionDao: MongoDAO[Document], source: RowSource, queryTimeOut: Int, keySet: List[String], updatable: Boolean = false)
    extends ResultSet
    with MongoJdbcCloseable {
  def this(collectionDao: MongoDAO[Document], data: List[Document], queryTimeOut: Int, keySet: List[String]) =
    this(collectionDao, new ListRowSource(if (data == null) Vector.empty[Document] else data.toVector), queryTimeOut, keySet, false)
  def this(collectionDao: MongoDAO[Document], data: List[Document], queryTimeOut: Int) = this(collectionDao, data, queryTimeOut, List.empty[String])

  /** Set by the statement that created the result set: a result set of a closed connection is closed as well. */
  @volatile private[jdbc] var connectionClosed: () => Boolean = () => false

  override protected def checkClosed(): Unit = {
    super.checkClosed()
    if (connectionClosed()) {
      throw new SQLException("Closed MongoJdbcConnection")
    }
  }

  override def isClosed: Boolean = super.isClosed || connectionClosed()

  @volatile private var currentRow: Document = null
  @volatile private var rawRow: Document     = null

  // the row of the cursor: a getter before the first next() or after the last row has no row to read
  private def row: Document = {
    // on the insert row the getters return the values set with update* (a column that was not set reads as NULL)
    if (onInsertRow) {
      val values = new org.bson.BsonDocument()
      insertLabelValues.foreach {
        case (label, value) => values.put(label, value)
      }
      return Document(values)
    }
    val r = currentRow
    if (r == null) {
      throw new SQLException("no current row")
    }
    r
  }
  private var index: Int = 0

  private[jdbc] def fetched: Int = source.fetched

  // test seams of the streaming result set
  private[jdbc] def fetchedRows: Int = source.fetched

  private[jdbc] var nestedRowCopies: Int = 0

  // test seam (counter): incremented where the parse fallback of a numeric string fails
  private[jdbc] var numberFormatFallbacks: Long = 0

  // a selected nested path (`SELECT address.city`) is stored nested in the document but labelled with the path: make it readable by its label
  private lazy val nestedLabels: List[String] = keySet.filter(
    label => label.contains(".") && !label.endsWith(".*") && !label.startsWith("(")
  )

  // the paths are split once, not per row
  private lazy val nestedPaths: Array[(String, Array[String])] = nestedLabels
    .map(
      label => (label, label.split('.'))
    )
    .toArray

  // the row with the values of the nested path labels, one shallow copy per row (the raw row itself if there is nothing to add)
  private def resolveNested(row: Document): (Document, Boolean) = {
    if (nestedPaths.isEmpty) (row, false)
    else {
      val additions = nestedPaths.flatMap {
        case (label, path) =>
          if (row.contains(label)) None
          else
            NestedPath
              .resolve(row, path)
              .map(
                v => label -> v
              )
      }
      if (additions.isEmpty) (row, false) else (NestedPath.copyWith(row, additions.toSeq), true)
    }
  }

  // test seam: called with the rows handed to the metadata (must be the rows of the source itself, not copies); keeps nothing
  private[jdbc] var onMetadataRows: Iterable[Document] => Unit = _ => ()

  // `SELECT *` (or `alias.*`): the documents may differ, a field that is in no row of the metadata (streaming: the first batch only) reads as NULL
  // in a row without it and as its value in a row with it
  // Only a streaming source may read an unknown label as NULL (its metadata may miss the fields of later batches); in a fully loaded result a unknown label is a typo
  private lazy val selectsAllColumns: Boolean = source.isInstanceOf[ObservableRowSource] && keySet.exists(
    label => label == "*" || label.endsWith(".*")
  )

  // the metadata reads the raw rows, nested path labels are resolved by it without copying the rows
  // cached in a var, released on close (it keeps the union of the columns, not the rows)
  // Note: with a streamed result (setFetchSize) the metadata (column count, labels) is built from the first batch only; fields that first appear in
  // later documents of a `SELECT *` are not part of it, but can be read by their name.
  @volatile private var cachedMetaData: MongoDbResultSetMetaData = null

  private def metaData: MongoDbResultSetMetaData = {
    val cached = cachedMetaData
    if (cached != null) cached
    else {
      checkClosed()
      val rows = source.metadataRows
      onMetadataRows(rows)
      val created = new MongoDbResultSetMetaData(collectionDao, rows, keySet, nestedPaths)
      // a concurrent close must not be undone: the result set is closed, the metadata is not kept
      if (isClosed) throw new SQLException("the result set is closed")
      cachedMetaData = created
      // a close between the check and the assignment must not leave the metadata cached
      if (isClosed) {
        cachedMetaData = null
        throw new SQLException("the result set is closed")
      }
      created
    }
  }

  // test seam: the metadata is held
  private[jdbc] def holdsMetaData: Boolean = cachedMetaData != null
  private[jdbc] def holdsRow: Boolean      = currentRow != null || rawRow != null
  // test seam: the update and insert state (row copies, id, pending values) is held
  private[jdbc] def holdsUpdateState: Boolean =
    snapshotRow != null || snapshotRaw != null || originalId.isDefined || onInsertRow || insertValues.nonEmpty || insertLabelValues.nonEmpty || changedColumns.nonEmpty

  /** The row as selected (without the values resolved for the labels of nested paths). */
  def getDocument: Document = rawRow

  // the resolved nested path labels exist only for reading, they are not part of the row that is written back
  private def writableRow: Document = {
    if (currentRow == null || rawRow == null) {
      throw new SQLException("the result set is not positioned on a row")
    }
    // the row as selected (update* writes into it, a nested path label into its nested document), without the resolved labels of currentRow
    rawRow
  }

  private val sourceClosed = new java.util.concurrent.atomic.AtomicBoolean(false)

  // test seam: the source (the cursor of a streaming result) was cancelled
  private[jdbc] def isCancelled: Boolean = sourceClosed.get()

  // the source is closed once (also for concurrent or repeated calls), the result set is closed even if the source throws
  override def close(): Unit = {
    try
      if (sourceClosed.compareAndSet(false, true)) source.close()
    finally {
      // the closed flag first, so a concurrent getMetaData cannot cache again after the release
      super.close()
      cachedMetaData = null
      currentRow = null
      rawRow = null
      // the update and insert state holds row copies too
      snapshotRow = null
      snapshotRaw = null
      originalId = None
      onInsertRow = false
      insertValues.clear()
      insertLabelValues.clear()
      changedColumns.clear()
    }
  }

  // an error of a streaming source (a timeout included) is a SQLException
  private def sourceHasNext: Boolean =
    try source.hasNext
    catch {
      case e: Exception => throw MongoPreparedStatement.toSqlException(e)
    }

  /** Set by the statement of a streaming result set: the fetch size it reads with (0 for a materialised result). */
  @volatile private[jdbc] var streamFetchSize: Int = 0

  // true once next() returned false: only then is the cursor after the last row
  private var afterLastRow: Boolean = false

  override def next(): Boolean = {
    checkClosed()
    if (sourceHasNext) {
      val raw             = source.next()
      val (resolved, did) = resolveNested(raw)
      if (did) nestedRowCopies += 1
      currentRow = resolved
      rawRow = raw
      positioned()
      index += 1
      true
    }
    else {
      currentRow = null
      rawRow = null
      positioned()
      afterLastRow = true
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
    getByte(metaData.getColumnName(columnIndex))
  }

  override def getShort(columnIndex: Int): Short = {
    checkClosed()
    getShort(metaData.getColumnName(columnIndex))
  }

  override def getInt(columnIndex: Int): Int = {
    checkClosed()
    getInt(metaData.getColumnName(columnIndex))
  }

  override def getLong(columnIndex: Int): Long = {
    checkClosed()
    getLong(metaData.getColumnName(columnIndex))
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
    sqlFeatureNotSupported("getUnicodeStream is deprecated in JDBC and not supported, use getCharacterStream")
  }

  override def getBinaryStream(columnIndex: Int): InputStream = {
    checkClosed()
    getBinaryStream(metaData.getColumnName(columnIndex))
  }

  override def getString(columnLabel: String): String = {
    checkClosed()
    value(columnLabel) match {
      case Some(v: BsonString)   => v.getValue
      case Some(v: BsonObjectId) => v.getValue.toHexString
      // generic binary is a list of numbers like in 3.3.7 (UUID subtypes are read as the UUID string)
      case Some(v: org.bson.BsonBinary)
          if v.getType != org.bson.BsonBinarySubType.UUID_STANDARD.getValue && v.getType != org.bson.BsonBinarySubType.UUID_LEGACY.getValue =>
        new dev.mongocamp.driver.mongodb.json.JsonConverter().toJson(v.getData)
      case Some(v) => Option(BsonConverter.fromBson(v)).map(_.toString).orNull
      case None    => null
    }
  }

  // the single row lookup of every label getter: records whether the value is SQL NULL (missing or null) for wasNull()
  // and checks that the column exists only when the row has no value for it
  private def value(columnLabel: String): Option[BsonValue] = {
    // a dotted label whose first segment is a field of the row is a path into the row (a real path is not a typo)
    val result = row
      .get(columnLabel)
      .orElse(
        if (columnLabel.indexOf('.') > 0 && row.contains(columnLabel.substring(0, columnLabel.indexOf('.')))) NestedPath.resolve(row, columnLabel.split('.'))
        else None
      )
    if (result.isEmpty && !selectsAllColumns && metaData.getColumnIndex(columnLabel) <= 0) {
      throw new SQLException("Column not found: " + columnLabel)
    }
    lastWasNull = result.forall(_.isNull)
    result
  }

  private def markNullState(columnLabel: String): Unit = value(columnLabel)

  override def getBoolean(columnLabel: String): Boolean = {
    checkClosed()
    markNullState(columnLabel)
    row.getBoolean(columnLabel)
  }

  override def getByte(columnLabel: String): Byte = {
    checkClosed()
    saturate(getLong(columnLabel), Byte.MinValue.toLong, Byte.MaxValue.toLong).toByte
  }

  override def getShort(columnLabel: String): Short = {
    checkClosed()
    saturate(getLong(columnLabel), Short.MinValue.toLong, Short.MaxValue.toLong).toShort
  }

  override def getInt(columnLabel: String): Int = {
    checkClosed()
    clampToInt(getLong(columnLabel))
  }

  override def getLong(columnLabel: String): Long = {
    checkClosed()
    value(columnLabel) match {
      case Some(v: BsonInt32)      => v.getValue.toLong
      case Some(v: BsonInt64)      => v.getValue
      case Some(v: BsonDouble)     => v.getValue.toLong
      case Some(v: BsonDecimal128) => decimalToLong(v.getValue)
      case Some(v: BsonString)     => parseLong(v.getValue)
      case Some(v) if v.isNull     => 0L
      case Some(v)                 => anyToLong(BsonConverter.fromBson(v))
      case None                    => anyToLong(row.getValue(columnLabel)) // nested path
    }
  }

  override def getFloat(columnLabel: String): Float = {
    checkClosed()
    getDouble(columnLabel).toFloat
  }

  override def getDouble(columnLabel: String): Double = {
    checkClosed()
    value(columnLabel) match {
      case Some(v: BsonInt32)      => v.getValue.toDouble
      case Some(v: BsonInt64)      => v.getValue.toDouble
      case Some(v: BsonDouble)     => v.getValue
      case Some(v: BsonDecimal128) => v.getValue.doubleValue()
      case Some(v: BsonString)     => parseDouble(v.getValue)
      case Some(v) if v.isNull     => 0
      case Some(v)                 => anyToDouble(BsonConverter.fromBson(v))
      case None                    => anyToDouble(row.getValue(columnLabel)) // nested path
    }
  }

  override def getBigDecimal(columnLabel: String, scale: Int): java.math.BigDecimal = {
    checkClosed()
    val value = getBigDecimal(columnLabel)
    if (value == null) null else value.setScale(scale, java.math.RoundingMode.HALF_UP)
  }

  private def anyToLong(value: Any): Long = {
    value match {
      case n: java.lang.Long        => n.longValue()
      case n: java.lang.Integer     => n.longValue()
      case bd: BigDecimal           => clampToLong(bd.bigDecimal)
      case bd: java.math.BigDecimal => clampToLong(bd)
      case n: java.lang.Number      => n.doubleValue().toLong
      case null                     => 0L
      case v                        => parseLong(v.toString)
    }
  }

  private def anyToDouble(value: Any): Double = {
    value match {
      case n: java.lang.Number => n.doubleValue()
      case null                => 0
      case v                   => parseDouble(v.toString)
    }
  }

  private def anyToBigDecimal(value: Any, columnLabel: String): java.math.BigDecimal = {
    value match {
      case null                     => null
      case bd: BigDecimal           => bd.bigDecimal
      case bd: java.math.BigDecimal => bd
      case n: java.lang.Long        => java.math.BigDecimal.valueOf(n.longValue())
      case n: java.lang.Integer     => java.math.BigDecimal.valueOf(n.longValue())
      case n: java.lang.Number      => doubleToBigDecimal(n.doubleValue(), columnLabel)
      case v                        => parseBigDecimal(v.toString, columnLabel)
    }
  }

  // NaN and Infinity read like Double.toLong (0, saturated), negative zero is 0
  private def decimalToLong(value: Decimal128): Long = {
    if (value.isNaN || value.isInfinite) value.doubleValue().toLong
    else if (value.isNegative && value.doubleValue() == 0) 0L
    else clampToLong(value.bigDecimalValue())
  }

  private def decimalToBigDecimal(value: Decimal128, columnLabel: String): java.math.BigDecimal = {
    if (value.isNaN || value.isInfinite) throw notConvertible(value.toString, columnLabel)
    else BsonConverter.decimalToBigDecimal(value)
  }

  private def doubleToBigDecimal(value: Double, columnLabel: String): java.math.BigDecimal = {
    if (value.isNaN || value.isInfinite) throw notConvertible(value.toString, columnLabel)
    else {
      // valueOf(1e7) is 1.0E+7 (negative scale): a plain integral value keeps scale 0
      val result = java.math.BigDecimal.valueOf(value)
      if (result.scale < 0) result.setScale(0) else result
    }
  }

  private def notConvertible(value: String, columnLabel: String): SQLException = {
    new SQLException(s"Value $value of column $columnLabel cannot be converted to BigDecimal")
  }

  private def saturate(value: Long, min: Long, max: Long): Long = if (value > max) max else if (value < min) min else value

  private def clampToInt(value: Long): Int = {
    if (value > Int.MaxValue) Int.MaxValue else if (value < Int.MinValue) Int.MinValue else value.toInt
  }

  // saturates like Double.toLong, truncates the fraction
  private def clampToLong(value: java.math.BigDecimal): Long = {
    if (value.compareTo(MongoDbResultSet.MaxLongDecimal) > 0) Long.MaxValue
    else if (value.compareTo(MongoDbResultSet.MinLongDecimal) < 0) Long.MinValue
    else value.longValue()
  }

  // a string that is no number reads as 0, as before; the counter makes that fallback visible to tests
  private def notANumber(): Unit = numberFormatFallbacks += 1

  private def canStartNumber(text: String): Boolean = {
    text.nonEmpty && {
      val c = text.charAt(0)
      (c >= '0' && c <= '9') || c == '-' || c == '+' || c == '.' || c == 'N' || c == 'I'
    }
  }

  private def parseDouble(text: String): Double = {
    val trimmed = text.trim
    if (!canStartNumber(trimmed)) { notANumber(); 0.0 }
    else {
      try trimmed.toDouble
      catch { case _: NumberFormatException => notANumber(); 0.0 }
    }
  }

  private def parseLong(text: String): Long = {
    val trimmed = text.trim
    if (!canStartNumber(trimmed)) { notANumber(); 0L }
    else {
      try java.lang.Long.parseLong(trimmed)
      catch {
        case _: NumberFormatException =>
          val parsed = parseDouble(trimmed)
          if (parsed.isNaN) notANumber()
          parsed.toLong
      }
    }
  }

  private def parseBigDecimal(text: String, columnLabel: String): java.math.BigDecimal = {
    val trimmed = text.trim
    if (!canStartNumber(trimmed)) { notANumber(); java.math.BigDecimal.ZERO }
    else {
      try new java.math.BigDecimal(trimmed)
      catch { case _: NumberFormatException => doubleToBigDecimal(parseDouble(trimmed), columnLabel) }
    }
  }

  override def getBytes(columnLabel: String): Array[Byte] = {
    checkClosed()
    value(columnLabel) match {
      case Some(binary: org.bson.BsonBinary) => binary.getData.clone()
      case _                                 => bytesFromText(getString(columnLabel))
    }
  }

  // byte arrays that 3.3.7 stored as a list of numbers
  private def bytesFromText(text: String): Array[Byte] =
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
        .map(
          part =>
            try part.trim.toByte
            catch {
              case e: NumberFormatException => throw new java.sql.SQLDataException(s"Value cannot be converted to bytes: $text", e)
            }
        )
    }

  override def getDate(columnLabel: String): Date = getDate(columnLabel, null.asInstanceOf[Calendar])

  override def getTime(columnLabel: String): Time = getTime(columnLabel, null.asInstanceOf[Calendar])

  override def getTimestamp(columnLabel: String): Timestamp = {
    checkClosed()
    instantOption(columnLabel).map(Timestamp.from).orNull
  }

  override def getAsciiStream(columnLabel: String): InputStream = {
    checkClosed()
    Option(getString(columnLabel))
      .map(
        text => new ByteArrayInputStream(text.getBytes(StandardCharsets.US_ASCII)): InputStream
      )
      .orNull
  }

  override def getUnicodeStream(columnLabel: String): InputStream = {
    checkClosed()
    sqlFeatureNotSupported("getUnicodeStream is deprecated in JDBC and not supported, use getCharacterStream")
  }

  override def getBinaryStream(columnLabel: String): InputStream = {
    checkClosed()
    Option(getBytes(columnLabel))
      .map(
        bytes => new ByteArrayInputStream(bytes): InputStream
      )
      .orNull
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
    value(columnLabel) match {
      // binary data is handed out as a copy (like getBytes), the UUID subtypes are converted to a UUID
      case Some(b: org.bson.BsonBinary) if b.getType != 3 && b.getType != 4 => b.getData.clone()
      case Some(d: org.bson.BsonDateTime)                                   => new Timestamp(d.getValue)
      case Some(t: org.bson.BsonTimestamp)                                  => new Timestamp(Integer.toUnsignedLong(t.getTime) * 1000L)
      case Some(d: org.bson.BsonDecimal128)                                 => decimalToBigDecimal(d.getValue, columnLabel)
      case Some(v)                                                          => BsonConverter.fromBson(v).asInstanceOf[AnyRef]
      case None                                                             => null
    }
  }

  // like the getters: a label is a column if the metadata knows it; for a streaming `SELECT *` the getters also read a field of a later batch by name
  // (NULL in a row without it), but it has no column index, so it is not found here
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
    Option(getString(columnLabel))
      .map(
        text => new StringReader(text): Reader
      )
      .orNull
  }

  override def getBigDecimal(columnIndex: Int): java.math.BigDecimal = {
    checkClosed()
    getBigDecimal(metaData.getColumnName(columnIndex))
  }

  override def getBigDecimal(columnLabel: String): java.math.BigDecimal = {
    checkClosed()
    value(columnLabel) match {
      case Some(v: BsonInt32)      => java.math.BigDecimal.valueOf(v.getValue.toLong)
      case Some(v: BsonInt64)      => java.math.BigDecimal.valueOf(v.getValue)
      case Some(v: BsonDouble)     => doubleToBigDecimal(v.getValue, columnLabel)
      case Some(v: BsonDecimal128) => decimalToBigDecimal(v.getValue, columnLabel)
      case Some(v: BsonString)     => parseBigDecimal(v.getValue, columnLabel)
      case Some(v) if v.isNull     => null
      case Some(v)                 => anyToBigDecimal(BsonConverter.fromBson(v), columnLabel)
      case None                    => anyToBigDecimal(row.getValue(columnLabel), columnLabel) // nested path
    }
  }

  override def isBeforeFirst: Boolean = {
    checkClosed()
    // false for a result without rows
    index == 0 && !afterLastRow && sourceHasNext
  }

  override def isAfterLast: Boolean = {
    checkClosed()
    afterLastRow && index > 0
  }

  override def isFirst: Boolean = {
    checkClosed()
    currentRow != null && index == 1
  }

  override def isLast: Boolean = {
    checkClosed()
    currentRow != null && !sourceHasNext
  }

  // the result set is TYPE_FORWARD_ONLY: the scroll methods are not allowed
  private def forwardOnly[A](): A = {
    checkClosed()
    throw new SQLException("Result set type is TYPE_FORWARD_ONLY")
  }

  override def beforeFirst(): Unit = forwardOnly[Unit]()

  override def afterLast(): Unit = forwardOnly[Unit]()

  override def first(): Boolean = forwardOnly[Boolean]()

  override def last(): Boolean = forwardOnly[Boolean]()

  override def getRow: Int = {
    checkClosed()
    if (currentRow == null) {
      0
    }
    else {
      index
    }
  }

  override def absolute(row: Int): Boolean = forwardOnly[Boolean]()

  override def relative(rows: Int): Boolean = forwardOnly[Boolean]()

  override def previous(): Boolean = forwardOnly[Boolean]()

  override def setFetchDirection(direction: Int): Unit = {
    checkClosed()
    if (direction != ResultSet.FETCH_FORWARD) {
      sqlFeatureNotSupported(s"fetch direction $direction, only FETCH_FORWARD is supported")
    }
  }

  override def getFetchDirection: Int = {
    checkClosed()
    ResultSet.FETCH_FORWARD
  }

  override def setFetchSize(rows: Int): Unit = {
    checkClosed()
  }

  override def getFetchSize: Int = {
    checkClosed()
    if (streamFetchSize > 0) streamFetchSize else 1
  }

  override def getType: Int = {
    checkClosed()
    ResultSet.TYPE_FORWARD_ONLY
  }

  override def getConcurrency: Int = {
    checkClosed()
    if (updatable) ResultSet.CONCUR_UPDATABLE else ResultSet.CONCUR_READ_ONLY
  }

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

  override def updateAsciiStream(columnIndex: Int, x: InputStream, length: Int): Unit = updateAsciiStream(columnIndex, x, length.toLong)

  override def updateAsciiStream(columnLabel: String, x: InputStream, length: Int): Unit = updateAsciiStream(columnLabel, x, length.toLong)

  override def updateBinaryStream(columnIndex: Int, x: InputStream, length: Int): Unit = updateBinaryStream(columnIndex, x, length.toLong)

  override def updateBinaryStream(columnLabel: String, x: InputStream, length: Int): Unit = updateBinaryStream(columnLabel, x, length.toLong)

  override def updateCharacterStream(columnIndex: Int, x: Reader, length: Int): Unit = updateCharacterStream(columnIndex, x, length.toLong)

  override def updateCharacterStream(columnLabel: String, reader: Reader, length: Int): Unit = updateCharacterStream(columnLabel, reader, length.toLong)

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
    requireWritable()
    if (onInsertRow) {
      findColumn(columnLabel)
      val path = updateSourcePath(columnLabel).getOrElse(throw new SQLException(s"The column '$columnLabel' is an expression, it cannot be set"))
      val bson = BsonConverter.toBson(x)
      insertValues.put(path, bson)
      insertLabelValues.put(columnLabel, bson)
      return
    }
    if (currentRow == null || rawRow == null) {
      throw new SQLException("the result set is not positioned on a row")
    }
    findColumn(columnLabel)
    val path = updateSourcePath(columnLabel).getOrElse(throw new SQLException(s"The column '$columnLabel' is an expression, it cannot be updated"))
    if (path == "_id") {
      throw new SQLException("The _id column cannot be updated")
    }
    val value = BsonConverter.toBson(x)
    // getDocument is the row as selected, keyed by the labels: a top-level label (also an alias) keeps its value, a nested path label is
    // written into the nested document (never as a flat dotted key); computed first, setNested may throw and the row must stay unchanged
    val newRawRow = if (columnLabel.contains('.')) setNested(rawRow, columnLabel.split('.').toList, value) else rawRow.updated(columnLabel, value)
    currentRow = currentRow.updated(columnLabel, value)
    rawRow = newRawRow
    changedColumns.put(path, value)
  }

  // sets the value at the path inside the nested documents (creating missing ones), the counterpart of how the label of a nested path is resolved
  private def setNested(document: Document, path: List[String], value: BsonValue): Document = path match {
    case last :: Nil  => document.updated(last, value)
    case head :: tail =>
      val child = document.get(head) match {
        case Some(existing) if existing.isDocument => Document(existing.asDocument())
        case Some(existing) if !existing.isNull    =>
          throw new SQLException(s"Cannot set '${path.mkString(".")}': '$head' is not a document but ${existing.getBsonType}")
        case _ => Document()
      }
      document.updated(head, setNested(child, tail, value).toBsonDocument)
    case Nil => document
  }

  /** Set by the statement: the field of the collection that a column label reads; the default is the label itself. */
  @volatile private[jdbc] var updateSourcePath: String => Option[String] = label => Some(label)

  // the row as the cursor moved to it, for cancelRowUpdates, and the _id it is addressed by (an update of another column must never move it)
  // the result set is not meant for concurrent use, except close() from another thread (Statement or Connection close), hence the volatile state
  @volatile private var snapshotRow: Document         = null
  @volatile private var snapshotRaw: Document         = null
  @volatile private var originalId: Option[BsonValue] = None

  private def positioned(): Unit = {
    // moving the cursor leaves the insert row
    onInsertRow = false
    insertValues.clear()
    insertLabelValues.clear()
    snapshotRow = currentRow
    snapshotRaw = rawRow
    originalId = if (rawRow == null) None else rawRow.get("_id")
    changedColumns.clear()
  }

  // the insert row (moveToInsertRow): the values set by update* with the field they are written to, nothing of the current row
  @volatile private var onInsertRow = false
  private val insertValues          = scala.collection.mutable.LinkedHashMap[String, BsonValue]()
  // the same values by the label they were set with, read by the getters of the insert row
  private val insertLabelValues = scala.collection.mutable.LinkedHashMap[String, BsonValue]()

  /** Set by the statement: called before and after a write of the result set (insertRow, updateRow, deleteRow), clears the column cache of the connection. */
  @volatile private[jdbc] var afterWrite: () => Unit = () => ()

  // the columns changed by update* since the cursor moved to the row (only these are written by updateRow)
  private val changedColumns = scala.collection.mutable.LinkedHashMap[String, BsonValue]()

  /** Set by the statement: rejects a write of a read-only connection (SQLState 25006). */
  @volatile private[jdbc] var checkWritable: () => Unit = () => ()

  // update*, updateRow, insertRow, deleteRow and refreshRow work only on a result set of one collection that maps its rows to documents
  private def requireUpdatable(): Unit = {
    checkClosed()
    if (!updatable) {
      if (readOnlyRequested) throw new SQLException("The result set is read-only: the statement was created with CONCUR_READ_ONLY")
      throw new SQLException(
        "The result set is read-only: only a plain SELECT of one collection (no JOIN, GROUP BY, aggregate, DISTINCT or aliased _id) is updatable"
      )
    }
  }

  // a write (update*, updateRow, insertRow, deleteRow) additionally needs a connection that is not read-only; refreshRow and cancelRowUpdates are reads
  private def requireWritable(): Unit = {
    requireUpdatable()
    checkWritable()
  }

  // set by the statement when setQueryTimeout was called: then the query timeout (seconds, 0 is no limit) is also the server operation timeout
  // of the row operations and the client waits a little longer; otherwise the client waits the query timeout only, as in 3.3.7
  private[jdbc] var serverTimeout: Boolean               = false
  private def timedCollection: MongoCollection[Document] =
    if (serverTimeout && queryTimeOut > 0) collectionDao.collection.withTimeout(Duration(queryTimeOut.toLong, TimeUnit.SECONDS))
    else collectionDao.collection
  private def clientWait: Duration =
    if (queryTimeOut <= 0) Duration.Inf
    else Duration(queryTimeOut.toLong, TimeUnit.SECONDS) + (if (serverTimeout) MongoPreparedStatement.ClientWaitGrace else Duration.Zero)
  private def idFilter(id: Option[BsonValue]): Bson =
    Filters.equal("_id", id.getOrElse(throw new SQLException("No _id field in current row, select the _id column")))
  private def timed[T](block: => T): T =
    try block
    catch {
      case e: Exception => throw MongoPreparedStatement.toSqlException(e)
    }

  override def insertRow(): Unit = {
    requireWritable()
    if (!onInsertRow) {
      // a concurrent close() also clears the insert row: report closed then
      checkClosed()
      throw new SQLException("insertRow needs the insert row: call moveToInsertRow and set the values with update* first")
    }
    // only the values set on the insert row are written: an _id that was not set is generated by the server
    // the state is copied first, then the closed check again: a concurrent close() clears it, a closed result set must not write an empty document
    val values = insertValues.toList
    checkClosed()
    val row = values.foldLeft(Document()) {
      case (document, (path, value)) => setNested(document, path.split('.').toList, value)
    }
    afterWrite()
    try timed(timedCollection.insertOne(row).resultOption(clientWait))
    finally afterWrite()
    insertValues.clear()
    insertLabelValues.clear()
  }

  override def updateRow(): Unit = {
    requireWritable()
    requireNotOnInsertRow()
    writableRow // fails when the cursor is not on a row
    // the state is copied first, then the closed check again: a concurrent close() clears it, a closed result set must not write an empty update
    val pending = changedColumns.toList
    val id      = originalId
    val row     = currentRow
    val raw     = rawRow
    checkClosed()
    if (pending.nonEmpty) {
      val sets = pending.map(
        entry => Updates.set(entry._1, entry._2)
      )
      afterWrite()
      try timed(timedCollection.updateOne(idFilter(id), Updates.combine(sets*)).resultOption(clientWait))
      finally afterWrite()
      changedColumns.clear()
      // a close() during the write released the rows: they are not held again
      if (!isClosed) {
        snapshotRow = row
        snapshotRaw = raw
        if (isClosed) {
          snapshotRow = null
          snapshotRaw = null
        }
      }
    }
  }

  override def deleteRow(): Unit = {
    requireWritable()
    requireNotOnInsertRow()
    writableRow
    // copied first, then the closed check again: a concurrent close() reports closed, not a missing _id
    val id = originalId
    checkClosed()
    afterWrite()
    try timed(timedCollection.deleteOne(idFilter(id)).resultOption(clientWait))
    finally afterWrite()
  }

  override def refreshRow(): Unit = {
    requireUpdatable()
    requireNotOnInsertRow()
    originalId match {
      case Some(id) =>
        val refetch = refetchRow
        if (refetch == null) throw new SQLException("refreshRow needs the statement that created the result set")
        // the query of this result set runs again for the row with this _id: aliases, nested labels and computed columns are as in the original query
        timed(refetch(id)) match {
          case Some(selected) =>
            val (resolved, _) = resolveNested(selected)
            currentRow = resolved
            rawRow = selected
            positioned()
          case None => throw new SQLException("the row was deleted")
        }
      case None => throw new SQLException("No _id field in current row")
    }
  }

  /** Set by the statement: runs the query of the result set for the row with the given `_id`. */
  @volatile private[jdbc] var refetchRow: org.bson.BsonValue => Option[Document] = null

  /** Set by the statement: CONCUR_READ_ONLY was requested explicitly. */
  @volatile private[jdbc] var readOnlyRequested: Boolean = false

  override def cancelRowUpdates(): Unit = {
    requireUpdatable()
    requireNotOnInsertRow()
    if (currentRow == null || rawRow == null) {
      throw new SQLException("the result set is not positioned on a row")
    }
    currentRow = snapshotRow
    rawRow = snapshotRaw
    changedColumns.clear()
  }

  private def requireNotOnInsertRow(): Unit =
    if (onInsertRow) throw new SQLException("The cursor is on the insert row: call moveToCurrentRow first")

  override def moveToInsertRow(): Unit = {
    requireUpdatable()
    insertValues.clear()
    insertLabelValues.clear()
    onInsertRow = true
  }

  override def moveToCurrentRow(): Unit = {
    requireUpdatable()
    onInsertRow = false
    insertValues.clear()
    insertLabelValues.clear()
  }

  /** Set by the statement that created the result set; stays null for the result sets of the DatabaseMetaData. */
  @volatile private[jdbc] var producingStatement: Statement = null

  override def getStatement: Statement = {
    checkClosed()
    producingStatement
  }

  override def getObject(columnIndex: Int, map: util.Map[String, Class[?]]): AnyRef = {
    checkClosed()
    if (map == null || map.isEmpty) {
      getObject(columnIndex)
    }
    else {
      sqlFeatureNotSupported()
    }
  }

  override def getObject(columnLabel: String, map: util.Map[String, Class[?]]): AnyRef = {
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
    convertObject(getObject(columnIndex), `type`, metaData.getColumnName(columnIndex))
  }

  override def getObject[T](columnLabel: String, `type`: Class[T]): T = {
    checkClosed()
    convertObject(getObject(columnLabel), `type`, columnLabel)
  }

  // explicit conversion by the requested class (an erased type test would accept everything); an impossible conversion is a SQLException
  private def convertObject[T](value: Any, `type`: Class[T], columnLabel: String): T = {
    if (`type` == null) {
      throw new SQLException("type must not be null")
    }
    if (value == null) {
      null.asInstanceOf[T]
    }
    else {
      val target: Class[?] = `type`.asInstanceOf[Class[?]] match {
        case c if c == java.lang.Integer.TYPE   => classOf[java.lang.Integer]
        case c if c == java.lang.Long.TYPE      => classOf[java.lang.Long]
        case c if c == java.lang.Short.TYPE     => classOf[java.lang.Short]
        case c if c == java.lang.Byte.TYPE      => classOf[java.lang.Byte]
        case c if c == java.lang.Double.TYPE    => classOf[java.lang.Double]
        case c if c == java.lang.Float.TYPE     => classOf[java.lang.Float]
        case c if c == java.lang.Boolean.TYPE   => classOf[java.lang.Boolean]
        case c if c == java.lang.Character.TYPE => classOf[java.lang.Character]
        case c                                  => c
      }
      def fail(cause: Throwable = null): Nothing =
        throw new SQLException("Cannot convert %s to %s".format(value.getClass.getName, target.getName), cause)
      def bigDecimal: java.math.BigDecimal = value match {
        case d: java.math.BigDecimal      => d
        case d: BigDecimal                => d.bigDecimal
        case d: org.bson.types.Decimal128 => d.bigDecimalValue()
        case d: java.math.BigInteger      => new java.math.BigDecimal(d)
        case d: java.lang.Double          => doubleToBigDecimal(d.doubleValue(), columnLabel)
        case d: java.lang.Float           => new java.math.BigDecimal(d.toString)
        case n: Number                    => java.math.BigDecimal.valueOf(n.longValue())
        case s: String                    => new java.math.BigDecimal(s.trim)
        case _                            => fail()
      }
      def number: Number = value match {
        case d: org.bson.types.Decimal128 => d.bigDecimalValue()
        case n: Number                    => n
        case _: String                    => bigDecimal
        case b: java.lang.Boolean         => java.lang.Integer.valueOf(if (b) 1 else 0)
        case _                            => fail()
      }
      def instant: java.time.Instant = value match {
        case d: java.sql.Timestamp       => d.toInstant
        case d: java.sql.Date            => new java.util.Date(d.getTime).toInstant
        case d: java.util.Date           => d.toInstant
        case i: java.time.Instant        => i
        case l: java.time.LocalDateTime  => l.atZone(java.time.ZoneId.systemDefault()).toInstant
        case o: java.time.OffsetDateTime => o.toInstant
        case z: java.time.ZonedDateTime  => z.toInstant
        case _                           => fail()
      }
      def zone = java.time.ZoneId.systemDefault()
      try {
        val converted: Any =
          if (target.isInstance(value)) value
          else if (target == classOf[java.lang.String]) value match {
            case bytes: Array[Byte]                                      => java.util.Base64.getEncoder.encodeToString(bytes)
            case d: org.mongodb.scala.bson.collection.immutable.Document => d.toJson()
            case d: org.bson.BsonValue                                   => d.toString
            case m: java.util.Map[_, _]                                  => new org.bson.Document(m.asInstanceOf[java.util.Map[String, AnyRef]]).toJson()
            case other                                                   => other.toString
          }
          else if (target == classOf[java.lang.Long]) java.lang.Long.valueOf(bigDecimal.longValueExact())
          else if (target == classOf[java.lang.Integer]) java.lang.Integer.valueOf(bigDecimal.intValueExact())
          else if (target == classOf[java.lang.Short]) java.lang.Short.valueOf(bigDecimal.shortValueExact())
          else if (target == classOf[java.lang.Byte]) java.lang.Byte.valueOf(bigDecimal.byteValueExact())
          else if (target == classOf[java.lang.Double]) java.lang.Double.valueOf(number.doubleValue())
          else if (target == classOf[java.lang.Float]) java.lang.Float.valueOf(number.floatValue())
          else if (target == classOf[java.math.BigDecimal]) bigDecimal
          else if (target == classOf[java.math.BigInteger]) bigDecimal.toBigIntegerExact()
          else if (target == classOf[java.lang.Boolean]) value match {
            case n: Number => java.lang.Boolean.valueOf(n.doubleValue() != 0)
            case s: String =>
              s.trim.toLowerCase(java.util.Locale.ROOT) match {
                case "true" | "1"  => java.lang.Boolean.TRUE
                case "false" | "0" => java.lang.Boolean.FALSE
                case _             => fail()
              }
            case _ => fail()
          }
          else if (target == classOf[java.sql.Timestamp]) java.sql.Timestamp.from(instant)
          else if (target == classOf[java.sql.Date]) new java.sql.Date(instant.toEpochMilli)
          else if (target == classOf[java.sql.Time]) new java.sql.Time(instant.toEpochMilli)
          else if (target == classOf[java.util.Date]) java.util.Date.from(instant)
          else if (target == classOf[java.time.Instant]) instant
          else if (target == classOf[java.time.LocalDateTime]) java.time.LocalDateTime.ofInstant(instant, zone)
          else if (target == classOf[java.time.LocalDate]) java.time.LocalDateTime.ofInstant(instant, zone).toLocalDate
          else if (target == classOf[java.time.LocalTime]) java.time.LocalDateTime.ofInstant(instant, zone).toLocalTime
          else if (target == classOf[java.time.OffsetDateTime]) java.time.OffsetDateTime.ofInstant(instant, zone)
          else if (target == classOf[java.util.UUID]) value match {
            case s: String => java.util.UUID.fromString(s)
            case _         => fail()
          }
          else fail()
        converted.asInstanceOf[T]
      }
      catch {
        case e: SQLException => throw e
        case e: Exception    => fail(e)
      }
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
    Option(row.getDateValue(columnLabel)).map(_.toInstant)
  }

  override def getURL(columnIndex: Int): URL = {
    checkClosed()
    Option(getString(columnIndex)).map(MongoDbResultSet.toUrl).orNull
  }

  override def getURL(columnLabel: String): URL = {
    checkClosed()
    Option(getString(columnLabel)).map(MongoDbResultSet.toUrl).orNull
  }

  override def getRowId(columnIndex: Int): RowId                = sqlFeatureNotSupported()
  override def getRowId(columnLabel: String): RowId             = sqlFeatureNotSupported()
  override def updateRowId(columnIndex: Int, x: RowId): Unit    = sqlFeatureNotSupported()
  override def updateRowId(columnLabel: String, x: RowId): Unit = sqlFeatureNotSupported()

  override def getHoldability: Int = {
    checkClosed()
    ResultSet.HOLD_CURSORS_OVER_COMMIT
  }

  override def updateNString(columnIndex: Int, nString: String): Unit    = sqlFeatureNotSupported()
  override def updateNString(columnLabel: String, nString: String): Unit = sqlFeatureNotSupported()
  override def getNString(columnIndex: Int): String                      = getString(columnIndex)
  override def getNString(columnLabel: String): String                   = getString(columnLabel)

  override def getNClob(columnIndex: Int): NClob                    = sqlFeatureNotSupported()
  override def getNClob(columnLabel: String): NClob                 = sqlFeatureNotSupported()
  override def updateNClob(columnIndex: Int, nClob: NClob): Unit    = updateClob(columnIndex, nClob)
  override def updateNClob(columnLabel: String, nClob: NClob): Unit = updateClob(columnLabel, nClob)

  override def getSQLXML(columnIndex: Int): SQLXML                        = sqlFeatureNotSupported()
  override def getSQLXML(columnLabel: String): SQLXML                     = sqlFeatureNotSupported()
  override def updateSQLXML(columnIndex: Int, xmlObject: SQLXML): Unit    = sqlFeatureNotSupported()
  override def updateSQLXML(columnLabel: String, xmlObject: SQLXML): Unit = sqlFeatureNotSupported()

  override def getNCharacterStream(columnIndex: Int): Reader                                   = sqlFeatureNotSupported()
  override def getNCharacterStream(columnLabel: String): Reader                                = sqlFeatureNotSupported()
  override def updateNCharacterStream(columnIndex: Int, x: Reader, length: Long): Unit         = updateCharacterStream(columnIndex, x, length)
  override def updateNCharacterStream(columnLabel: String, reader: Reader, length: Long): Unit = updateCharacterStream(columnLabel, reader, length)

  override def updateAsciiStream(columnIndex: Int, x: InputStream, length: Long): Unit = updateAsciiStream(metaData.getColumnName(columnIndex), x, length)

  override def updateAsciiStream(columnLabel: String, x: InputStream, length: Long): Unit = storeText(columnLabel, x, Some(length))

  override def updateAsciiStream(columnIndex: Int, x: InputStream): Unit = updateAsciiStream(metaData.getColumnName(columnIndex), x)

  override def updateAsciiStream(columnLabel: String, x: InputStream): Unit = storeText(columnLabel, x, None)

  // binary streams are stored as BsonBinary, without a length the whole stream is read
  override def updateBinaryStream(columnIndex: Int, x: InputStream, length: Long): Unit = updateBinaryStream(metaData.getColumnName(columnIndex), x, length)

  override def updateBinaryStream(columnLabel: String, x: InputStream, length: Long): Unit = storeBinary(columnLabel, x, Some(length))

  override def updateBinaryStream(columnIndex: Int, x: InputStream): Unit = updateBinaryStream(metaData.getColumnName(columnIndex), x)

  override def updateBinaryStream(columnLabel: String, x: InputStream): Unit = storeBinary(columnLabel, x, None)

  override def updateCharacterStream(columnIndex: Int, x: Reader, length: Long): Unit = updateCharacterStream(metaData.getColumnName(columnIndex), x, length)

  override def updateCharacterStream(columnLabel: String, reader: Reader, length: Long): Unit = storeCharacters(columnLabel, reader, Some(length))

  override def updateCharacterStream(columnIndex: Int, x: Reader): Unit = updateCharacterStream(metaData.getColumnName(columnIndex), x)

  override def updateCharacterStream(columnLabel: String, reader: Reader): Unit = storeCharacters(columnLabel, reader, None)

  override def updateNCharacterStream(columnIndex: Int, x: Reader): Unit         = updateCharacterStream(columnIndex, x)
  override def updateNCharacterStream(columnLabel: String, reader: Reader): Unit = updateCharacterStream(columnLabel, reader)

  override def updateBlob(columnIndex: Int, inputStream: InputStream, length: Long): Unit    = updateBinaryStream(columnIndex, inputStream, length)
  override def updateBlob(columnLabel: String, inputStream: InputStream, length: Long): Unit = updateBinaryStream(columnLabel, inputStream, length)
  override def updateBlob(columnIndex: Int, inputStream: InputStream): Unit                  = updateBinaryStream(columnIndex, inputStream)
  override def updateBlob(columnLabel: String, inputStream: InputStream): Unit               = updateBinaryStream(columnLabel, inputStream)

  override def updateClob(columnIndex: Int, reader: Reader, length: Long): Unit    = updateCharacterStream(columnIndex, reader, length)
  override def updateClob(columnLabel: String, reader: Reader, length: Long): Unit = updateCharacterStream(columnLabel, reader, length)
  override def updateClob(columnIndex: Int, reader: Reader): Unit                  = updateCharacterStream(columnIndex, reader)
  override def updateClob(columnLabel: String, reader: Reader): Unit               = updateCharacterStream(columnLabel, reader)

  override def updateNClob(columnIndex: Int, reader: Reader, length: Long): Unit    = updateCharacterStream(columnIndex, reader, length)
  override def updateNClob(columnLabel: String, reader: Reader, length: Long): Unit = updateCharacterStream(columnLabel, reader, length)
  override def updateNClob(columnIndex: Int, reader: Reader): Unit                  = updateCharacterStream(columnIndex, reader)
  override def updateNClob(columnLabel: String, reader: Reader): Unit               = updateCharacterStream(columnLabel, reader)

  override def getBlob(columnIndex: Int): Blob = {
    Option(getBytes(columnIndex)).map(new SerialBlob(_): Blob).orNull
  }

  override def getBlob(columnLabel: String): Blob = {
    Option(getBytes(columnLabel)).map(new SerialBlob(_): Blob).orNull
  }

  override def updateBlob(columnIndex: Int, x: Blob): Unit = updateBlob(metaData.getColumnName(columnIndex), x)

  override def updateBlob(columnLabel: String, x: Blob): Unit = {
    if (x == null) updateObject(columnLabel, null) else storeBinary(columnLabel, x.getBinaryStream, Some(x.length()))
  }

  override def getClob(columnIndex: Int): Clob = getClob(metaData.getColumnName(columnIndex))

  override def getClob(columnLabel: String): Clob = {
    checkClosed()
    Option(getString(columnLabel))
      .map(
        text => new SerialClob(text.toCharArray): Clob
      )
      .orNull
  }

  override def updateClob(columnIndex: Int, x: Clob): Unit = updateClob(metaData.getColumnName(columnIndex), x)

  override def updateClob(columnLabel: String, x: Clob): Unit = {
    if (x == null) updateObject(columnLabel, null) else storeCharacters(columnLabel, x.getCharacterStream, None)
  }

  override def getArray(columnIndex: Int): sql.Array = sqlFeatureNotSupported()

  override def getArray(columnLabel: String): sql.Array = sqlFeatureNotSupported()

  override def updateArray(columnIndex: Int, x: sql.Array): Unit = sqlFeatureNotSupported()

  override def updateArray(columnLabel: String, x: sql.Array): Unit = sqlFeatureNotSupported()

  override def unwrap[T](iface: Class[T]): T = {
    if (iface != null && iface.isInstance(this)) iface.cast(this) else throw new java.sql.SQLException("not a wrapper for " + iface)
  }

  override def isWrapperFor(iface: Class[?]): Boolean = iface != null && iface.isInstance(this)

  // the read-only and the column check come before the stream is read, a rejected update leaves the stream of the caller untouched;
  // a null stream sets NULL, a missing length reads everything, a negative or too large length is an error
  private def prepareStream(columnLabel: String, stream: AnyRef, length: Option[Long]): Boolean = {
    requireWritable()
    findColumn(columnLabel)
    length.foreach(
      l => if (l < 0 || l > Int.MaxValue) throw new SQLException(s"Invalid stream length $l: it must be between 0 and ${Int.MaxValue}")
    )
    if (stream == null) {
      updateObject(columnLabel, null)
    }
    stream != null
  }

  private def storeBinary(columnLabel: String, in: InputStream, length: Option[Long]): Unit =
    if (prepareStream(columnLabel, in, length)) {
      updateBytes(
        columnLabel,
        length
          .map(
            l => in.readNBytes(l.toInt)
          )
          .getOrElse(in.readAllBytes())
      )
    }

  private def storeText(columnLabel: String, in: InputStream, length: Option[Long]): Unit =
    if (prepareStream(columnLabel, in, length)) {
      updateString(
        columnLabel,
        new String(
          length
            .map(
              l => in.readNBytes(l.toInt)
            )
            .getOrElse(in.readAllBytes()),
          StandardCharsets.UTF_8
        )
      )
    }

  private def storeCharacters(columnLabel: String, reader: Reader, length: Option[Long]): Unit =
    if (prepareStream(columnLabel, reader, length)) {
      updateString(columnLabel, convertReaderToString(reader, length))
    }

  // with a length at most that many chars are read, the rest of the reader stays unread (like readNBytes of the byte streams)
  private def convertReaderToString(reader: Reader, length: Option[Long]): String = {
    val buffer    = new StringBuilder
    val chars     = new scala.Array[Char](8192)
    var remaining = length.getOrElse(Long.MaxValue)
    var n         = if (remaining <= 0) -1 else reader.read(chars, 0, math.min(chars.length.toLong, remaining).toInt)
    while (n != -1) {
      buffer.appendAll(chars, 0, n)
      remaining -= n
      n = if (remaining <= 0) -1 else reader.read(chars, 0, math.min(chars.length.toLong, remaining).toInt)
    }
    buffer.toString()
  }

}

private object MongoDbResultSet {
  private val MaxLongDecimal = java.math.BigDecimal.valueOf(Long.MaxValue)
  private val MinLongDecimal = java.math.BigDecimal.valueOf(Long.MinValue)

  def toUrl(value: String): java.net.URL =
    try new URI(value).toURL
    catch {
      case e @ (_: java.net.MalformedURLException | _: IllegalArgumentException | _: java.net.URISyntaxException) =>
        throw new java.sql.SQLException(s"'$value' is not a valid URL", e)
    }
}
