package dev.mongocamp.driver.mongodb.jdbc

import com.mongodb.connection.ConnectionPoolSettings
import com.vdurmont.semver4j.Semver
import dev.mongocamp.driver.mongodb.database.DatabaseProvider
import dev.mongocamp.driver.mongodb.database.MongoConfig
import dev.mongocamp.driver.mongodb.database.Secret
import dev.mongocamp.driver.mongodb.BuildInfo
import java.sql.Connection
import java.sql.DriverPropertyInfo
import java.util.concurrent.TimeUnit
import java.util.logging.Logger
import java.util.Properties
import org.mongodb.scala.ConnectionString
import org.mongodb.scala.MongoClientSettings
import org.mongodb.scala.MongoCredential
import org.mongodb.scala.ServerAddress
import scala.jdk.CollectionConverters._

class MongoJdbcDriver extends java.sql.Driver {
  private val propertyInfoHelper = new MongodbJdbcDriverPropertyInfoHelper()

  private lazy val semVer = new Semver(BuildInfo.version)

  /** Connect to the database using a URL like : jdbc:mongodb://[username:password@]host1[:port1][,host2[:port2],...[,hostN[:portN]]][/[database][?options]] The
    * URL excepting the jdbc: prefix is passed as it is to the MongoDb native Java driver.
    */
  override def connect(url: String, info: Properties): Connection = {
    if (url == null || !acceptsURL(url)) {
      return null
    }
    try connectInternal(url, Option(info).getOrElse(new Properties()))
    catch {
      case e: java.sql.SQLException => throw e
      case e: Exception             => throw new java.sql.SQLException(s"Could not connect to '${MongoJdbcDriver.maskCredentials(url)}': ${e.getMessage}", e)
    }
  }

  private def connectInternal(url: String, info: Properties): Connection = {

    val connectionUrl = url.replaceFirst("^jdbc:", "")
    val username      = Option(info.getProperty(MongodbJdbcDriverPropertyInfoHelper.AuthUser)).filter(_.trim.nonEmpty)
    val password      = Option(info.getProperty(MongodbJdbcDriverPropertyInfoHelper.AuthPassword)).filter(_.trim.nonEmpty)

    val strictTransactions = MongoJdbcDriver.parseTransactions(
      MongoJdbcDriver
        .queryOption(connectionUrl, MongodbJdbcDriverPropertyInfoHelper.Transactions)
        .filter(_.trim.nonEmpty)
        .orElse(Option(info.getProperty(MongodbJdbcDriverPropertyInfoHelper.Transactions)))
    )

    val columnCacheMillis = MongoJdbcDriver.parseColumnCacheSeconds(
      MongoJdbcDriver
        .queryOption(connectionUrl, MongodbJdbcDriverPropertyInfoHelper.ColumnCacheSeconds)
        .filter(_.trim.nonEmpty)
        .orElse(Option(info.getProperty(MongodbJdbcDriverPropertyInfoHelper.ColumnCacheSeconds)))
    )

    val connectionString = new ConnectionString(
      MongoJdbcDriver.removeQueryOption(
        MongoJdbcDriver.removeQueryOption(connectionUrl, MongodbJdbcDriverPropertyInfoHelper.Transactions),
        MongodbJdbcDriverPropertyInfoHelper.ColumnCacheSeconds
      )
    )
    val database = Option(connectionString.getDatabase).getOrElse(Option(info.getProperty(MongodbJdbcDriverPropertyInfoHelper.Database)).getOrElse("admin"))
    val authDb   = Option(info.getProperty(MongodbJdbcDriverPropertyInfoHelper.AuthDatabase)).getOrElse("admin")

    val hostList: List[ServerAddress] = connectionString.getHosts.asScala.toList.map(MongoConfig.extractServerAddressFromString)

    val urlAuthSource   = MongoJdbcDriver.queryOption(connectionUrl, "authSource").filter(_.trim.nonEmpty)
    val effectiveAuthDb = urlAuthSource.getOrElse(authDb)
    val appName         = Option(connectionString.getApplicationName)
      .filter(_.trim.nonEmpty)
      .orElse(Option(info.getProperty(MongodbJdbcDriverPropertyInfoHelper.ApplicationName)).filter(_.trim.nonEmpty))
      .getOrElse(MongoConfig.DefaultApplicationName)

    // library pool defaults first, so options from the URL (maxPoolSize, ...) win in applyConnectionString
    val settingsBuilder = MongoClientSettings
      .builder()
      .applyToConnectionPoolSettings(
        (b: ConnectionPoolSettings.Builder) =>
          b.maxConnectionIdleTime(MongoConfig.DefaultPoolMaxConnectionIdleTime.toLong, TimeUnit.SECONDS)
            .maxSize(MongoConfig.DefaultPoolMaxSize)
            .minSize(MongoConfig.DefaultPoolMinSize)
            .maintenanceInitialDelay(MongoConfig.DefaultPoolMaintenanceInitialDelay.toLong, TimeUnit.SECONDS)
      )
      .applyConnectionString(connectionString)
    if (connectionString.getApplicationName == null) {
      settingsBuilder.applicationName(appName)
    }
    val urlCredential = Option(connectionString.getCredential)
    if (urlCredential.isEmpty) {
      // customClientSettings bypass the MongoConfig check: only one of user and password must not connect without credentials
      if (username.isDefined != password.isDefined) {
        throw new java.sql.SQLException(
          s"The connection properties '${MongodbJdbcDriverPropertyInfoHelper.AuthUser}' and '${MongodbJdbcDriverPropertyInfoHelper.AuthPassword}' must be set together"
        )
      }
      for {
        user <- username
        pw   <- password
      }
        settingsBuilder.credential(MongoCredential.createCredential(user, effectiveAuthDb, pw.toCharArray))
    }

    val provider = DatabaseProvider(
      MongoConfig(
        database,
        hostList.headOption.map(_.getHost).getOrElse(MongoConfig.DefaultHost),
        hostList.headOption.map(_.getPort).getOrElse(MongoConfig.DefaultPort),
        appName,
        urlCredential.map(_.getUserName).orElse(username),
        if (urlCredential.isDefined) None else password.map(Secret(_)),
        effectiveAuthDb,
        serverAddressList = hostList,
        customClientSettings = Some(settingsBuilder.build())
      )
    )
    val connection = new MongoJdbcConnection(provider)
    connection.sourceUrl = Some(connectionUrl)
    connection.strictTransactions = strictTransactions
    connection.columnCacheMillis = columnCacheMillis
    connection
  }

