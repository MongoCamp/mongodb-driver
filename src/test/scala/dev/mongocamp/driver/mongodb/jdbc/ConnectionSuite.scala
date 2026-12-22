package dev.mongocamp.driver.mongodb.jdbc

import dev.mongocamp.driver.mongodb._
import dev.mongocamp.driver.mongodb.database.DatabaseProvider
import dev.mongocamp.driver.mongodb.database.MongoConfig
import dev.mongocamp.driver.mongodb.jdbc.statement.MongoPreparedStatement
import dev.mongocamp.driver.mongodb.test.TestServer
import java.sql.Connection
import java.sql.SQLFeatureNotSupportedException
import java.sql.Savepoint
import java.util.concurrent.Executor
import java.util.Properties

class ConnectionSuite extends BaseJdbcSuite {

  test("new MongoJdbcDriver should return the database provider") {
    val driver        = new MongoJdbcDriver()
    val connectionUrl =
      TestServer.jdbcUrl
    val propertiesInfo = driver.getPropertyInfo(connectionUrl, new Properties())
    assertEquals(propertiesInfo.length, 7)
  }

  test("getDatabaseProvider should return the database provider") {
    assertEquals(connection.asInstanceOf[MongoJdbcConnection].getDatabaseProvider.collections().results().isEmpty, false)
  }

  test("createStatement should return a MongoPreparedStatement") {
    assert(connection.createStatement().isInstanceOf[MongoPreparedStatement])
    assert(connection.createStatement(0, 0).isInstanceOf[MongoPreparedStatement])
    assert(connection.createStatement(0, 0, 0).isInstanceOf[MongoPreparedStatement])
  }

  test("prepareStatement should return a MongoPreparedStatement") {
    assert(connection.prepareStatement("SELECT * FROM people").isInstanceOf[MongoPreparedStatement])
    assert(connection.prepareStatement("SELECT * FROM people", 0).isInstanceOf[MongoPreparedStatement])
    assert(connection.prepareStatement("SELECT * FROM people", 0, 0).isInstanceOf[MongoPreparedStatement])
    assert(connection.prepareStatement("SELECT * FROM people", 0, 0, 0).isInstanceOf[MongoPreparedStatement])
    assert(connection.prepareStatement("SELECT * FROM people", Array[Int]()).isInstanceOf[MongoPreparedStatement])
    assert(connection.prepareStatement("SELECT * FROM people", Array[String]()).isInstanceOf[MongoPreparedStatement])
  }

  test("prepareCall should return a MongoPreparedStatement") {
    assert(connection.prepareCall("SELECT * FROM people").isInstanceOf[MongoPreparedStatement])
    assert(connection.prepareCall("SELECT * FROM people", 0, 0).isInstanceOf[MongoPreparedStatement])
    assert(connection.prepareCall("SELECT * FROM people", 0, 0, 0).isInstanceOf[MongoPreparedStatement])
  }

  test("nativeSQL should return the same SQL string") {
    val sql = "SELECT * FROM people"
    assertEquals(connection.nativeSQL(sql), sql)
  }

  test("setAutoCommit should not throw an exception") {
    connection.setAutoCommit(true)
  }

  test("getAutoCommit should return true") {
    assert(connection.getAutoCommit)
  }

  test("commit should not throw an exception") {
    connection.commit()
  }

  test("rollback should not throw an exception") {
    connection.rollback()
  }

  test("setAutoCommit(false) is accepted by default, keeps autoCommit true and adds a SQLWarning") {
    val c = new MongoJdbcDriver().connect(TestServer.jdbcUrl, new Properties())
    try {
      c.setAutoCommit(false)
      assert(c.getAutoCommit)
      assert(c.getWarnings != null)
      assert(c.getWarnings.getMessage.contains("Transactions are not supported"))
      c.setAutoCommit(false)
      assertEquals(c.getWarnings.getNextWarning, null)
      c.clearWarnings()
      assertEquals(c.getWarnings, null)
    }
    finally c.close()
  }

  test("setAutoCommit(false) throws SQLFeatureNotSupportedException with transactions=strict") {
    val properties = new Properties()
    properties.setProperty("transactions", "STRICT")
    val c = new MongoJdbcDriver().connect(TestServer.jdbcUrl, properties)
    try {
      intercept[SQLFeatureNotSupportedException](c.setAutoCommit(false))
      assert(c.getAutoCommit)
      assertEquals(c.getWarnings, null)
      c.setAutoCommit(true)
      c.commit()
      c.rollback()
    }
    finally c.close()
  }

  test("transactions=strict as URL option throws on setAutoCommit(false)") {
    val c = new MongoJdbcDriver().connect(TestServer.jdbcUrl + "&transactions=strict", new Properties())
    try intercept[SQLFeatureNotSupportedException](c.setAutoCommit(false))
    finally c.close()
  }

  test("the transactions URL option beats the property, a blank URL value does not") {
    val properties = new Properties()
    properties.setProperty("transactions", "lenient")
    val strict = new MongoJdbcDriver().connect(TestServer.jdbcUrl + "&transactions=strict", properties)
    try intercept[SQLFeatureNotSupportedException](strict.setAutoCommit(false))
    finally strict.close()
    properties.setProperty("transactions", "strict")
    val blank = new MongoJdbcDriver().connect(TestServer.jdbcUrl + "&transactions=", properties)
    try intercept[SQLFeatureNotSupportedException](blank.setAutoCommit(false))
    finally blank.close()
  }

