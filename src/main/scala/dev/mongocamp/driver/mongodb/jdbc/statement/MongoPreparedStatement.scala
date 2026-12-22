package dev.mongocamp.driver.mongodb.jdbc.statement

import com.typesafe.scalalogging.LazyLogging
import dev.mongocamp.driver.mongodb.bson.BsonConverter
import dev.mongocamp.driver.mongodb.exception.SqlCommandNotSupportedException
import dev.mongocamp.driver.mongodb.jdbc.resultSet.ListRowSource
import dev.mongocamp.driver.mongodb.jdbc.resultSet.MongoDbResultSet
import dev.mongocamp.driver.mongodb.jdbc.resultSet.ObservableRowSource
import dev.mongocamp.driver.mongodb.jdbc.resultSet.RowSource
import dev.mongocamp.driver.mongodb.jdbc.MongoJdbcCloseable
import dev.mongocamp.driver.mongodb.jdbc.MongoJdbcConnection
import dev.mongocamp.driver.mongodb.jdbc.SqlDateTimeConverter
import dev.mongocamp.driver.mongodb.json._
import dev.mongocamp.driver.mongodb.json.JsonConverter
import dev.mongocamp.driver.mongodb.sql.MongoSqlQueryHolder
import dev.mongocamp.driver.mongodb.sql.RunOptions
import dev.mongocamp.driver.mongodb.Converter
import dev.mongocamp.driver.mongodb.GenericObservable
import java.io.InputStream
import java.io.Reader
import java.net.URL
import java.sql
import java.sql.BatchUpdateException
import java.sql.Blob
import java.sql.CallableStatement
import java.sql.Clob
import java.sql.Connection
import java.sql.Date
import java.sql.NClob
import java.sql.ParameterMetaData
import java.sql.Ref
import java.sql.ResultSet
import java.sql.ResultSetMetaData
import java.sql.RowId
import java.sql.SQLException
import java.sql.SQLFeatureNotSupportedException
import java.sql.SQLTimeoutException
import java.sql.SQLWarning
import java.sql.SQLXML
import java.sql.Time
import java.sql.Timestamp
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.OffsetDateTime
import java.time.ZonedDateTime
import java.util
import java.util.concurrent.TimeUnit
import java.util.Calendar
import java.util.UUID
import org.joda.time.DateTime
import org.joda.time.ReadableInstant
import org.mongodb.scala.bson.collection.immutable.Document
import org.mongodb.scala.Observable
import scala.collection.mutable
import scala.concurrent.duration.Duration
import scala.jdk.CollectionConverters._
import scala.util.Try

object MongoPreparedStatement {

  /** The time the client waits longer than the server limit, so the server's timeout error is the one reported. */
  private[jdbc] val ClientWaitGrace: Duration = Duration(5, TimeUnit.SECONDS)

  def apply(connection: MongoJdbcConnection): MongoPreparedStatement = new MongoPreparedStatement(connection)

  /** A server `MaxTimeMSExpired` (code 50), a driver operation timeout or the client wait for the result timed out. */
  private[jdbc] def isTimeout(e: Throwable): Boolean =
    Iterator
      .iterate(e)(_.getCause)
      .takeWhile(_ != null)
      .take(10)
      .exists {
        case _: com.mongodb.MongoOperationTimeoutException => true
        case _: com.mongodb.MongoExecutionTimeoutException => true
        case m: com.mongodb.MongoException                 => m.getCode == 50
        case _: java.util.concurrent.TimeoutException      => true
        case _                                             => false
      }

  /** Maps every driver or client error to a SQLException (a timeout to a SQLTimeoutException), a SQLException stays as it is. */
  private[jdbc] def toSqlException(e: Throwable): SQLException = e match {
    case s: SQLException         => s
    case i: InterruptedException =>
      Thread.currentThread().interrupt()
      new SQLException(i.getMessage, i)
    case u: SqlCommandNotSupportedException => new SQLFeatureNotSupportedException(u.getMessage, u)
    case t if isTimeout(t)                  => new SQLTimeoutException(t.getMessage, t)
    case t                                  => new SQLException(t.getMessage, t)
  }
}

class MongoPreparedStatement(val connection: MongoJdbcConnection) extends CallableStatement with MongoJdbcCloseable with LazyLogging {

  def this(connection: MongoJdbcConnection, sql: String) = {
    this(connection)
    setSql(sql)
  }

  // 10 seconds client wait without a server limit, as in 3.3.7; an explicit setQueryTimeout also limits the server
  private var _queryTimeout: Int                              = 10
  private var _queryTimeoutSet: Boolean                       = false
  private var _sql: String                                    = null
  private var _lastResultSet: ResultSet                       = null
  private var _lastUpdateCount: Int                           = -1
  private var _lastIsQuery: Boolean                           = false
  private var _maxRows: Int                                   = 0
  private var _fetchSize: Int                                 = 0
  @volatile private var _streamingResultSet: MongoDbResultSet = null
  private lazy val parameters                                 = mutable.Map[Int, String]()
  // documents and arrays are not rendered into the SQL text: the SQL keeps a named placeholder and the BSON value is handed to the query holder
  private lazy val structuredParameters = mutable.Map[Int, org.bson.BsonValue]()

  override def isClosed: Boolean = super.isClosed || connection.isClosed

  // a statement of a closed connection must not run: the provider would otherwise create a new, never closed client
  override protected def checkClosed(): Unit = {
    super.checkClosed()
    if (connection.isClosed) {
      throw new SQLException("Closed " + connection.getClass.getSimpleName)
    }
  }

  override def execute(sql: String): Boolean = {
    checkClosed()
    if (sql == null) {
      throw new SQLException("sql must not be null")
    }
    finishExecute(executeQuery(sql))
  }

  // true: the result of a query is available with getResultSet; false: an update count statement, the count is available with getUpdateCount
  private def finishExecute(resultSet: ResultSet): Boolean =
    if (_lastIsQuery) true
    else {
      updateCountOf(resultSet)
      false
    }

  override def executeQuery(sql: String): ResultSet = {
    checkClosed()
    if (sql == null) {
      throw new SQLException("sql must not be null")
    }
    executeQueryOf(MongoSqlQueryHolder(sql))
  }

