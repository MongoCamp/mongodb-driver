package dev.mongocamp.driver.mongodb.jdbc

import dev.mongocamp.driver.mongodb.database.DatabaseProvider
import dev.mongocamp.driver.mongodb.jdbc.statement.MongoPreparedStatement
import dev.mongocamp.driver.mongodb.GenericObservable
import java.sql
import java.sql.Blob
import java.sql.CallableStatement
import java.sql.Clob
import java.sql.Connection
import java.sql.DatabaseMetaData
import java.sql.NClob
import java.sql.PreparedStatement
import java.sql.ResultSet
import java.sql.SQLException
import java.sql.SQLFeatureNotSupportedException
import java.sql.SQLWarning
import java.sql.SQLXML
import java.sql.Savepoint
import java.sql.Statement
import java.sql.Struct
import java.util
import java.util.concurrent.Executor
import java.util.Properties
import org.mongodb.scala.bson.collection.immutable.Document
import scala.jdk.CollectionConverters._
import scala.util.control.NonFatal

class MongoJdbcConnection(databaseProvider: DatabaseProvider) extends Connection with MongoJdbcCloseable {
  @volatile private var _isReadOnly = false

  /** The URL the connection was created with (without the `jdbc:` prefix), used by `DatabaseMetaData.getURL` after removing credentials. */
  @volatile private[jdbc] var sourceUrl: Option[String] = None

  /** Connection property `transactions=strict`: `setAutoCommit(false)` throws instead of adding a warning. */
  @volatile private[jdbc] var strictTransactions: Boolean = false

  private var firstWarning: Option[SQLWarning] = None

  /** The server's `buildInfo`, read once per connection by `DatabaseMetaData` (the server version does not change while connected). */
  @volatile private[jdbc] var serverBuildInfo: Option[org.mongodb.scala.bson.collection.immutable.Document] = None

  /** Milliseconds a `getColumns` analysis stays cached on this connection (connection property / URL option `columnCacheSeconds`, `0` = off is the default);
    * every write clears the cache.
    */
  @volatile private[jdbc] var columnCacheMillis: Long = 0L

  /** Counts the invalidations: an analysis that started before an invalidation must not be put into the cache. */
  private[jdbc] val columnCacheGeneration = new java.util.concurrent.atomic.AtomicLong(0L)

  private[jdbc] val columnCache =
    new java.util.concurrent.ConcurrentHashMap[String, (Long, List[dev.mongocamp.driver.mongodb.schema.SchemaAnalysisField])]()

  private[jdbc] def invalidateColumnCache(): Unit = {
    columnCache.synchronized {
      columnCacheGeneration.incrementAndGet()
      columnCache.clear()
    }
  }

  def getDatabaseProvider: DatabaseProvider = databaseProvider

  // the open streaming result sets (weak: an unreferenced result set does not stay in the registry), cancelled when the connection closes
  private val openStreams = java.util.Collections.newSetFromMap(new java.util.WeakHashMap[AnyRef, java.lang.Boolean]())

  private[jdbc] def registerStream(resultSet: AutoCloseable): Unit = openStreams.synchronized {
    openStreams.add(resultSet)
  }

  private def cancelStreams(): Unit = {
    val open = openStreams.synchronized {
      val snapshot = new java.util.ArrayList[AnyRef](openStreams)
      openStreams.clear()
      snapshot
    }
    import scala.jdk.CollectionConverters._
    open.asScala.foreach {
      case stream: AutoCloseable => scala.util.Try(stream.close())
      case _                     => ()
    }
  }

  override def createStatement(): Statement = {
    checkClosed()
    MongoPreparedStatement(this)
  }

  override def prepareStatement(sql: String): PreparedStatement = {
    checkClosed()
    new MongoPreparedStatement(this, sql)
  }

  override def prepareCall(sql: String): CallableStatement = {
    checkClosed()
    createMongoStatement(Some(sql))
  }

  override def nativeSQL(sql: String): String = {
    checkClosed()
    // todo: return debug string
    sql
  }