  test("an invalid transactions URL value fails to connect") {
    intercept[java.sql.SQLException](new MongoJdbcDriver().connect(TestServer.jdbcUrl + "&transactions=bogus", new Properties()))
  }

  test("parseTransactions trims and ignores case, removeQueryOption keeps the other options") {
    assertEquals(MongoJdbcDriver.parseTransactions(Some(" Lenient ")), false)
    assertEquals(MongoJdbcDriver.parseTransactions(Some(" STRICT ")), true)
    assertEquals(MongoJdbcDriver.parseTransactions(None), false)
    assertEquals(MongoJdbcDriver.removeQueryOption("mongodb://h/db?transactions=strict", "transactions"), "mongodb://h/db")
    assertEquals(MongoJdbcDriver.removeQueryOption("mongodb://h/db?transactions=strict&a=1&b=2", "transactions"), "mongodb://h/db?a=1&b=2")
    assertEquals(MongoJdbcDriver.removeQueryOption("mongodb://h/db?a=1&Transactions=strict&b=2", "transactions"), "mongodb://h/db?a=1&b=2")
    assertEquals(MongoJdbcDriver.removeQueryOption("mongodb://h/db?a=1&transactions=", "transactions"), "mongodb://h/db?a=1")
    assertEquals(MongoJdbcDriver.removeQueryOption("mongodb://h/db", "transactions"), "mongodb://h/db")
  }

  test("only a user or only a password in the properties fails to connect instead of connecting without credentials") {
    val url = "jdbc:mongodb://localhost:27017/db"
    List("user", "password").foreach {
      key =>
        val properties = new Properties()
        properties.setProperty(key, "x")
        val e = intercept[java.sql.SQLException](new MongoJdbcDriver().connect(url, properties))
        assert(e.getMessage.contains("together"), e.getMessage)
    }
  }

  test("the credentials in a URL are masked up to the last @ before the query, also when the password contains a slash") {
    assertEquals(MongoJdbcDriver.maskCredentials("jdbc:mongodb://u:pa/ss@host:27017/db?a=1"), "jdbc:mongodb://host:27017/db?a=1")
    assertEquals(MongoJdbcDriver.maskCredentials("mongodb://u:p@a@host/db"), "mongodb://host/db")
    assertEquals(MongoJdbcDriver.maskCredentials("mongodb://host/db?authSource=a@b"), "mongodb://host/db?authSource=a@b")
    assertEquals(MongoJdbcDriver.maskCredentials("mongodb://host"), "mongodb://host")
  }

  test("the columnCacheSeconds option is read from the property and the URL, the URL wins, invalid values fail") {
    assertEquals(MongoJdbcDriver.parseColumnCacheSeconds(None), 0L)
    assertEquals(MongoJdbcDriver.parseColumnCacheSeconds(Some(" 30 ")), 30000L)
    intercept[java.sql.SQLException](MongoJdbcDriver.parseColumnCacheSeconds(Some("-1")))
    intercept[java.sql.SQLException](MongoJdbcDriver.parseColumnCacheSeconds(Some("abc")))
    val off = new MongoJdbcDriver().connect(TestServer.jdbcUrl, new Properties()).asInstanceOf[MongoJdbcConnection]
    try assertEquals(off.columnCacheMillis, 0L)
    finally off.close()
    val properties = new Properties()
    properties.setProperty("columnCacheSeconds", "5")
    val fromProperty = new MongoJdbcDriver().connect(TestServer.jdbcUrl, properties).asInstanceOf[MongoJdbcConnection]
    try assertEquals(fromProperty.columnCacheMillis, 5000L)
    finally fromProperty.close()
    val fromUrl = new MongoJdbcDriver().connect(TestServer.jdbcUrl + "&columnCacheSeconds=7", properties).asInstanceOf[MongoJdbcConnection]
    try assertEquals(fromUrl.columnCacheMillis, 7000L)
    finally fromUrl.close()
  }

  test("an invalid transactions value fails to connect") {
    val properties = new Properties()
    properties.setProperty("transactions", "bogus")
    val e = intercept[java.sql.SQLException](new MongoJdbcDriver().connect(TestServer.jdbcUrl, properties))
    assert(e.getMessage.contains("lenient") && e.getMessage.contains("strict"))
  }

  test("setAutoCommit(true), commit and rollback should not throw") {
    connection.setAutoCommit(true)
    connection.commit()
    connection.rollback()
    assert(connection.getAutoCommit)
  }

  test("savepoints should throw SQLFeatureNotSupportedException") {
    val dummySavepoint: Savepoint = new Savepoint {
      override def getSavepointId: Int = 1

      override def getSavepointName: String = "dummy"
    }
    intercept[SQLFeatureNotSupportedException](connection.setSavepoint())
    intercept[SQLFeatureNotSupportedException](connection.setSavepoint("x"))
    intercept[SQLFeatureNotSupportedException](connection.rollback(dummySavepoint))
    intercept[SQLFeatureNotSupportedException](connection.releaseSavepoint(dummySavepoint))
  }