  // the parse happens inside the by-name argument: a parse error is mapped like every other error, after a streaming result set was closed
  private def executeQueryOf(parsed: => MongoSqlQueryHolder): ResultSet = {
    var wrote = false
    try {
      // a streaming result set of this statement is cancelled by the next query, also by one that does not parse
      closeStreamingResultSet()
      // re-executing closes the previous result set
      Option(_lastResultSet).foreach(
        rs => Try(rs.close())
      )
      _lastResultSet = null
      _lastUpdateCount = -1
      _lastIsQuery = false
      _warning = null
      val queryHolder = parsed
      val downgraded  = explicitUpdatable && queryHolder.isSelect && !queryHolder.updatableSource
      // reads (SELECT, SHOW TABLES/DATABASES, EXECUTE/CALL) run on a read-only connection, everything else is rejected
      if (!queryHolder.returnsRows) {
        connection.checkWritable()
        // an insert, update or DDL changes the columns that getColumns reports
        connection.invalidateColumnCache()
        wrote = true
      }
      _lastIsQuery = queryHolder.returnsRows
      // a fetch size reads a SELECT lazily with a server cursor, everything else is loaded completely
      val streaming = _fetchSize > 0 && queryHolder.isSelect
      // the _id of an unselected column is removed inside the pipeline
      val options    = RunOptions(excludeUnselectedId = !queryHolder.selectsField("_id"), batchSize = if (streaming) Some(_fetchSize) else None)
      val observable = runQuery(queryHolder, _maxRows, serverTimeout, options)
      // an aggregate without GROUP BY over no rows is one row (count 0, every other aggregate NULL); with GROUP BY or DISTINCT there is no row
      def emptyAggregateRow(): Vector[Document] = {
        val emptyDocument = mutable.Map[String, Any]()
        queryHolder.getSelectColumns.foreach(
          key => emptyDocument.put(key, if (queryHolder.getCountColumns.contains(key)) 0 else null)
        )
        Vector(Converter.toDocument(emptyDocument.toMap))
      }
      val emptyAggregate    = queryHolder.hasAggregateInSelect && !queryHolder.hasGroupingColumns
      val source: RowSource =
        if (streaming) {
          val stream = new ObservableRowSource(observable, _fetchSize, clientWait)
          try {
            if (emptyAggregate && !stream.hasNext) {
              stream.close()
              new ListRowSource(emptyAggregateRow())
            }
            else stream
          }
          catch {
            case e: Throwable =>
              stream.close()
              throw e
          }
        }
        else {
          val response = observable.results(clientWait).toVector
          new ListRowSource(if (response.isEmpty && emptyAggregate) emptyAggregateRow() else response)
        }
      // a failure from here on must not leave the cursor open
      try {
        val collectionName = Option(queryHolder.getCollection).map(
          c => connection.getDatabaseProvider.dao(c)
        )
        val resultSet =
          new MongoDbResultSet(collectionName.orNull, source, getQueryTimeout, queryHolder.getSelectColumns, queryHolder.updatableSource && !explicitReadOnly)
        if (source.isInstanceOf[ObservableRowSource]) {
          resultSet.streamFetchSize = _fetchSize
          connection.registerStream(resultSet)
          _streamingResultSet = resultSet
        }
        resultSet.connectionClosed = () => connection.isClosed
        resultSet.updateSourcePath = label => queryHolder.updateSourcePath(label)
        resultSet.producingStatement = this
        resultSet.readOnlyRequested = explicitReadOnly
        // refreshRow: the query of this result set for the row with the _id, like the original query (timeout included)
        // the timeouts are those of the execution (as for insertRow/updateRow/deleteRow), a later setQueryTimeout does not change them
        val refreshServerTimeout = serverTimeout
        val refreshClientWait    = clientWait
        resultSet.refetchRow = id => refetchRow(queryHolder, id, refreshServerTimeout, refreshClientWait)
        resultSet.checkWritable = () => connection.checkWritable()
        resultSet.afterWrite = () => connection.invalidateColumnCache()
        resultSet.serverTimeout = _queryTimeoutSet
        _lastResultSet = resultSet
        // a warning only for a query that succeeded
        if (downgraded) {
          _warning =
            new SQLWarning("CONCUR_UPDATABLE was requested, but the result set is read-only: only a plain SELECT of one collection is updatable", "01000")
        }
        resultSet
      }
      catch {
        case e: Throwable =>
          source.close()
          throw e
      }
    }
    catch {
      case e: Exception => throw MongoPreparedStatement.toSqlException(e)
    }
    // invalidate again after the write completed: an analysis that ran meanwhile has seen the old data
    finally if (wrote) connection.invalidateColumnCache()
  }

  private def closeStreamingResultSet(): Unit = {
    val open = synchronized {
      val current = _streamingResultSet
      _streamingResultSet = null
      current
    }
    if (open != null) open.close()
  }

  // an open streaming result set holds a server cursor and every result set holds its rows: the current one is closed with its statement
  override def close(): Unit = {
    try closeStreamingResultSet()
    finally {
      val current = _lastResultSet
      _lastResultSet = null
      try if (current != null) Try(current.close())
      finally super.close()
    }
  }

  // test seam: the observable of the query, tests override it to inject a stub observable without a server
  private[jdbc] def runQuery(queryHolder: MongoSqlQueryHolder, maxRows: Int, maxTime: Duration, options: RunOptions): Observable[Document] =
    queryHolder.run(connection.getDatabaseProvider, allowDiskUsage = true, maxRows, maxTime, options)

  // test seam: the (server timeout, client wait) the last refreshRow of a result set of this statement received
  @volatile private[jdbc] var lastRefreshTimeouts: Option[(Duration, Duration)] = None

  private def refetchRow(
    queryHolder: MongoSqlQueryHolder,
    id: org.bson.BsonValue,
    refreshServerTimeout: Duration,
    refreshClientWait: Duration
  ): Option[Document] = {
    lastRefreshTimeouts = Some((refreshServerTimeout, refreshClientWait))
    runQuery(queryHolder, 0, refreshServerTimeout, RunOptions(excludeUnselectedId = !queryHolder.selectsField("_id"), rowId = Some(id)))
      .results(refreshClientWait)
      .headOption
  }

  // an explicit query timeout in seconds is the server operation timeout (maxTimeMS); 0 or no setQueryTimeout call is no server limit
  private def serverTimeout: Duration =
    if (_queryTimeoutSet && _queryTimeout > 0) Duration(_queryTimeout.toLong, TimeUnit.SECONDS) else Duration.Inf

  // test seam: the time the client waits longer than the server limit (default 5 seconds)
  private[jdbc] var clientWaitGrace: Duration = MongoPreparedStatement.ClientWaitGrace

  // with a server limit the client waits a little longer, so the server's timeout error is the one reported; without
  // setQueryTimeout the client waits the default 10 seconds (as in 3.3.7), 0 waits without limit
  private def clientWait: Duration =
    if (_queryTimeout <= 0) Duration.Inf
    else if (_queryTimeoutSet) Duration(_queryTimeout.toLong, TimeUnit.SECONDS) + clientWaitGrace
    else Duration(_queryTimeout.toLong, TimeUnit.SECONDS)

  def setSql(sql: String): Unit = {
    _sql = sql
  }

  // a structured parameter is also in `parameters` (its text is only what getString returns), so only parameters without a placeholder count
  // text parameters are substituted into the SQL text: it is parsed without the (static) parse cache; structured parameters stay placeholders, so the text is cacheable
  private def parseWithParameters(sql: String, values: Map[String, org.bson.BsonValue]): MongoSqlQueryHolder =
    if (parameters.keySet.forall(structuredParameters.contains)) MongoSqlQueryHolder.withParameters(sql, values)
    else MongoSqlQueryHolder.parseUncached(sql, values)

  override def executeQuery(): ResultSet = {
    checkClosed()
    val sql    = replaceParameters(_sql)
    val values = structuredValues()
    executeQueryOf(parseWithParameters(sql, values))
  }

  override def executeUpdate(): Int = {
    checkClosed()
    val sql    = replaceParameters(_sql)
    val values = structuredValues()
    updateCountOf(executeQueryOf(parseWithParameters(sql, values)))
  }

  override def setNull(parameterIndex: Int, sqlType: Int): Unit = {
    checkClosed()
    setObject(parameterIndex, null)
  }

  override def setArray(parameterIndex: Int, x: java.sql.Array): Unit = {
    sqlFeatureNotSupported()
  }

  override def setBoolean(parameterIndex: Int, x: Boolean): Unit = {
    checkClosed()
    setObject(parameterIndex, x)
  }

  override def setByte(parameterIndex: Int, x: Byte): Unit = {
    checkClosed()
    setObject(parameterIndex, x)
  }

  override def setShort(parameterIndex: Int, x: Short): Unit = {
    checkClosed()
    setObject(parameterIndex, x)
  }

  override def setInt(parameterIndex: Int, x: Int): Unit = {
    checkClosed()
    setObject(parameterIndex, x)
  }

  override def setLong(parameterIndex: Int, x: Long): Unit = {
    checkClosed()
    setObject(parameterIndex, x)
  }

  override def setFloat(parameterIndex: Int, x: Float): Unit = {
    checkClosed()
    setObject(parameterIndex, x)
  }