  override def setAutoCommit(autoCommit: Boolean): Unit = {
    checkClosed()
    if (!autoCommit) {
      if (strictTransactions) {
        throw new SQLFeatureNotSupportedException("Transactions are not supported, the connection is always in auto-commit mode")
      }
      addWarning(new SQLWarning("Transactions are not supported, statements are applied immediately (auto-commit stays on)"))
    }
  }

  override def getAutoCommit: Boolean = {
    checkClosed()
    true
  }

  override def commit(): Unit = {
    checkClosed()
  }

  override def rollback(): Unit = {
    checkClosed()
  }

  override def close(): Unit = {
    if (!isClosed) {
      markClosed()
      databaseProvider.closeForever()
    }
  }

  // the closed flag is set and the open streams are cancelled at once, the client is released by the caller
  private def markClosed(): Unit = {
    super.close()
    cancelStreams()
  }

  override def getMetaData: DatabaseMetaData = {
    checkClosed()
    new MongoDatabaseMetaData(this)
  }

  override def setReadOnly(readOnly: Boolean): Unit = {
    checkClosed()
    _isReadOnly = readOnly
  }

  override def isReadOnly: Boolean = _isReadOnly

  /** Throws `SQLException` with SQLState 25006 when the connection is read-only; called before every statement that is not a read. */
  def checkWritable(): Unit = {
    if (_isReadOnly) {
      throw new SQLException("connection is read-only", "25006")
    }
  }

  override def setCatalog(catalog: String): Unit = {
    checkClosed()
  }

  override def getCatalog: String = null

  override def setTransactionIsolation(level: Int): Unit = {
    sqlFeatureNotSupported()
  }

  override def getTransactionIsolation: Int = {
    checkClosed()
    Connection.TRANSACTION_NONE
  }

  private def addWarning(warning: SQLWarning): Unit = synchronized {
    // one warning until clearWarnings(), so the chain cannot grow without limit
    if (firstWarning.isEmpty) {
      firstWarning = Some(warning)
    }
  }

  override def getWarnings: SQLWarning = synchronized {
    checkClosed()
    firstWarning.orNull
  }

  override def clearWarnings(): Unit = synchronized {
    checkClosed()
    firstWarning = None
  }

  def createMongoStatement(sqlOption: Option[String] = None): MongoPreparedStatement =
    createMongoStatementWith(sqlOption, ResultSet.CONCUR_READ_ONLY, explicitConcurrency = false)

  /** `explicitConcurrency`: the concurrency was requested by the caller; an explicit CONCUR_READ_ONLY makes the result sets read-only, the default keeps them
    * updatable where the query allows it.
    */
  private[jdbc] def createMongoStatementWith(sqlOption: Option[String], resultSetConcurrency: Int, explicitConcurrency: Boolean): MongoPreparedStatement = {
    checkClosed()
    val stmt = statement.MongoPreparedStatement(this)
    stmt.requestedConcurrency = resultSetConcurrency
    stmt.explicitReadOnly = explicitConcurrency && resultSetConcurrency == ResultSet.CONCUR_READ_ONLY
    stmt.explicitUpdatable = explicitConcurrency && resultSetConcurrency == ResultSet.CONCUR_UPDATABLE
    sqlOption.foreach(stmt.setSql)
    stmt
  }

  override def createStatement(resultSetType: Int, resultSetConcurrency: Int): Statement = {
    checkClosed()
    createMongoStatementWith(None, resultSetConcurrency, explicitConcurrency = true)
  }

  override def prepareStatement(sql: String, resultSetType: Int, resultSetConcurrency: Int): PreparedStatement = {
    checkClosed()
    createMongoStatementWith(Some(sql), resultSetConcurrency, explicitConcurrency = true)
  }

  override def prepareCall(sql: String, resultSetType: Int, resultSetConcurrency: Int): CallableStatement = {
    checkClosed()
    createMongoStatementWith(Some(sql), resultSetConcurrency, explicitConcurrency = true)
  }

  override def getTypeMap: util.Map[String, Class[?]] = {
    checkClosed()
    null
  }

  override def setTypeMap(map: util.Map[String, Class[?]]): Unit = {
    checkClosed()
  }

  override def setHoldability(holdability: Int): Unit = {
    checkClosed()
  }

  override def getHoldability: Int = {
    checkClosed()
    ResultSet.HOLD_CURSORS_OVER_COMMIT
  }