  test("getMetaData should return MongoDatabaseMetaData") {
    assert(connection.getMetaData.isInstanceOf[MongoDatabaseMetaData])
  }

  test("setReadOnly should set the connection to read-only") {
    connection.setReadOnly(true)
    assert(connection.isReadOnly)
  }

  test("setCatalog should not throw an exception") {
    connection.setCatalog("testCatalog")
  }

  test("getCatalog should return null") {
    assertEquals(connection.getCatalog, null)
  }

  test("intercept not implemented sql features") {
    intercept[SQLFeatureNotSupportedException](connection.setTransactionIsolation(Connection.TRANSACTION_READ_COMMITTED))
    intercept[SQLFeatureNotSupportedException](connection.createNClob())
    intercept[SQLFeatureNotSupportedException](connection.createBlob())
    intercept[SQLFeatureNotSupportedException](connection.createClob())
    intercept[SQLFeatureNotSupportedException](connection.createSQLXML())
    intercept[SQLFeatureNotSupportedException](connection.createStruct("", null))
    intercept[SQLFeatureNotSupportedException](connection.createArrayOf("typeName: String", null))
  }

  test("getTransactionIsolation should return TRANSACTION_NONE") {
    assertEquals(connection.getTransactionIsolation, Connection.TRANSACTION_NONE)
  }

  test("getWarnings should return null") {
    assertEquals(connection.getWarnings, null)
  }

  test("clearWarnings should not throw an exception") {
    connection.clearWarnings()
  }

  test("getTypeMap should return null") {
    assertEquals(connection.getTypeMap, null)
  }

  test("setTypeMap should not throw an exception") {
    connection.setTypeMap(new java.util.HashMap[String, Class[?]]())
  }

  test("setHoldability should not throw an exception") {
    connection.setHoldability(java.sql.ResultSet.HOLD_CURSORS_OVER_COMMIT)
  }

  test("getHoldability should return HOLD_CURSORS_OVER_COMMIT") {
    assertEquals(connection.getHoldability, java.sql.ResultSet.HOLD_CURSORS_OVER_COMMIT)
  }

  test("isValid should return true") {
    assert(connection.isValid(0))
  }

  test("setClientInfo with name and value should not throw an exception") {
    connection.setClientInfo("ApplicationName", "testApp")
  }

  test("setClientInfo with properties should not throw an exception") {
    val properties = new Properties()
    properties.setProperty("ApplicationName", "testApp")
    connection.setClientInfo(properties)
  }

  test("getClientInfo with name should return the application name") {
    connection.setClientInfo("ApplicationName", "testApp")
    assertEquals(connection.getClientInfo("ApplicationName"), "testApp")
  }

  test("getClientInfo should return properties with application name") {
    connection.setClientInfo("ApplicationName", "testApp")
    val properties = connection.getClientInfo
    assertEquals(properties.getProperty("ApplicationName"), "testApp")
  }

  test("getSchema should return the default database name") {
    assertEquals(connection.getSchema, "mongocamp-unit-test")
  }

  test("setSchema should not throw an exception") {
    connection.setSchema("testSchema")
  }

  test("setSchema should switch the database of an already used dao") {
    // own connection (and provider): the shared connection must keep its schema
    val own =
      DriverManager.getConnection("jdbc:mongodb://localhost:27017/mongocamp-unit-test?serverSelectionTimeoutMS=5000&connectTimeoutMS=10000", new Properties())
    try {
      val dao = own.asInstanceOf[MongoJdbcConnection].getDatabaseProvider.dao("jdbc-schema-collection")
      assertEquals(dao.collection.namespace.getDatabaseName, "mongocamp-unit-test")
      own.setSchema("jdbc-schema-other")
      assertEquals(dao.collection.namespace.getDatabaseName, "jdbc-schema-other")
      own.setSchema("mongocamp-unit-test")
      assertEquals(dao.collection.namespace.getDatabaseName, "mongocamp-unit-test")
    }
    finally own.close()
  }

  test("getNetworkTimeout should return 0 by default") {
    assertEquals(connection.getNetworkTimeout, 0)
  }

  test("setNetworkTimeout rejects a null executor and a negative timeout") {
    intercept[java.sql.SQLException](connection.setNetworkTimeout(null.asInstanceOf[Executor], 0))
    intercept[java.sql.SQLException](connection.setNetworkTimeout(((r: Runnable) => r.run()): Executor, -1))
  }

  test("unwrap should return the connection") {
    assert(connection.unwrap(classOf[Connection]) eq connection)
  }

  test("isWrapperFor should return true for the connection interface") {
    assert(connection.isWrapperFor(classOf[Connection]))
  }

  test("close should close the connection") {
    connection.close()
    assertEquals(connection.isClosed, true)
  }

  test("closing a connection twice is a no-op") {
    val c = new MongoJdbcDriver().connect(TestServer.jdbcUrl, new Properties())
    c.close()
    c.close()
    assert(c.isClosed)
  }