  override def setDouble(parameterIndex: Int, x: Double): Unit = {
    checkClosed()
    setObject(parameterIndex, x)
  }

  override def setBigDecimal(parameterIndex: Int, x: java.math.BigDecimal): Unit = {
    checkClosed()
    setObject(parameterIndex, x)
  }

  override def setString(parameterIndex: Int, x: String): Unit = {
    checkClosed()
    if (x == null) {
      setObject(parameterIndex, null)
    }
    else {
      putParameter(parameterIndex, SqlParameterRenderer.stringLiteral(x))
    }
  }

  override def setBytes(parameterIndex: Int, x: Array[Byte]): Unit = {
    checkClosed()
    if (x == null) {
      setNull(parameterIndex, java.sql.Types.VARBINARY)
    }
    else {
      setObject(parameterIndex, x)
    }
  }

  override def setDate(parameterIndex: Int, x: Date): Unit = {
    checkClosed()
    setObject(parameterIndex, x)
  }

  override def setTime(parameterIndex: Int, x: Time): Unit = {
    checkClosed()
    setObject(parameterIndex, x)
  }

  override def setTimestamp(parameterIndex: Int, x: Timestamp): Unit = {
    checkClosed()
    setObject(parameterIndex, x)
  }

  override def setAsciiStream(parameterIndex: Int, x: InputStream, length: Int): Unit = {
    sqlFeatureNotSupported()
  }

  override def setUnicodeStream(parameterIndex: Int, x: InputStream, length: Int): Unit = {
    sqlFeatureNotSupported()
  }

  override def setBinaryStream(parameterIndex: Int, x: InputStream, length: Int): Unit = {
    sqlFeatureNotSupported()
  }

  private def setReader(parameterIndex: Int, reader: Reader, maxLength: Long = -1L): Unit = {
    if (reader == null) {
      setString(parameterIndex, null)
    }
    else {
      val out    = new java.lang.StringBuilder()
      val buffer = new Array[Char](4096)
      var left   = if (maxLength < 0) Long.MaxValue else maxLength
      var read   = if (left > 0) reader.read(buffer, 0, math.min(buffer.length.toLong, left).toInt) else -1
      while (read != -1) {
        out.append(buffer, 0, read)
        left -= read
        read = if (left > 0) reader.read(buffer, 0, math.min(buffer.length.toLong, left).toInt) else -1
      }
      setString(parameterIndex, out.toString)
    }
  }

  private def setClobValue(parameterIndex: Int, clob: Clob): Unit = {
    if (clob == null) {
      setString(parameterIndex, null)
    }
    else {
      setString(parameterIndex, clob.getSubString(1, clob.length().toInt))
    }
  }

  private def replaceParameters(sql: String): String = {
    if (sql == null) {
      throw new SQLException("sql must not be null")
    }
    SqlParameterRenderer.bind(
      sql,
      parameters.toMap ++ structuredParameters.keys.map(
        i => i -> SqlParameterRenderer.placeholder(i)
      )
    )
  }

  // a text value replaces a document or array that was set for the same index before
  private def putParameter(index: Int, text: String): Unit = {
    structuredParameters.remove(index)
    parameters.put(index, text)
  }

  private def structuredValues(): Map[String, org.bson.BsonValue] =
    structuredParameters.iterator.map {
      case (i, v) => SqlParameterRenderer.placeholderName(i) -> copyOf(v)
    }.toMap

  // every statement execution and every batch entry gets its own copy of the (mutable) BSON value
  private def copyOf(value: org.bson.BsonValue): org.bson.BsonValue = value match {
    case d: org.bson.BsonDocument => d.clone()
    case a: org.bson.BsonArray    => a.clone()
    case b: org.bson.BsonBinary   => new org.bson.BsonBinary(b.getType, b.getData.clone())
    case other                    => other
  }

  override def clearParameters(): Unit = {
    checkClosed()
    parameters.clear()
    structuredParameters.clear()
  }

  override def setObject(parameterIndex: Int, x: Any, targetSqlType: Int): Unit = {
    checkClosed()
    setObject(parameterIndex, x)
  }

  override def setObject(parameterIndex: Int, x: Any): Unit = {
    checkClosed()
    x match {
      case null =>
        putParameter(parameterIndex, "null")
      case v @ (_: java.util.Date | _: ReadableInstant | _: org.joda.time.LocalDate | _: org.joda.time.LocalDateTime | _: Instant | _: LocalDate |
          _: LocalDateTime | _: ZonedDateTime | _: OffsetDateTime) =>
        putParameter(parameterIndex, dateParameter(BsonConverter.toBson(v).asDateTime().getValue))
      case uuid: UUID =>
        putParameter(parameterIndex, SqlParameterRenderer.stringLiteral(uuid.toString))
      case s: String =>
        putParameter(parameterIndex, SqlParameterRenderer.stringLiteral(s))
      case a: Array[Byte] =>
        // the JSON of a byte array is a list of numbers (what getString of a result set returns for binary), the value itself is stored as a copy as BSON binary
        putParameter(parameterIndex, new JsonConverter().toJson(a))
        structuredParameters.put(parameterIndex, new org.bson.BsonBinary(a.clone()))
      case c @ (_: Iterable[_] | _: java.util.Collection[_] | _: java.util.Map[_, _] | _: Array[_]) =>
        def rejected() = {
          // a rejected value must not leave the value of an earlier call bound
          parameters.remove(parameterIndex)
          structuredParameters.remove(parameterIndex)
        }
        val (json, bson) =
          try {
            val json = CirceConverter.encodeAnyToJson(toScalaValue(c))
            val bson = BsonJson.fromJson(json)
            // checked on the BSON value: it is what is stored, Option, Either and case classes are already unpacked there
            rejectOperatorKeys(bson)
            (json, bson)
          }
          catch {
            case e: SQLException =>
              rejected()
              throw e
            case scala.util.control.NonFatal(e) =>
              rejected()
              throw new SQLException(e.getMessage, e)
          }
        // the JSON text is only what getString returns; the SQL gets a placeholder and the document or array as BSON (ObjectId and dates are strings, like in the text)
        putParameter(parameterIndex, json.noSpaces)
        structuredParameters.put(parameterIndex, bson)
      // only known number types are written unquoted into the SQL text, the toString of any other Number is quoted like an object
      case d: java.lang.Double if d.isNaN || d.isInfinite =>
        putParameter(parameterIndex, d.toString)
        structuredParameters.put(parameterIndex, new org.bson.BsonDouble(d))
      case f: java.lang.Float if f.isNaN || f.isInfinite =>
        putParameter(parameterIndex, f.toString)
        structuredParameters.put(parameterIndex, new org.bson.BsonDouble(f.doubleValue()))
      case oid: org.bson.types.ObjectId =>
        putParameter(parameterIndex, oid.toHexString)
        structuredParameters.put(parameterIndex, new org.bson.BsonObjectId(oid))
      case d: org.bson.types.Decimal128 =>
        putParameter(parameterIndex, d.toString)
        structuredParameters.put(parameterIndex, new org.bson.BsonDecimal128(d))
      case d @ (_: java.math.BigDecimal | _: java.math.BigInteger | _: scala.math.BigDecimal | _: scala.math.BigInt) =>
        // a rejected value must not leave the value of an earlier call bound
        parameters.remove(parameterIndex)
        structuredParameters.remove(parameterIndex)
        val decimal: java.math.BigDecimal = d match {
          case b: java.math.BigDecimal  => b
          case b: java.math.BigInteger  => new java.math.BigDecimal(b)
          case b: scala.math.BigDecimal => b.bigDecimal
          case b: scala.math.BigInt     => new java.math.BigDecimal(b.bigInteger)
        }
        // exact up to 34 digits, anything Decimal128 cannot hold exactly is rejected instead of rounded
        val bson =
          try new org.bson.BsonDecimal128(new org.bson.types.Decimal128(decimal))
          catch {
            case e: NumberFormatException => throw new SQLException(s"the number $decimal does not fit Decimal128 (34 digits)", e)
          }
        putParameter(parameterIndex, d.toString)
        structuredParameters.put(parameterIndex, bson)
      case n @ (_: java.lang.Byte | _: java.lang.Short | _: java.lang.Integer | _: java.lang.Long | _: java.lang.Float | _: java.lang.Double |
          _: java.util.concurrent.atomic.AtomicLong | _: java.util.concurrent.atomic.AtomicInteger | _: java.lang.Boolean) =>
        putParameter(parameterIndex, n.toString)
      case other =>
        putParameter(parameterIndex, SqlParameterRenderer.stringLiteral(other.toString))
    }
  }