  override def acceptsURL(url: String): Boolean = {
    if (url == null) return false
    val internalUrl = url.replaceFirst("^jdbc:", "")
    internalUrl.startsWith("mongodb://") || internalUrl.startsWith("mongodb+srv://")
  }

  override def getPropertyInfo(url: String, info: Properties): Array[DriverPropertyInfo] = propertyInfoHelper.getPropertyInfo

  override def getMajorVersion: Int = semVer.getMajor

  override def getMinorVersion: Int = semVer.getMinor

  override def jdbcCompliant(): Boolean = false

  override def getParentLogger: Logger = throw new java.sql.SQLFeatureNotSupportedException("The driver does not use java.util.logging")
}

object MongoJdbcDriver {

  /** `true` for `strict`, `false` for `lenient` or no value (case-insensitive), otherwise an `SQLException` naming the allowed values. */
  private[jdbc] def parseTransactions(value: Option[String]): Boolean = {
    value.map(_.trim).filter(_.nonEmpty) match {
      case None                                                                                   => false
      case Some(v) if v.equalsIgnoreCase(MongodbJdbcDriverPropertyInfoHelper.TransactionsLenient) => false
      case Some(v) if v.equalsIgnoreCase(MongodbJdbcDriverPropertyInfoHelper.TransactionsStrict)  => true
      case Some(v)                                                                                =>
        throw new java.sql.SQLException(
          s"Invalid value '$v' for the connection property 'transactions', allowed values are '${MongodbJdbcDriverPropertyInfoHelper.TransactionsLenient}' and '${MongodbJdbcDriverPropertyInfoHelper.TransactionsStrict}'"
        )
    }
  }

  /** The `columnCacheSeconds` option as milliseconds: no value is `0` (cache off), a negative or non-numeric value is an `SQLException`. */
  private[jdbc] def parseColumnCacheSeconds(value: Option[String]): Long = {
    value.map(_.trim).filter(_.nonEmpty) match {
      case None    => 0L
      case Some(v) =>
        scala.util
          .Try(v.toLong)
          .toOption
          .filter(_ >= 0)
          .map(_ * 1000L)
          .getOrElse(
            throw new java.sql.SQLException(
              s"Invalid value '$v' for the connection property '${MongodbJdbcDriverPropertyInfoHelper.ColumnCacheSeconds}', allowed is a number of seconds (0 turns the cache off)"
            )
          )
    }
  }

  /** Replaces the user info (everything between `//` and the last `@` before the query) with nothing, also when the password contains a `/` or `@`. */
  private[jdbc] def maskCredentials(url: String): String = {
    val queryStart = url.indexOf('?') match {
      case -1 => url.length
      case i  => i
    }
    val slashes = url.indexOf("//")
    val at      = url.lastIndexOf('@', queryStart - 1)
    if (slashes >= 0 && slashes + 2 <= at && at < queryStart) url.substring(0, slashes + 2) + url.substring(at + 1) else url
  }

  /** Removes the option from the URL query (driver-only options are unknown to the MongoDB connection string), other options keep their order. */
  private[jdbc] def removeQueryOption(url: String, key: String): String = {
    val idx = url.indexOf('?')
    if (idx < 0) url
    else {
      val kept = url
        .substring(idx + 1)
        .split('&')
        .toList
        .filter(
          kv => kv.nonEmpty && !kv.split("=", 2)(0).equalsIgnoreCase(key)
        )
      if (kept.isEmpty) url.substring(0, idx) else url.substring(0, idx) + "?" + kept.mkString("&")
    }
  }

  private[jdbc] def queryOption(url: String, key: String): Option[String] = {
    val idx = url.indexOf('?')
    if (idx < 0) None
    else
      url
        .substring(idx + 1)
        .split('&')
        .toList
        .flatMap {
          kv =>
            kv.split("=", 2) match {
              case Array(k, v) if k.equalsIgnoreCase(key) => Some(java.net.URLDecoder.decode(v, "UTF-8"))
              case _                                      => None
            }
        }
        .headOption
  }
}