  test("closing a connection twice releases the client only once") {
    val releases = new java.util.concurrent.atomic.AtomicInteger(0)
    val provider = new DatabaseProvider(MongoConfig.fromPath("unit.test.mongo")) {
      override def closeClient(): Unit = {
        releases.incrementAndGet()
        super.closeClient()
      }
    }
    val c = new MongoJdbcConnection(provider)
    c.createStatement().executeQuery("select * from people limit 1").close()
    c.close()
    assertEquals(releases.get(), 1, "closing the connection must release the client")
    c.close()
    assertEquals(releases.get(), 1, "a second close must not release the client again")
  }

  private def countingProvider(created: java.util.concurrent.atomic.AtomicInteger): DatabaseProvider =
    new DatabaseProvider(MongoConfig.fromPath("unit.test.mongo")) {
      override protected def createClient(): org.mongodb.scala.MongoClient = {
        created.incrementAndGet()
        super.createClient()
      }
    }

  test("a closed connection rejects every createStatement and prepareStatement overload and creates no new client") {
    val created = new java.util.concurrent.atomic.AtomicInteger(0)
    val c       = new MongoJdbcConnection(countingProvider(created))
    c.createStatement().executeQuery("select * from people limit 1").close()
    assertEquals(created.get(), 1)
    c.close()
    assert(c.isClosed)
    val sql = "SELECT * FROM people"
    intercept[java.sql.SQLException](c.createStatement())
    intercept[java.sql.SQLException](c.createStatement(0, 0))
    intercept[java.sql.SQLException](c.createStatement(0, 0, 0))
    intercept[java.sql.SQLException](c.prepareStatement(sql))
    intercept[java.sql.SQLException](c.prepareStatement(sql, 0))
    intercept[java.sql.SQLException](c.prepareStatement(sql, 0, 0))
    intercept[java.sql.SQLException](c.prepareStatement(sql, 0, 0, 0))
    intercept[java.sql.SQLException](c.prepareStatement(sql, Array[Int]()))
    intercept[java.sql.SQLException](c.prepareStatement(sql, Array[String]()))
    assertEquals(created.get(), 1, "no new MongoClient may be created after close")
    assert(c.getDatabaseProvider.isClosed, "the provider client must stay closed")
  }

  test("a statement created before close throws SQLException afterwards and creates no new client") {
    val created   = new java.util.concurrent.atomic.AtomicInteger(0)
    val c         = new MongoJdbcConnection(countingProvider(created))
    val statement = c.createStatement()
    val prepared  = c.prepareStatement("SELECT * FROM people")
    statement.executeQuery("select * from people limit 1").close()
    c.close()
    intercept[java.sql.SQLException](statement.executeQuery("select * from people limit 1"))
    intercept[java.sql.SQLException](statement.execute("select * from people limit 1"))
    intercept[java.sql.SQLException](prepared.executeQuery())
    intercept[java.sql.SQLException](prepared.execute())
    assertEquals(created.get(), 1, "no new MongoClient may be created after close")
    assert(c.getDatabaseProvider.isClosed)
  }

  test("a closed connection rejects getMetaData and metadata created before close creates no new client") {
    val created = new java.util.concurrent.atomic.AtomicInteger(0)
    val c       = new MongoJdbcConnection(countingProvider(created))
    val meta    = c.getMetaData
    c.createStatement().executeQuery("select * from people limit 1").close()
    c.close()
    intercept[java.sql.SQLException](c.getMetaData)
    intercept[java.sql.SQLException](meta.getTables(null, null, "%", null))
    intercept[java.sql.SQLException](meta.getColumns(null, null, "%", "%"))
    intercept[java.sql.SQLException](meta.getSchemas(null, "%"))
    intercept[java.sql.SQLException](meta.getPrimaryKeys(null, "mongocamp-unit-test", "people"))
    intercept[java.sql.SQLException](meta.getIndexInfo(null, null, "people", false, false))
    intercept[java.sql.SQLException](meta.getDatabaseProductVersion)
    assertEquals(created.get(), 1, "no new MongoClient may be created after close")
  }

  test("a result set obtained before close cannot write or refresh after the connection is closed") {
    val created = new java.util.concurrent.atomic.AtomicInteger(0)
    val c       = new MongoJdbcConnection(countingProvider(created))
    val rs      = c.createStatement().executeQuery("select * from people limit 1")
    assert(rs.next())
    c.close()
    intercept[java.sql.SQLException](rs.insertRow())
    intercept[java.sql.SQLException](rs.updateRow())
    intercept[java.sql.SQLException](rs.deleteRow())
    intercept[java.sql.SQLException](rs.refreshRow())
    assertEquals(created.get(), 1, "no new MongoClient may be created after close")
  }

  test("a statement of a closed connection reports isClosed") {
    val c         = new MongoJdbcConnection(countingProvider(new java.util.concurrent.atomic.AtomicInteger(0)))
    val statement = c.createStatement()
    assert(!statement.isClosed)
    c.close()
    assert(statement.isClosed)
  }

  test("closing a statement twice is a no-op") {
    val c = new MongoJdbcDriver().connect(TestServer.jdbcUrl, new Properties())
    try {
      val statement = c.createStatement()
      statement.close()
      statement.close()
      assert(statement.isClosed)
    }
    finally c.close()
  }