  private val MaxParameterDepth = 100

  /** Converts nested Java collections, maps and arrays (also primitive arrays) at any depth into the equivalent Scala values, so they render like Scala Seq and
    * Map. A Document is converted through its BsonDocument (one nesting level). Map entries keep their insertion order. A self-referencing value, a nesting
    * deeper than 100 levels or two map keys with the same rendered text are rejected with a SQLException.
    */
  private def toScalaValue(x: Any): Any = toScalaValue(x, 0, new java.util.IdentityHashMap[AnyRef, AnyRef]())

  private def toScalaValue(x: Any, depth: Int, path: java.util.IdentityHashMap[AnyRef, AnyRef]): Any = {
    def nested(f: => Any): Any = {
      if (depth >= MaxParameterDepth) {
        throw new SQLException(s"Parameter values must not be nested deeper than $MaxParameterDepth levels")
      }
      val ref = x.asInstanceOf[AnyRef]
      if (path.containsKey(ref)) {
        throw new SQLException("Parameter values must not contain themselves")
      }
      path.put(ref, ref)
      try f
      finally path.remove(ref)
    }
    def convertMap(entries: Iterator[(Any, Any)]): Any = {
      val result = scala.collection.immutable.VectorMap.newBuilder[String, Any]
      val keys   = new java.util.HashSet[String]()
      entries.foreach {
        e =>
          val key = String.valueOf(e._1)
          if (!keys.add(key)) {
            throw new SQLException(s"Parameter map has two keys that render as '$key'")
          }
          result += key -> toScalaValue(e._2, depth + 1, path)
      }
      result.result()
    }
    x match {
      case null => null
      case b: org.bson.BsonBinary
          if b.getType != org.bson.BsonBinarySubType.UUID_STANDARD.getValue && b.getType != org.bson.BsonBinarySubType.UUID_LEGACY.getValue =>
        toScalaValue(b.getData, depth, path)
      case d: org.mongodb.scala.bson.collection.immutable.Document => toScalaValue(d.toBsonDocument, depth, path)
      case d: org.mongodb.scala.bson.collection.mutable.Document   => toScalaValue(d.toBsonDocument, depth, path)
      case c: java.util.Collection[_]                              => nested(c.asScala.toList.map(toScalaValue(_, depth + 1, path)))
      case m: java.util.Map[_, _]                                  =>
        nested(
          convertMap(
            m.asScala.iterator.map(
              e => (e._1: Any, e._2: Any)
            )
          )
        )
      case a: Array[_]                   => nested(a.toList.map(toScalaValue(_, depth + 1, path)))
      case m: scala.collection.Map[_, _] =>
        nested(
          convertMap(
            m.iterator.map(
              e => (e._1: Any, e._2: Any)
            )
          )
        )
      case s: scala.collection.Set[_] => nested(s.toList.map(toScalaValue(_, depth + 1, path)).toSet)
      case i: Iterable[_]             => nested(i.toList.map(toScalaValue(_, depth + 1, path)))
      case other                      => other
    }
  }

  /** A key that starts with `$` (an operator in a filter) or contains a `.` (a path in a filter, rejected by MongoDB before 5.0) is rejected at every level of
    * a Map, Document or List parameter, in INSERT, UPDATE and WHERE alike.
    */
  private def rejectOperatorKeys(value: org.bson.BsonValue): Unit = {
    if (value.isDocument) {
      value.asDocument().entrySet().asScala.foreach {
        e =>
          val key = e.getKey
          if (key.startsWith("$")) {
            throw new SQLException(s"Parameter keys must not start with a dollar sign: '$key'")
          }
          if (key.contains(".")) {
            throw new SQLException(s"Parameter keys must not contain a dot: '$key'")
          }
          rejectOperatorKeys(e.getValue)
      }
    }
    else if (value.isArray) {
      value.asArray().getValues.asScala.foreach(rejectOperatorKeys)
    }
  }

  override def execute(): Boolean = {
    finishExecute(executeQuery())
  }

  // the statement with its current parameters is rendered now; the parameters stay set for the next entry
  override def addBatch(): Unit = {
    checkClosed()
    if (_sql == null) {
      throw new SQLException("no sql set")
    }
    val sql    = replaceParameters(_sql)
    val values = structuredValues()
    _batch += sql
    _batchParameters += values
  }

  override def setCharacterStream(parameterIndex: Int, reader: Reader, length: Int): Unit = {
    setReader(parameterIndex, reader, length)
  }

  override def setRef(parameterIndex: Int, x: Ref): Unit = {
    sqlFeatureNotSupported()
  }

  override def setBlob(parameterIndex: Int, x: Blob): Unit = {
    sqlFeatureNotSupported()
  }

  override def setClob(parameterIndex: Int, x: Clob): Unit = {
    setClobValue(parameterIndex, x)
  }

  override def getMetaData: ResultSetMetaData = {
    checkClosed()
    null
  }

  override def setDate(parameterIndex: Int, x: Date, cal: Calendar): Unit = {
    checkClosed()
    if (x == null || cal == null) {
      setDate(parameterIndex, x)
    }
    else {
      putParameter(parameterIndex, dateParameter(SqlDateTimeConverter.dateToInstant(x, SqlDateTimeConverter.zoneId(cal)).toEpochMilli))
    }
  }

  override def setTime(parameterIndex: Int, x: Time, cal: Calendar): Unit = {
    checkClosed()
    if (x == null || cal == null) {
      setTime(parameterIndex, x)
    }
    else {
      putParameter(parameterIndex, dateParameter(SqlDateTimeConverter.timeToInstant(x, SqlDateTimeConverter.zoneId(cal)).toEpochMilli))
    }
  }

  /** The calendar is ignored: a Timestamp is an instant and MongoDB stores instants (BSON dates), so there is no wall time to reinterpret in the time zone of
    * the calendar.
    */
  override def setTimestamp(parameterIndex: Int, x: Timestamp, cal: Calendar): Unit = {
    setTimestamp(parameterIndex, x)
  }

  private val OutParameterMessage = "OUT parameters are not supported; read results through the ResultSet"

  private val TimestampLiteralPrefix = "TIMESTAMP "

  private def dateParameter(millis: Long): String = s"$TimestampLiteralPrefix'${Instant.ofEpochMilli(millis)}'"

  override def setNull(parameterIndex: Int, sqlType: Int, typeName: String): Unit = {
    setNull(parameterIndex, sqlType)
  }

  override def setURL(parameterIndex: Int, x: URL): Unit = {
    if (x == null) {
      setNull(parameterIndex, java.sql.Types.DATALINK)
    }
    else {
      setString(parameterIndex, x.toString)
    }
  }

  override def getParameterMetaData: ParameterMetaData = {
    sqlFeatureNotSupported()
  }

  override def setRowId(parameterIndex: Int, x: RowId): Unit = {
    sqlFeatureNotSupported()
  }