  override def setSavepoint(): Savepoint = {
    checkClosed()
    throw new SQLFeatureNotSupportedException("Savepoints are not supported")
  }

  override def setSavepoint(name: String): Savepoint = {
    checkClosed()
    throw new SQLFeatureNotSupportedException("Savepoints are not supported")
  }

  override def rollback(savepoint: Savepoint): Unit = {
    checkClosed()
    throw new SQLFeatureNotSupportedException("Savepoints are not supported")
  }

  override def releaseSavepoint(savepoint: Savepoint): Unit = {
    checkClosed()
    throw new SQLFeatureNotSupportedException("Savepoints are not supported")
  }

  override def createStatement(resultSetType: Int, resultSetConcurrency: Int, resultSetHoldability: Int): Statement = {
    checkClosed()
    createMongoStatementWith(None, resultSetConcurrency, explicitConcurrency = true)
  }

  override def prepareStatement(sql: String, resultSetType: Int, resultSetConcurrency: Int, resultSetHoldability: Int): PreparedStatement = {
    checkClosed()
    createMongoStatementWith(Option(sql), resultSetConcurrency, explicitConcurrency = true)
  }

  override def prepareCall(sql: String, resultSetType: Int, resultSetConcurrency: Int, resultSetHoldability: Int): CallableStatement = {
    checkClosed()
    createMongoStatementWith(Some(sql), resultSetConcurrency, explicitConcurrency = true)
  }

  override def prepareStatement(sql: String, autoGeneratedKeys: Int): PreparedStatement = {
    checkClosed()
    createMongoStatement(Option(sql))
  }

  override def prepareStatement(sql: String, columnIndexes: Array[Int]): PreparedStatement = {
    checkClosed()
    createMongoStatement(Option(sql))
  }

  override def prepareStatement(sql: String, columnNames: Array[String]): PreparedStatement = {
    checkClosed()
    createMongoStatement(Option(sql))
  }

  override def createClob(): Clob = {
    throw sqlFeatureNotSupported()
  }

  override def createBlob(): Blob = {
    throw sqlFeatureNotSupported()
  }

  override def createNClob(): NClob = {
    throw sqlFeatureNotSupported()
  }

  override def createSQLXML(): SQLXML = {
    throw sqlFeatureNotSupported()
  }

  /** Pings the server (`ping` command), `timeout` seconds (`0` = default client wait); any failure or timeout returns `false`. */
  override def isValid(timeout: Int): Boolean = {
    if (timeout < 0) {
      throw new SQLException("timeout must not be negative")
    }
    if (isClosed) {
      false
    }
    else {
      try {
        val command = databaseProvider.runCommand(Document("ping" -> 1))
        val result  = if (timeout == 0) command.result() else command.result(timeout)
        result != null
      }
      catch {
        case _: InterruptedException =>
          Thread.currentThread().interrupt()
          false
        case _: Exception => false
      }
    }
  }

  private val extraClientInfo = new java.util.concurrent.ConcurrentHashMap[String, String]()

  private def isApplicationNameKey(name: String): Boolean =
    "ApplicationName".equalsIgnoreCase(name) || "appName".equalsIgnoreCase(name) || "name".equalsIgnoreCase(name)

  /** Sets the `ApplicationName` for the next client: the open client (and its streaming cursors) stays untouched and keeps the old name until it is recreated.
    * Other keys are only remembered for `getClientInfo`.
    */
  override def setClientInfo(name: String, value: String): Unit = {
    if (isClosed) {
      throw new java.sql.SQLClientInfoException("Connection is closed", java.util.Collections.emptyMap[String, java.sql.ClientInfoStatus]())
    }
    if (name == null) {
      throw new java.sql.SQLClientInfoException("name must not be null", java.util.Collections.emptyMap[String, java.sql.ClientInfoStatus]())
    }
    if (isApplicationNameKey(name)) {
      if (value != null) {
        validateApplicationName(name, value)
        databaseProvider.config.applicationName = value
      }
    }
    else if (value == null) {
      extraClientInfo.remove(name)
    }
    else {
      extraClientInfo.put(name, value)
    }
  }