  test("using a closed statement still throws SQLException") {
    val c = new MongoJdbcDriver().connect(TestServer.jdbcUrl, new Properties())
    try {
      val statement = c.createStatement()
      statement.close()
      intercept[java.sql.SQLException](statement.executeQuery("select 1"))
    }
    finally c.close()
  }

  private def withConfig[T](url: String, props: Properties = new Properties())(f: dev.mongocamp.driver.mongodb.database.MongoConfig => T): T = {
    val c = new MongoJdbcDriver().connect(url, props)
    try f(c.asInstanceOf[MongoJdbcConnection].getDatabaseProvider.config)
    finally c.close()
  }

  private def settingsOf(url: String, props: Properties = new Properties()) = withConfig(url, props)(_.clientSettings)

  private def credProps(user: String, password: Option[String], authDb: Option[String] = None): Properties = {
    val props = new Properties()
    props.setProperty(MongodbJdbcDriverPropertyInfoHelper.AuthUser, user)
    password.foreach(props.setProperty(MongodbJdbcDriverPropertyInfoHelper.AuthPassword, _))
    authDb.foreach(props.setProperty(MongodbJdbcDriverPropertyInfoHelper.AuthDatabase, _))
    props
  }

  test("ApplicationName property and default application name are kept") {
    val props = new Properties()
    props.setProperty(MongodbJdbcDriverPropertyInfoHelper.ApplicationName, "my-app")
    assertEquals(settingsOf("jdbc:mongodb://localhost:27017/db", props).getApplicationName, "my-app")
    assertEquals(settingsOf("jdbc:mongodb://localhost:27017/db").getApplicationName, "mongocampdb-app")
    assertEquals(settingsOf("jdbc:mongodb://localhost:27017/db?appName=urlApp", props).getApplicationName, "urlApp")
  }

  test("URL authSource applies to credentials from properties, then authDatabase property, then admin") {
    assertEquals(settingsOf("jdbc:mongodb://localhost/db?authSource=authdb", credProps("u", Some("p"), Some("propdb"))).getCredential.getSource, "authdb")
    assertEquals(settingsOf("jdbc:mongodb://localhost/db?AUTHSOURCE=authdb", credProps("u", Some("p"))).getCredential.getSource, "authdb")
    assertEquals(settingsOf("jdbc:mongodb://localhost/db", credProps("u", Some("p"), Some("propdb"))).getCredential.getSource, "propdb")
    assertEquals(settingsOf("jdbc:mongodb://localhost/db", credProps("u", Some("p"))).getCredential.getSource, "admin")
  }

  test("user property without password is rejected") {
    intercept[java.sql.SQLException](settingsOf("jdbc:mongodb://localhost/db", credProps("u", None)))
  }

  test("pool defaults are kept unless URL overrides them") {
    val defaults = settingsOf("jdbc:mongodb://localhost/db").getConnectionPoolSettings
    assertEquals(defaults.getMaxSize, 50)
    assertEquals(defaults.getMinSize, 0)
    assertEquals(defaults.getMaxConnectionIdleTime(java.util.concurrent.TimeUnit.SECONDS), 60L)
    assertEquals(settingsOf("jdbc:mongodb://localhost/db?maxPoolSize=7").getConnectionPoolSettings.getMaxSize, 7)
  }

  test("user name from URL credentials is exposed in the config") {
    assertEquals(withConfig("jdbc:mongodb://u:p@localhost/db")(_.userName), Some("u"))
  }

  test("connect applies tls, authSource, replicaSet and credentials from URL") {
    val s = settingsOf("jdbc:mongodb://u:p%40ss@localhost:27017/db?tls=true&authSource=authdb&replicaSet=rs0")
    assert(s.getSslSettings.isEnabled)
    assertEquals(s.getCredential.getSource, "authdb")
    assertEquals(s.getCredential.getUserName, "u")
    assertEquals(new String(s.getCredential.getPassword), "p@ss")
    assertEquals(s.getClusterSettings.getRequiredReplicaSetName, "rs0")
  }

  test("properties user/password are used when URL has no credentials") {
    val props = new Properties()
    props.setProperty(MongodbJdbcDriverPropertyInfoHelper.AuthUser, "propUser")
    props.setProperty(MongodbJdbcDriverPropertyInfoHelper.AuthPassword, "propPw")
    val s = settingsOf("jdbc:mongodb://localhost:27017/db", props)
    assertEquals(s.getCredential.getUserName, "propUser")
    assertEquals(new String(s.getCredential.getPassword), "propPw")
  }

  test("URL credentials take precedence over properties") {
    val props = new Properties()
    props.setProperty(MongodbJdbcDriverPropertyInfoHelper.AuthUser, "propUser")
    props.setProperty(MongodbJdbcDriverPropertyInfoHelper.AuthPassword, "propPw")
    assertEquals(settingsOf("jdbc:mongodb://u:p@localhost:27017/db", props).getCredential.getUserName, "u")
  }

  test("connection without tls option stays plain") {
    val s = settingsOf("jdbc:mongodb://localhost:27017/db")
    assert(!s.getSslSettings.isEnabled)
    assertEquals(s.getCredential, null)
  }