  override def setNString(parameterIndex: Int, value: String): Unit = {
    setString(parameterIndex, value)
  }

  override def setNCharacterStream(parameterIndex: Int, value: Reader, length: Long): Unit = {
    setReader(parameterIndex, value, length)
  }

  override def setNClob(parameterIndex: Int, value: NClob): Unit = {
    setClobValue(parameterIndex, value)
  }

  override def setClob(parameterIndex: Int, reader: Reader, length: Long): Unit = {
    setReader(parameterIndex, reader, length)
  }

  override def setBlob(parameterIndex: Int, inputStream: InputStream, length: Long): Unit = {
    sqlFeatureNotSupported()
  }

  override def setNClob(parameterIndex: Int, reader: Reader, length: Long): Unit = {
    setReader(parameterIndex, reader, length)
  }

  override def setSQLXML(parameterIndex: Int, xmlObject: SQLXML): Unit = {
    sqlFeatureNotSupported()
  }

  override def setObject(parameterIndex: Int, x: Any, targetSqlType: Int, scaleOrLength: Int): Unit = {
    setObject(parameterIndex, x)
  }

  override def setAsciiStream(parameterIndex: Int, x: InputStream, length: Long): Unit = {
    sqlFeatureNotSupported()
  }

  override def setBinaryStream(parameterIndex: Int, x: InputStream, length: Long): Unit = {
    sqlFeatureNotSupported()
  }

  override def setCharacterStream(parameterIndex: Int, reader: Reader, length: Long): Unit = {
    setReader(parameterIndex, reader, length)
  }

  override def setAsciiStream(parameterIndex: Int, x: InputStream): Unit = {
    sqlFeatureNotSupported()
  }

  override def setBinaryStream(parameterIndex: Int, x: InputStream): Unit = {
    sqlFeatureNotSupported()
  }

  override def setCharacterStream(parameterIndex: Int, reader: Reader): Unit = {
    setReader(parameterIndex, reader)
  }

  override def setNCharacterStream(parameterIndex: Int, value: Reader): Unit = {
    setReader(parameterIndex, value)
  }

  override def setClob(parameterIndex: Int, reader: Reader): Unit = {
    setReader(parameterIndex, reader)
  }

  override def setBlob(parameterIndex: Int, inputStream: InputStream): Unit = {
    sqlFeatureNotSupported()
  }

  override def setNClob(parameterIndex: Int, reader: Reader): Unit = {
    setReader(parameterIndex, reader)
  }

  override def executeUpdate(sql: String): Int = {
    checkClosed()
    if (sql == null) {
      throw new SQLException("sql must not be null")
    }
    updateCountOf(executeQueryOf(MongoSqlQueryHolder(sql)))
  }

  private def updateCountOf(updateResponse: ResultSet): Int = {
    try updateCountOfResponse(updateResponse)
    finally Try(updateResponse.close())
  }

  private def updateCountOfResponse(updateResponse: ResultSet): Int = {
    updateResponse.next()
    val hasColumn: String => Boolean = updateResponse match {
      case r: MongoDbResultSet => label => r.columnIndexOrZero(label) > 0
      case r                   => label => Try(r.findColumn(label)).isSuccess
    }
    def count(label: String): Int = if (hasColumn(label)) updateResponse.getInt(label) else 0
    val updateCount               = count("modifiedCount") + count("deletedCount") + count("insertedCount")
    _lastUpdateCount = updateCount
    _lastResultSet = null
    updateCount
  }

  override def getMaxFieldSize: Int = {
    checkClosed()
    0
  }

  override def setMaxFieldSize(max: Int): Unit = {
    checkClosed()
  }

  override def getMaxRows: Int = {
    checkClosed()
    _maxRows
  }

  override def setMaxRows(max: Int): Unit = {
    checkClosed()
    if (max < 0) {
      throw new SQLException("maxRows must not be negative")
    }
    _maxRows = max
  }

  override def setEscapeProcessing(enable: Boolean): Unit = {
    checkClosed()
  }

  override def getQueryTimeout: Int = _queryTimeout

  override def setQueryTimeout(seconds: Int): Unit = {
    if (seconds < 0) {
      throw new SQLException("query timeout must not be negative")
    }
    _queryTimeout = seconds
    _queryTimeoutSet = true
  }

  override def cancel(): Unit = {
    // closes the streaming result set (and its cursor); a statement without a streaming result has nothing to cancel
    closeStreamingResultSet()
  }

  override def getWarnings: SQLWarning = {
    checkClosed()
    _warning
  }

  override def clearWarnings(): Unit = {
    checkClosed()
    _warning = null
  }

  override def setCursorName(name: String): Unit = {
    checkClosed()
  }

  override def getResultSet: ResultSet = {
    checkClosed()
    _lastResultSet
  }

  override def getUpdateCount: Int = {
    checkClosed()
    _lastUpdateCount
  }