  // the server accepts an application name of up to 128 bytes
  private def validateApplicationName(name: String, value: String): Unit =
    if (value.getBytes(java.nio.charset.StandardCharsets.UTF_8).length > 128) {
      throw new java.sql.SQLClientInfoException(
        "ApplicationName must not be longer than 128 bytes (UTF-8)",
        java.util.Collections.singletonMap(name, java.sql.ClientInfoStatus.REASON_VALUE_INVALID)
      )
    }

  override def setClientInfo(properties: Properties): Unit = {
    if (isClosed) {
      throw new java.sql.SQLClientInfoException("Connection is closed", java.util.Collections.emptyMap[String, java.sql.ClientInfoStatus]())
    }
    // the properties replace the whole set: keys that are not part of them are removed
    val keys = properties.stringPropertyNames().asScala
    // validate first, then change: an invalid value leaves the client info untouched
    keys
      .filter(isApplicationNameKey)
      .foreach(
        key =>
          Option(properties.getProperty(key)).foreach(
            value => validateApplicationName(key, value)
          )
      )
    // a missing ApplicationName is cleared, i.e. reset to the default
    if (!keys.exists(isApplicationNameKey)) {
      databaseProvider.config.applicationName = dev.mongocamp.driver.mongodb.database.MongoConfig.DefaultApplicationName
    }
    extraClientInfo
      .keySet()
      .removeIf(
        key => !keys.contains(key)
      )
    keys.foreach(
      key => setClientInfo(key, properties.getProperty(key))
    )
  }

  override def getClientInfo(name: String): String = {
    checkClosed()
    if (name == null) {
      null
    }
    else if (isApplicationNameKey(name)) {
      databaseProvider.config.applicationName
    }
    else {
      extraClientInfo.get(name)
    }
  }

  override def getClientInfo: Properties = {
    checkClosed()
    val properties = new Properties()
    properties.setProperty("ApplicationName", databaseProvider.config.applicationName)
    extraClientInfo.forEach(
      (k, v) => properties.setProperty(k, v)
    )
    properties
  }

  override def createArrayOf(typeName: String, elements: Array[AnyRef]): sql.Array = {
    throw sqlFeatureNotSupported()
  }

  override def createStruct(typeName: String, attributes: Array[AnyRef]): Struct = {
    throw sqlFeatureNotSupported()
  }

  override def setSchema(schema: String): Unit = {
    checkClosed()
    databaseProvider.setDefaultDatabaseName(schema)
  }

  override def getSchema: String = {
    checkClosed()
    databaseProvider.DefaultDatabaseName
  }

  override def abort(executor: Executor): Unit = {
    if (!isClosed) {
      if (executor == null) {
        throw new SQLException("executor must not be null")
      }
      // marked closed at once, the client is released on the executor
      markClosed()
      try {
        executor.execute(new Runnable {
          override def run(): Unit = databaseProvider.closeForever()
        })
      }
      catch {
        case NonFatal(e) =>
          // a later close() is a no-op, so the client is released here
          val error = new SQLException(s"the executor failed: ${e.getMessage}, the connection was closed by the calling thread", e)
          try databaseProvider.closeForever()
          catch { case NonFatal(closeError) => error.addSuppressed(closeError) }
          throw error
      }
    }
  }

  // stored only: the driver has no socket timeout to apply it to, the executor is not needed
  @volatile private var networkTimeout: Int = 0

  override def setNetworkTimeout(executor: Executor, milliseconds: Int): Unit = {
    checkClosed()
    if (executor == null) {
      throw new SQLException("executor must not be null")
    }
    if (milliseconds < 0) {
      throw new SQLException("milliseconds must not be negative: " + milliseconds)
    }
    networkTimeout = milliseconds
  }

  override def getNetworkTimeout: Int = {
    checkClosed()
    networkTimeout
  }

  override def unwrap[T](iface: Class[T]): T = {
    checkClosed()
    if (iface != null && iface.isInstance(this)) iface.cast(this) else throw new SQLException("not a wrapper for " + iface)
  }

  override def isWrapperFor(iface: Class[?]): Boolean = {
    checkClosed()
    iface != null && iface.isInstance(this)
  }

}