  test("URL timeouts are applied") {
    val s = settingsOf("jdbc:mongodb://localhost:27017/db?serverSelectionTimeoutMS=1234&retryWrites=false")
    assertEquals(s.getClusterSettings.getServerSelectionTimeout(java.util.concurrent.TimeUnit.MILLISECONDS), 1234L)
    assertEquals(s.getRetryWrites, false)
  }

  test("mongodb+srv URL is accepted") {
    val d = new MongoJdbcDriver()
    assert(d.acceptsURL("jdbc:mongodb+srv://cluster.example.com/db"))
    assert(d.acceptsURL("mongodb+srv://cluster.example.com/db"))
  }

  private def ownConnection(): Connection = java.sql.DriverManager.getConnection(TestServer.jdbcUrl, new Properties())

  test("setClientInfo ApplicationName should apply to the effective client settings") {
    val own = ownConnection()
    try {
      own.setClientInfo("ApplicationName", "regressionNewName")
      val provider = own.asInstanceOf[MongoJdbcConnection].getDatabaseProvider
      assertEquals(provider.config.clientSettings.getApplicationName, "regressionNewName")
    }
    finally own.close()
  }

  test("setClientInfo ApplicationName should keep an open streaming ResultSet usable") {
    val own = ownConnection()
    try {
      val total = {
        val rs = own.createStatement().executeQuery("SELECT COUNT(*) AS c FROM people")
        rs.next()
        rs.getLong(1)
      }
      val statement = own.createStatement()
      statement.setFetchSize(2)
      val rs = statement.executeQuery("SELECT * FROM people")
      assert(rs.next())
      assert(rs.next())
      own.setClientInfo("ApplicationName", "regressionStreaming")
      var count = 2L
      while (rs.next()) count += 1
      assertEquals(count, total)
    }
    finally own.close()
  }

  test("getClientInfo should not expose credentials") {
    val own        = ownConnection()
    val properties =
      try own.getClientInfo
      finally own.close()
    assert(!properties.containsKey("password"))
    assert(!properties.containsKey("userName"))
    assert(!properties.containsKey("customClientSettings"))
    assert(properties.containsKey("ApplicationName"))
  }

  test("getClientInfo on a closed connection should throw a SQLException") {
    val own = ownConnection()
    own.close()
    intercept[java.sql.SQLException](own.getClientInfo)
  }

  test("getClientInfo with a null name returns null") {
    val own = ownConnection()
    try assertEquals(own.getClientInfo(null), null)
    finally own.close()
  }

  test("setClientInfo with properties replaces the whole set") {
    val own = ownConnection()
    try {
      own.setClientInfo("custom1", "a")
      val properties = new Properties()
      properties.setProperty("custom2", "b")
      own.setClientInfo(properties)
      assertEquals(own.getClientInfo("custom1"), null)
      assertEquals(own.getClientInfo("custom2"), "b")
    }
    finally own.close()
  }

  test("setClientInfo with an ApplicationName longer than 128 bytes throws a SQLClientInfoException") {
    val own = ownConnection()
    try intercept[java.sql.SQLClientInfoException](own.setClientInfo("ApplicationName", "x" * 129))
    finally own.close()
  }

  test("setClientInfo with properties validates before it changes anything") {
    val conn = ownConnection()
    try {
      conn.setClientInfo("custom1", "a")
      val properties = new java.util.Properties()
      properties.setProperty("ApplicationName", "x" * 129)
      properties.setProperty("custom2", "b")
      intercept[java.sql.SQLClientInfoException](conn.setClientInfo(properties))
      assertEquals(conn.getClientInfo("custom1"), "a")
      assertEquals(conn.getClientInfo("custom2"), null)
    }
    finally conn.close()
  }

  test("setClientInfo with properties without an ApplicationName resets it to the default") {
    val conn = ownConnection()
    try {
      conn.setClientInfo("ApplicationName", "someApp")
      conn.setClientInfo(new java.util.Properties())
      assertEquals(conn.getClientInfo("ApplicationName"), MongoConfig.DefaultApplicationName)
    }
    finally conn.close()
  }

  private val readOnlyCollection = "jdbc_readonly_connection"

  private def withReadOnlyConnection(test: Connection => Unit): Unit = {
    val c   = new MongoJdbcDriver().connect(TestServer.jdbcUrl, new Properties())
    val dao = c.asInstanceOf[MongoJdbcConnection].getDatabaseProvider.dao(readOnlyCollection)
    dao.deleteMany(org.mongodb.scala.bson.collection.immutable.Document()).result()
    dao.insertOne(org.mongodb.scala.bson.collection.immutable.Document("_id" -> 1, "name" -> "a")).result()
    try {
      c.setReadOnly(true)
      test(c)
    }
    finally {
      dao.deleteMany(org.mongodb.scala.bson.collection.immutable.Document()).result()
      c.close()
    }
  }

  private def assertReadOnlyRejected(body: => Any): Unit = {
    val e = intercept[java.sql.SQLException](body)
    assertEquals(e.getSQLState, "25006")
  }