  override def getMoreResults: Boolean = {
    checkClosed()
    Option(_lastResultSet).foreach(
      rs => Try(rs.close())
    )
    _lastResultSet = null
    _lastUpdateCount = -1
    false
  }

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
    if (rows < 0) {
      throw new SQLException("fetchSize must not be negative")
    }
    _fetchSize = rows
  }

  override def getFetchSize: Int = {
    _fetchSize
  }

  // the concurrency requested by createStatement/prepareStatement; whether a result set is updatable is decided by the query shape (MongoDbResultSet.getConcurrency)
  @volatile private[jdbc] var requestedConcurrency: Int = ResultSet.CONCUR_READ_ONLY
  // CONCUR_READ_ONLY was requested explicitly: the result sets are read-only; the default statement keeps updatable result sets (query shape)
  @volatile private[jdbc] var explicitReadOnly: Boolean = false
  // CONCUR_UPDATABLE was requested explicitly: a query that cannot be updated (JOIN, GROUP BY, ...) gets a SQLWarning
  @volatile private[jdbc] var explicitUpdatable: Boolean = false
  @volatile private var _warning: SQLWarning             = null

  override def getResultSetConcurrency: Int = {
    checkClosed()
    requestedConcurrency
  }

  override def getResultSetType: Int = {
    checkClosed()
    ResultSet.TYPE_FORWARD_ONLY
  }

  // the rendered SQL texts of the added batch entries
  private val _batch = mutable.ArrayBuffer[String]()
  // the structured parameter values of the entries of _batch (same index, empty for an entry added as text)
  private val _batchParameters = mutable.ArrayBuffer[Map[String, org.bson.BsonValue]]()

  private var _batchRoundTrips: Int = 0

  // test seam: server commands of the last executeBatch (a merged group of inserts is one command)
  private[jdbc] def batchRoundTrips: Int = _batchRoundTrips

  override def addBatch(sql: String): Unit = {
    checkClosed()
    if (sql == null) {
      throw new SQLException("sql must not be null")
    }
    _batch += sql
    _batchParameters += Map.empty
  }

  override def clearBatch(): Unit = {
    checkClosed()
    _batch.clear()
    _batchParameters.clear()
  }

  /** Executes the added entries in order. Consecutive INSERTs into the same collection are sent as one ordered `insertMany`, every other entry runs as
    * `executeUpdate` would. A SELECT (or an unparsable entry) is rejected before anything runs. The batch is cleared afterwards, also on failure.
    */
  override def executeBatch(): Array[Int] = {
    checkClosed()
    _warning = null
    // like every query of the statement, a batch ends an open streaming result set
    closeStreamingResultSet()
    val entries = _batch.toList.zip(_batchParameters.toList)
    _batch.clear()
    _batchParameters.clear()
    _batchRoundTrips = 0
    // batch entries are one-off texts: parsed without the parse cache
    val holders =
      try
        entries.map {
          case (sql, values) => MongoSqlQueryHolder.parseUncached(sql, values)
        }
      catch {
        case e: Exception => throw new BatchUpdateException(e.getMessage, Array.empty[Int], e)
      }
    if (holders.exists(_.isSelect)) {
      throw new BatchUpdateException("A SELECT can not be part of a batch", Array.empty[Int])
    }
    if (holders.exists(!_.returnsRows)) {
      connection.invalidateColumnCache()
      try connection.checkWritable()
      catch {
        case e: SQLException => throw new BatchUpdateException(e.getMessage, e.getSQLState, Array.empty[Int], e)
      }
    }
    val counts                                                       = mutable.ArrayBuffer[Int]()
    def fail(cause: Throwable, extra: Seq[Int] = Seq.empty): Nothing = {
      cause match {
        case _: InterruptedException => Thread.currentThread().interrupt()
        case _                       =>
      }
      throw new BatchUpdateException(cause.getMessage, (counts ++ extra).toArray, cause)
    }
    var rest = holders
    try {
      while (rest.nonEmpty) {
        val head = rest.head
        if (head.isInsert) {
          val group = rest.takeWhile(
            h => h.isInsert && h.getCollection == head.getCollection
          )
          rest = rest.drop(group.size)
          _batchRoundTrips += 1
          try {
            insertGroup(head.getCollection, group.flatMap(_.insertDocuments))
            counts ++= group.map(_.insertDocuments.size)
          }
          catch {
            case e: Exception =>
              val inserted  = findBulkWriteException(e).map(_.getWriteResult.getInsertedCount).getOrElse(0)
              var done      = 0
              val completed = mutable.ArrayBuffer[Int]()
              var partial   = false
              group.foreach {
                h =>
                  val size = h.insertDocuments.size
                  if (!partial && done + size <= inserted) completed += size
                  else if (!partial && inserted > done) completed += java.sql.Statement.EXECUTE_FAILED
                  if (done + size > inserted) partial = true
                  done += size
              }
              // the entries after the failed one did not run; a failed entry without any inserted row is not reported
              fail(e, completed.toSeq)
          }
        }
        else {
          rest = rest.tail
          _batchRoundTrips += 1
          try counts += updateCountOf(executeQueryOf(head))
          catch {
            case e: Exception => fail(e)
          }
        }
      }
    }
    finally if (holders.exists(!_.returnsRows)) connection.invalidateColumnCache()
    counts.toArray
  }

  private def findBulkWriteException(e: Throwable): Option[com.mongodb.MongoBulkWriteException] = {
    var current = e
    var depth   = 0
    while (current != null && depth < 10) {
      current match {
        case b: com.mongodb.MongoBulkWriteException => return Some(b)
        case _                                      => current = current.getCause
      }
      depth += 1
    }
    None
  }

  private def insertGroup(collectionName: String, documents: List[Document]): Unit = {
    val plain      = connection.getDatabaseProvider.collection(collectionName)
    val collection = if (serverTimeout.isFinite) plain.withTimeout(serverTimeout) else plain
    collection.insertMany(documents).results(clientWait)
    ()
  }

  override def getConnection: Connection = {
    checkClosed()
    connection
  }

  override def getMoreResults(current: Int): Boolean = {
    checkClosed()
    if (
      current != java.sql.Statement.CLOSE_CURRENT_RESULT && current != java.sql.Statement.KEEP_CURRENT_RESULT && current != java.sql.Statement.CLOSE_ALL_RESULTS
    ) {
      throw new SQLException("invalid value for the current result: " + current)
    }
    // supportsMultipleOpenResults is false: more than one open result is not possible
    if (current == java.sql.Statement.KEEP_CURRENT_RESULT) {
      throw new java.sql.SQLFeatureNotSupportedException("KEEP_CURRENT_RESULT is not supported, multiple open results are not supported")
    }
    // CLOSE_ALL_RESULTS closes the (only) current result like CLOSE_CURRENT_RESULT
    Option(_lastResultSet).foreach(
      rs => Try(rs.close())
    )
    _lastResultSet = null
    _lastUpdateCount = -1
    false
  }

  override def getGeneratedKeys: ResultSet = {
    checkClosed()
    // MongoDB does not generate keys through this driver: an empty result set, never null
    new MongoDbResultSet(null, List.empty[Document], 0)
  }

  override def executeUpdate(sql: String, autoGeneratedKeys: Int): Int = {
    executeUpdate(sql)
  }

  override def executeUpdate(sql: String, columnIndexes: Array[Int]): Int = {
    executeUpdate(sql)
  }

  override def executeUpdate(sql: String, columnNames: Array[String]): Int = {
    executeUpdate(sql)
  }

  override def execute(sql: String, autoGeneratedKeys: Int): Boolean = {
    execute(sql)
  }

  override def execute(sql: String, columnIndexes: Array[Int]): Boolean = {
    execute(sql)
  }

  override def execute(sql: String, columnNames: Array[String]): Boolean = {
    execute(sql)
  }

  override def getResultSetHoldability: Int = {
    checkClosed()
    ResultSet.HOLD_CURSORS_OVER_COMMIT
  }

  override def setPoolable(poolable: Boolean): Unit = {
    checkClosed()
  }

  override def isPoolable: Boolean = {
    checkClosed()
    false
  }

  override def closeOnCompletion(): Unit = {
    checkClosed()
  }

  override def isCloseOnCompletion: Boolean = {
    checkClosed()
    false
  }

  override def unwrap[T](iface: Class[T]): T = {
    checkClosed()
    if (iface != null && iface.isInstance(this)) iface.cast(this) else throw new SQLException("not a wrapper for " + iface)
  }

  override def isWrapperFor(iface: Class[?]): Boolean = {
    checkClosed()
    iface != null && iface.isInstance(this)
  }

  // the stored value of an IN parameter (the CallableStatement getters are not supported, there are no OUT parameters)
  private[jdbc] def storedParameter(parameterIndex: Int): Option[String] = {
    checkClosed()
    parameters
      .get(parameterIndex)
      .map(_.stripPrefix(TimestampLiteralPrefix))
      .map(
        v => if (v.length >= 2 && v.startsWith("'") && v.endsWith("'")) v.substring(1, v.length - 1).replace("''", "'") else v
      )
  }

  @deprecated("reads the bound IN parameter value; CallableStatement OUT parameters are not supported", "4.0.0")
  def getStringOption(parameterIndex: Int): Option[String] = storedParameter(parameterIndex)

  private[jdbc] def instantParameterOption(parameterIndex: Int): Option[Instant] = {
    storedParameter(parameterIndex).flatMap(
      v => Try(Instant.ofEpochMilli(DateTime.parse(v).getMillis)).toOption
    )
  }

  override def wasNull(): Boolean = {
    checkClosed()
    sqlFeatureNotSupported(OutParameterMessage)
  }

  override def getBoolean(parameterIndex: Int): Boolean = {
    checkClosed()
    sqlFeatureNotSupported(OutParameterMessage)
  }

  override def getByte(parameterIndex: Int): Byte = {
    checkClosed()
    sqlFeatureNotSupported(OutParameterMessage)
  }

  override def getShort(parameterIndex: Int): Short = {
    checkClosed()
    sqlFeatureNotSupported(OutParameterMessage)
  }

  override def getInt(parameterIndex: Int): Int = {
    checkClosed()
    sqlFeatureNotSupported(OutParameterMessage)
  }

  override def getLong(parameterIndex: Int): Long = {
    checkClosed()
    sqlFeatureNotSupported(OutParameterMessage)
  }

  override def getFloat(parameterIndex: Int): Float = {
    checkClosed()
    sqlFeatureNotSupported(OutParameterMessage)
  }

  override def getDouble(parameterIndex: Int): Double = {
    checkClosed()
    sqlFeatureNotSupported(OutParameterMessage)
  }

  override def getBigDecimal(parameterIndex: Int, scale: Int): java.math.BigDecimal = {
    checkClosed()
    sqlFeatureNotSupported(OutParameterMessage)
  }

  override def getBytes(parameterIndex: Int): Array[Byte] = {
    checkClosed()
    sqlFeatureNotSupported(OutParameterMessage)
  }

  override def getDate(parameterIndex: Int): Date = {
    checkClosed()
    sqlFeatureNotSupported(OutParameterMessage)
  }

  override def getTime(parameterIndex: Int): Time = {
    checkClosed()
    sqlFeatureNotSupported(OutParameterMessage)
  }

  override def getTimestamp(parameterIndex: Int): Timestamp = {
    checkClosed()
    sqlFeatureNotSupported(OutParameterMessage)
  }

  override def getObject(parameterIndex: Int): AnyRef = {
    checkClosed()
    sqlFeatureNotSupported(OutParameterMessage)
  }

  override def getBigDecimal(parameterIndex: Int): java.math.BigDecimal = {
    checkClosed()
    sqlFeatureNotSupported(OutParameterMessage)
  }

  override def getObject(parameterIndex: Int, map: util.Map[String, Class[?]]): AnyRef = {
    checkClosed()
    sqlFeatureNotSupported(OutParameterMessage)
  }

  override def getRef(parameterIndex: Int): Ref = {
    checkClosed()
    sqlFeatureNotSupported(OutParameterMessage)
  }

  override def getBlob(parameterIndex: Int): Blob = {
    checkClosed()
    sqlFeatureNotSupported(OutParameterMessage)
  }

  override def getClob(parameterIndex: Int): Clob = {
    checkClosed()
    sqlFeatureNotSupported(OutParameterMessage)
  }

  override def getArray(parameterIndex: Int): sql.Array = {
    checkClosed()
    sqlFeatureNotSupported(OutParameterMessage)
  }

  override def getDate(parameterIndex: Int, cal: Calendar): Date = {
    checkClosed()
    sqlFeatureNotSupported(OutParameterMessage)
  }

  override def getTime(parameterIndex: Int, cal: Calendar): Time = {
    checkClosed()
    sqlFeatureNotSupported(OutParameterMessage)
  }

  override def getTimestamp(parameterIndex: Int, cal: Calendar): Timestamp = {
    checkClosed()
    sqlFeatureNotSupported(OutParameterMessage)
  }

  override def getString(parameterIndex: Int): String = {
    checkClosed()
    sqlFeatureNotSupported(OutParameterMessage)
  }

  override def registerOutParameter(parameterIndex: Int, sqlType: Int, typeName: String): Unit = {
    checkClosed()
    sqlFeatureNotSupported(OutParameterMessage)
  }

  override def registerOutParameter(parameterName: String, sqlType: Int): Unit = {
    checkClosed()
    sqlFeatureNotSupported(OutParameterMessage)
  }

  override def registerOutParameter(parameterName: String, sqlType: Int, scale: Int): Unit = {
    checkClosed()
    sqlFeatureNotSupported(OutParameterMessage)
  }

  override def registerOutParameter(parameterName: String, sqlType: Int, typeName: String): Unit = {
    checkClosed()
    sqlFeatureNotSupported(OutParameterMessage)
  }

  override def registerOutParameter(parameterIndex: Int, sqlType: Int): Unit = {
    checkClosed()
    sqlFeatureNotSupported(OutParameterMessage)
  }

  override def registerOutParameter(parameterIndex: Int, sqlType: Int, scale: Int): Unit = {
    checkClosed()
    sqlFeatureNotSupported(OutParameterMessage)
  }

  override def getURL(parameterIndex: Int): URL = {
    checkClosed()
    sqlFeatureNotSupported(OutParameterMessage)
  }

  override def getString(parameterName: String): String = {
    checkClosed()
    sqlFeatureNotSupported(OutParameterMessage)
  }

  override def getBoolean(parameterName: String): Boolean = {
    checkClosed()
    sqlFeatureNotSupported(OutParameterMessage)
  }

  override def getByte(parameterName: String): Byte = {
    checkClosed()
    sqlFeatureNotSupported(OutParameterMessage)
  }

  override def getShort(parameterName: String): Short = {
    checkClosed()
    sqlFeatureNotSupported(OutParameterMessage)
  }

  override def getInt(parameterName: String): Int = {
    checkClosed()
    sqlFeatureNotSupported(OutParameterMessage)
  }

  override def getLong(parameterName: String): Long = {
    checkClosed()
    sqlFeatureNotSupported(OutParameterMessage)
  }

  override def getFloat(parameterName: String): Float = {
    checkClosed()
    sqlFeatureNotSupported(OutParameterMessage)
  }

  override def getDouble(parameterName: String): Double = {
    checkClosed()
    sqlFeatureNotSupported(OutParameterMessage)
  }

  override def getBytes(parameterName: String): Array[Byte] = {
    checkClosed()
    sqlFeatureNotSupported(OutParameterMessage)
  }

  override def getDate(parameterName: String): Date = {
    checkClosed()
    sqlFeatureNotSupported(OutParameterMessage)
  }

  override def getTime(parameterName: String): Time = {
    checkClosed()
    sqlFeatureNotSupported(OutParameterMessage)
  }

  override def getTimestamp(parameterName: String): Timestamp = {
    checkClosed()
    sqlFeatureNotSupported(OutParameterMessage)
  }

  override def getObject(parameterName: String): AnyRef = {
    checkClosed()
    sqlFeatureNotSupported(OutParameterMessage)
  }

  override def getBigDecimal(parameterName: String): java.math.BigDecimal = {
    checkClosed()
    sqlFeatureNotSupported(OutParameterMessage)
  }

  override def getObject(parameterName: String, map: util.Map[String, Class[?]]): AnyRef = {
    checkClosed()
    sqlFeatureNotSupported(OutParameterMessage)
  }

  override def getRef(parameterName: String): Ref = {
    checkClosed()
    sqlFeatureNotSupported(OutParameterMessage)
  }

  override def getBlob(parameterName: String): Blob = {
    checkClosed()
    sqlFeatureNotSupported(OutParameterMessage)
  }

  override def getClob(parameterName: String): Clob = {
    checkClosed()
    sqlFeatureNotSupported(OutParameterMessage)
  }

  override def getArray(parameterName: String): sql.Array = {
    checkClosed()
    sqlFeatureNotSupported(OutParameterMessage)
  }

  override def getDate(parameterName: String, cal: Calendar): Date = {
    checkClosed()
    sqlFeatureNotSupported(OutParameterMessage)
  }

  override def getTime(parameterName: String, cal: Calendar): Time = {
    checkClosed()
    sqlFeatureNotSupported(OutParameterMessage)
  }

  override def getTimestamp(parameterName: String, cal: Calendar): Timestamp = {
    checkClosed()
    sqlFeatureNotSupported(OutParameterMessage)
  }

  override def getURL(parameterName: String): URL = {
    checkClosed()
    sqlFeatureNotSupported(OutParameterMessage)
  }

  override def getRowId(parameterIndex: Int): RowId = {
    checkClosed()
    sqlFeatureNotSupported(OutParameterMessage)
  }

  override def getRowId(parameterName: String): RowId = {
    checkClosed()
    sqlFeatureNotSupported(OutParameterMessage)
  }

  override def setRowId(parameterName: String, x: RowId): Unit = {
    checkClosed()
    sqlFeatureNotSupported()
  }

  override def setNString(parameterName: String, value: String): Unit = {
    checkClosed()
    sqlFeatureNotSupported()
  }

  override def setNCharacterStream(parameterName: String, value: Reader, length: Long): Unit = {
    checkClosed()
    sqlFeatureNotSupported()
  }

  override def setNClob(parameterName: String, value: NClob): Unit = {
    checkClosed()
    sqlFeatureNotSupported()
  }

  override def setClob(parameterName: String, reader: Reader, length: Long): Unit = {
    checkClosed()
    sqlFeatureNotSupported()
  }

  override def setBlob(parameterName: String, inputStream: InputStream, length: Long): Unit = {
    checkClosed()
    sqlFeatureNotSupported()
  }

  override def setNClob(parameterName: String, reader: Reader, length: Long): Unit = {
    checkClosed()
    sqlFeatureNotSupported()
  }

  override def getNClob(parameterIndex: Int): NClob = {
    checkClosed()
    sqlFeatureNotSupported(OutParameterMessage)
  }

  override def getNClob(parameterName: String): NClob = {
    checkClosed()
    sqlFeatureNotSupported(OutParameterMessage)
  }

  override def setSQLXML(parameterName: String, xmlObject: SQLXML): Unit = {
    checkClosed()
    sqlFeatureNotSupported()
  }

  override def getSQLXML(parameterIndex: Int): SQLXML = {
    checkClosed()
    sqlFeatureNotSupported(OutParameterMessage)
  }

  override def getSQLXML(parameterName: String): SQLXML = {
    checkClosed()
    sqlFeatureNotSupported(OutParameterMessage)
  }

  override def getNString(parameterIndex: Int): String = {
    checkClosed()
    sqlFeatureNotSupported(OutParameterMessage)
  }

  override def getNString(parameterName: String): String = {
    checkClosed()
    sqlFeatureNotSupported(OutParameterMessage)
  }

  override def getNCharacterStream(parameterIndex: Int): Reader = {
    checkClosed()
    sqlFeatureNotSupported(OutParameterMessage)
  }

  override def getNCharacterStream(parameterName: String): Reader = {
    checkClosed()
    sqlFeatureNotSupported(OutParameterMessage)
  }

  override def getCharacterStream(parameterIndex: Int): Reader = {
    checkClosed()
    sqlFeatureNotSupported(OutParameterMessage)
  }

  override def getCharacterStream(parameterName: String): Reader = {
    checkClosed()
    sqlFeatureNotSupported(OutParameterMessage)
  }

  override def setBlob(parameterName: String, x: Blob): Unit = {
    checkClosed()
    sqlFeatureNotSupported()
  }

  override def setClob(parameterName: String, x: Clob): Unit = {
    checkClosed()
    sqlFeatureNotSupported()
  }

  override def setAsciiStream(parameterName: String, x: InputStream, length: Long): Unit = {
    checkClosed()
    sqlFeatureNotSupported()
  }

  override def setBinaryStream(parameterName: String, x: InputStream, length: Long): Unit = {
    checkClosed()
    sqlFeatureNotSupported()
  }

  override def setCharacterStream(parameterName: String, reader: Reader, length: Long): Unit = {
    checkClosed()
    sqlFeatureNotSupported()
  }

  override def setAsciiStream(parameterName: String, x: InputStream): Unit = {
    checkClosed()
    sqlFeatureNotSupported()
  }

  override def setBinaryStream(parameterName: String, x: InputStream): Unit = {
    checkClosed()
    sqlFeatureNotSupported()
  }

  override def setCharacterStream(parameterName: String, reader: Reader): Unit = {
    checkClosed()
    sqlFeatureNotSupported()
  }

  override def setNCharacterStream(parameterName: String, value: Reader): Unit = {
    checkClosed()
    sqlFeatureNotSupported()
  }

  override def setClob(parameterName: String, reader: Reader): Unit = {
    checkClosed()
    sqlFeatureNotSupported()
  }

  override def setBlob(parameterName: String, inputStream: InputStream): Unit = {
    checkClosed()
    sqlFeatureNotSupported()
  }

  override def setNClob(parameterName: String, reader: Reader): Unit = {
    checkClosed()
    sqlFeatureNotSupported()
  }

  override def getObject[T](parameterIndex: Int, `type`: Class[T]): T = {
    checkClosed()
    sqlFeatureNotSupported(OutParameterMessage)
  }

  override def getObject[T](parameterName: String, `type`: Class[T]): T = {
    checkClosed()
    sqlFeatureNotSupported(OutParameterMessage)
  }

  override def setURL(parameterName: String, `val`: URL): Unit = {
    checkClosed()
    sqlFeatureNotSupported()
  }

  override def setNull(parameterName: String, sqlType: Int): Unit = {
    checkClosed()
    sqlFeatureNotSupported()
  }

  override def setBoolean(parameterName: String, x: Boolean): Unit = {
    checkClosed()
    sqlFeatureNotSupported()
  }

  override def setByte(parameterName: String, x: Byte): Unit = {
    checkClosed()
    sqlFeatureNotSupported()
  }

  override def setShort(parameterName: String, x: Short): Unit = {
    checkClosed()
    sqlFeatureNotSupported()
  }

  override def setInt(parameterName: String, x: Int): Unit = {
    checkClosed()
    sqlFeatureNotSupported()
  }

  override def setLong(parameterName: String, x: Long): Unit = {
    checkClosed()
    sqlFeatureNotSupported()
  }

  override def setFloat(parameterName: String, x: Float): Unit = {
    checkClosed()
    sqlFeatureNotSupported()
  }

  override def setDouble(parameterName: String, x: Double): Unit = {
    checkClosed()
    sqlFeatureNotSupported()
  }

  override def setBigDecimal(parameterName: String, x: java.math.BigDecimal): Unit = {
    checkClosed()
    sqlFeatureNotSupported()
  }

  override def setString(parameterName: String, x: String): Unit = {
    checkClosed()
    sqlFeatureNotSupported()
  }

  override def setBytes(parameterName: String, x: Array[Byte]): Unit = {
    checkClosed()
    sqlFeatureNotSupported()
  }

  override def setDate(parameterName: String, x: Date): Unit = {
    checkClosed()
    sqlFeatureNotSupported()
  }

  override def setTime(parameterName: String, x: Time): Unit = {
    checkClosed()
    sqlFeatureNotSupported()
  }

  override def setTimestamp(parameterName: String, x: Timestamp): Unit = {
    checkClosed()
    sqlFeatureNotSupported()
  }

  override def setAsciiStream(parameterName: String, x: InputStream, length: Int): Unit = {
    checkClosed()
    sqlFeatureNotSupported()
  }

  override def setBinaryStream(parameterName: String, x: InputStream, length: Int): Unit = {
    checkClosed()
    sqlFeatureNotSupported()
  }

  override def setObject(parameterName: String, x: Any, targetSqlType: Int, scale: Int): Unit = {
    checkClosed()
    sqlFeatureNotSupported()
  }

  override def setObject(parameterName: String, x: Any, targetSqlType: Int): Unit = {
    checkClosed()
    sqlFeatureNotSupported()
  }

  override def setObject(parameterName: String, x: Any): Unit = {
    checkClosed()
    sqlFeatureNotSupported()
  }

  override def setCharacterStream(parameterName: String, reader: Reader, length: Int): Unit = {
    checkClosed()
    sqlFeatureNotSupported()
  }

  override def setDate(parameterName: String, x: Date, cal: Calendar): Unit = {
    checkClosed()
    sqlFeatureNotSupported()
  }

  override def setTime(parameterName: String, x: Time, cal: Calendar): Unit = {
    checkClosed()
    sqlFeatureNotSupported()
  }

  override def setTimestamp(parameterName: String, x: Timestamp, cal: Calendar): Unit = {
    checkClosed()
    sqlFeatureNotSupported()
  }

  override def setNull(parameterName: String, sqlType: Int, typeName: String): Unit = {
    checkClosed()
    sqlFeatureNotSupported()
  }

}