  private def storedNames(c: Connection): List[String] = {
    val resultSet = c.createStatement().executeQuery(s"select _id, name from $readOnlyCollection order by _id")
    val names     = scala.collection.mutable.ListBuffer[String]()
    while (resultSet.next()) names += resultSet.getString("name")
    names.toList
  }

  private def tableNames(c: Connection): List[String] = {
    val resultSet = c.createStatement().executeQuery("show tables")
    val names     = scala.collection.mutable.ListBuffer[String]()
    while (resultSet.next()) names += resultSet.getString(1)
    names.toList
  }

  private def updatableResultSet(c: Connection): java.sql.ResultSet = {
    val statement = c.createStatement(java.sql.ResultSet.TYPE_FORWARD_ONLY, java.sql.ResultSet.CONCUR_UPDATABLE)
    val resultSet = statement.executeQuery(s"select _id, name from $readOnlyCollection where _id = 1")
    assert(resultSet.next())
    resultSet
  }

  test("read-only connection rejects INSERT") {
    withReadOnlyConnection {
      c =>
        assertReadOnlyRejected(c.createStatement().executeUpdate(s"insert into $readOnlyCollection (_id, name) values (2, 'b')"))
        assertEquals(storedNames(c), List("a"))
    }
  }

  test("read-only connection rejects UPDATE") {
    withReadOnlyConnection {
      c =>
        assertReadOnlyRejected(c.createStatement().executeUpdate(s"update $readOnlyCollection set name = 'z' where _id = 1"))
        assertEquals(storedNames(c), List("a"))
    }
  }

  test("read-only connection rejects DELETE") {
    withReadOnlyConnection {
      c =>
        assertReadOnlyRejected(c.createStatement().executeUpdate(s"delete from $readOnlyCollection where _id = 1"))
        assertEquals(storedNames(c), List("a"))
    }
  }

  test("read-only connection rejects CREATE TABLE") {
    withReadOnlyConnection {
      c =>
        assertReadOnlyRejected(c.createStatement().executeUpdate("create table jdbc_readonly_created (id int)"))
        assert(!tableNames(c).contains("jdbc_readonly_created"))
    }
  }

  test("read-only connection rejects DROP TABLE") {
    withReadOnlyConnection {
      c =>
        assertReadOnlyRejected(c.createStatement().executeUpdate(s"drop table $readOnlyCollection"))
        assertEquals(storedNames(c), List("a"))
        assert(tableNames(c).contains(readOnlyCollection))
    }
  }

  test("read-only connection rejects executeBatch with an INSERT with a BatchUpdateException") {
    withReadOnlyConnection {
      c =>
        val statement = c.prepareStatement(s"insert into $readOnlyCollection (_id, name) values (?, ?)")
        statement.setInt(1, 5)
        statement.setString(2, "e")
        statement.addBatch()
        val e = intercept[java.sql.BatchUpdateException](statement.executeBatch())
        assertEquals(e.getSQLState, "25006")
        assertEquals(e.getUpdateCounts.length, 0)
        assertEquals(storedNames(c), List("a"))
    }
  }

  test("read-only connection rejects update* on an updatable result set") {
    withReadOnlyConnection {
      c =>
        val resultSet = updatableResultSet(c)
        assertReadOnlyRejected(resultSet.updateString("name", "b"))
        assertEquals(storedNames(c), List("a"))
    }
  }

  test("read-only connection rejects updateRow after update* was called while writable") {
    withReadOnlyConnection {
      c =>
        c.setReadOnly(false)
        val resultSet = updatableResultSet(c)
        resultSet.updateString("name", "b")
        c.setReadOnly(true)
        assertReadOnlyRejected(resultSet.updateRow())
        assertEquals(storedNames(c), List("a"))
    }
  }

  test("read-only connection rejects deleteRow") {
    withReadOnlyConnection {
      c =>
        val resultSet = updatableResultSet(c)
        assertReadOnlyRejected(resultSet.deleteRow())
        assertEquals(storedNames(c), List("a"))
    }
  }

  test("read-only connection rejects insertRow") {
    withReadOnlyConnection {
      c =>
        val resultSet = updatableResultSet(c)
        assertReadOnlyRejected(resultSet.insertRow())
        assertEquals(storedNames(c), List("a"))
    }
  }

  test("refreshRow and cancelRowUpdates work on a read-only connection") {
    withReadOnlyConnection {
      c =>
        val resultSet = updatableResultSet(c)
        resultSet.refreshRow()
        assertEquals(resultSet.getString("name"), "a")
        resultSet.cancelRowUpdates()
        assertEquals(resultSet.getString("name"), "a")
    }
  }

  test("read-only connection still runs SELECT and reports isReadOnly") {
    withReadOnlyConnection {
      c =>
        assert(c.isReadOnly)
        assert(c.getMetaData.isReadOnly)
        val resultSet = c.createStatement().executeQuery(s"select _id, name from $readOnlyCollection")
        assert(resultSet.next())
        assertEquals(resultSet.getString("name"), "a")
    }
  }

  test("read-only connection still runs SHOW TABLES, SHOW DATABASES and CALL current_schema()") {
    withReadOnlyConnection {
      c =>
        assert(tableNames(c).contains(readOnlyCollection))
        val databases = c.createStatement().executeQuery("show databases")
        assert(databases.next())
        val schema = c.createStatement().executeQuery("call current_schema()")
        assert(schema.next())
    }
  }

  test("after setReadOnly(false) INSERT works again") {
    withReadOnlyConnection {
      c =>
        c.setReadOnly(false)
        assert(!c.getMetaData.isReadOnly)
        val count = c.createStatement().executeUpdate(s"insert into $readOnlyCollection (_id, name) values (3, 'c')")
        assertEquals(count, 1)
    }
  }

  // RED (Task 16): abort is a no-op today
  test("abort closes the connection") {
    val c        = new MongoJdbcDriver().connect(TestServer.jdbcUrl, new Properties())
    val executor = java.util.concurrent.Executors.newSingleThreadExecutor()
    val ran      = new java.util.concurrent.CountDownLatch(1)
    val counting = new Executor {
      override def execute(command: Runnable): Unit = executor.execute(new Runnable {
        override def run(): Unit = {
          command.run()
          ran.countDown()
        }
      })
    }
    try {
      c.abort(counting)
      assert(c.isClosed)
      assert(ran.await(5, java.util.concurrent.TimeUnit.SECONDS), "the close did not run on the executor")
      assert(c.isClosed)
    }
    finally {
      executor.shutdownNow()
      if (!c.isClosed) c.close()
    }
  }

  test("abort with a rejecting executor throws SQLException and still closes the connection") {
    val c        = new MongoJdbcDriver().connect(TestServer.jdbcUrl, new Properties())
    val executor = java.util.concurrent.Executors.newSingleThreadExecutor()
    executor.shutdown()
    val e = intercept[java.sql.SQLException](c.abort(executor))
    assert(e.getCause.isInstanceOf[java.util.concurrent.RejectedExecutionException])
    assert(c.isClosed)
    // the client is released: a ping on the closed connection does not reach the server
    assert(!c.isValid(1))
    val provider = c.asInstanceOf[MongoJdbcConnection].getDatabaseProvider
    intercept[Exception](provider.runCommand(org.mongodb.scala.bson.collection.immutable.Document("ping" -> 1)).result(2))
  }

  test("abort with an executor that throws a RuntimeException throws SQLException and still closes the client") {
    val c       = new MongoJdbcDriver().connect(TestServer.jdbcUrl, new Properties())
    val failing = new Executor {
      override def execute(command: Runnable): Unit = throw new IllegalStateException("broken executor")
    }
    val e = intercept[java.sql.SQLException](c.abort(failing))
    assert(e.getCause.isInstanceOf[IllegalStateException])
    assert(c.isClosed)
    val provider = c.asInstanceOf[MongoJdbcConnection].getDatabaseProvider
    intercept[Exception](provider.runCommand(org.mongodb.scala.bson.collection.immutable.Document("ping" -> 1)).result(2))
  }

  test("abort on a closed connection does not throw") {
    val c        = new MongoJdbcDriver().connect(TestServer.jdbcUrl, new Properties())
    val executor = java.util.concurrent.Executors.newSingleThreadExecutor()
    try {
      c.close()
      c.abort(executor)
      assert(c.isClosed)
    }
    finally executor.shutdownNow()
  }

  test("abort(null) on an open connection throws SQLException") {
    val c = new MongoJdbcDriver().connect(TestServer.jdbcUrl, new Properties())
    try {
      intercept[java.sql.SQLException](c.abort(null.asInstanceOf[Executor]))
      assert(!c.isClosed)
    }
    finally c.close()
  }

  // RED (Task 16): isValid always returns true on an open connection today
  test("isValid pings an open connection") {
    val c = new MongoJdbcDriver().connect(TestServer.jdbcUrl, new Properties())
    try assert(c.isValid(5))
    finally c.close()
  }

  test("isValid returns false for an unreachable server") {
    val c = new MongoJdbcDriver().connect("jdbc:mongodb://localhost:1/test?serverSelectionTimeoutMS=500", new Properties())
    try {
      val start = System.currentTimeMillis()
      assert(!c.isValid(1))
      assert(System.currentTimeMillis() - start < 10000)
    }
    finally c.close()
  }

  test("isValid with a negative timeout throws SQLException") {
    val c = new MongoJdbcDriver().connect(TestServer.jdbcUrl, new Properties())
    try intercept[java.sql.SQLException](c.isValid(-1))
    finally c.close()
  }

  test("isValid returns false on a closed connection (real connection)") {
    val c = new MongoJdbcDriver().connect(TestServer.jdbcUrl, new Properties())
    c.close()
    assert(!c.isValid(1))
  }

  test("driver handles null and invalid arguments") {
    val driver = new MongoJdbcDriver()
    assertEquals(driver.acceptsURL(null), false)
    assertEquals(driver.connect(null, new Properties()), null)
    val c = driver.connect(TestServer.jdbcUrl, null)
    c.close()
    assert(driver.getPropertyInfo(TestServer.jdbcUrl, null).nonEmpty)
    val e = intercept[java.sql.SQLException](driver.connect("jdbc:mongodb://", new Properties()))
    assert(e.getCause != null)
  }
}
