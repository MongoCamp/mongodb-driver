package dev.mongocamp.driver.mongodb.database

import com.mongodb.connection.ClusterSettings
import com.mongodb.connection.ConnectionPoolSettings
import com.mongodb.connection.SslSettings
import com.mongodb.event.CommandListener
import com.mongodb.event.ConnectionPoolListener
import com.mongodb.MongoCompressor
import com.mongodb.MongoCredential.createCredential
import dev.mongocamp.driver.mongodb.database.MongoConfig.CompressionSnappy
import dev.mongocamp.driver.mongodb.database.MongoConfig.CompressionZlib
import dev.mongocamp.driver.mongodb.database.MongoConfig.CompressionZstd
import dev.mongocamp.driver.mongodb.database.MongoConfig.DefaultApplicationName
import dev.mongocamp.driver.mongodb.database.MongoConfig.DefaultAuthenticationDatabaseName
import dev.mongocamp.driver.mongodb.database.MongoConfig.DefaultHost
import dev.mongocamp.driver.mongodb.database.MongoConfig.DefaultPort
import java.util.concurrent.TimeUnit
import org.mongodb.scala.connection._
import org.mongodb.scala.MongoClientSettings
import org.mongodb.scala.MongoCredential
import org.mongodb.scala.ServerAddress
import scala.collection.mutable.ArrayBuffer
import scala.concurrent.duration.FiniteDuration
import scala.jdk.CollectionConverters._

case class MongoConfig(
  database: String,
  host: String = DefaultHost,
  port: Int = DefaultPort,
  var applicationName: String = DefaultApplicationName,
  userName: Option[String] = None,
  password: Option[Secret] = None,
  authDatabase: String = DefaultAuthenticationDatabaseName,
  poolOptions: MongoPoolOptions = MongoPoolOptions(),
  compressors: List[String] = List.empty,
  connectionPoolListener: List[ConnectionPoolListener] = List.empty,
  commandListener: List[CommandListener] = List.empty,
  customClientSettings: Option[MongoClientSettings] = None,
  serverAddressList: List[ServerAddress] = List.empty,
  replicaSetName: Option[String] = None,
  serverSelectionTimeoutMS: FiniteDuration = MongoConfig.DefaultServerSelectionTimeout,
  tls: Boolean = false,
  tlsAllowInvalidHostnames: Boolean = false
) {

  override def toString: String =
    "MongoConfig(database=%s, host=%s, port=%d, applicationName=%s, userName=%s, password=%s, authDatabase=%s, replicaSetName=%s)".format(
      database,
      host,
      port,
      applicationName,
      userName,
      password.map(_ => "***"),
      authDatabase,
      replicaSetName
    )

  /** The settings for the next client. Built on every call, so an `applicationName` changed after construction is part of them (also for
    * `customClientSettings`). With `customClientSettings`, an `applicationName` other than the default (passed to the constructor or assigned later,
    * it survives `copy()`) wins; while it is the default value, the name of the custom settings is kept (an explicit name equal to the default value
    * cannot be told from the default and does not win).
    */
  def clientSettings: MongoClientSettings = {
    if (customClientSettings.isDefined) {
      val custom = customClientSettings.get
      if (applicationName != DefaultApplicationName || custom.getApplicationName == null) {
        MongoClientSettings.builder(custom).applicationName(applicationName).build()
      }
      else custom
    }
    else {
      val clusterSettingsBuilder: ClusterSettings.Builder = ClusterSettings
        .builder()
        .hosts(fullServerAddressList.asJava)
        .serverSelectionTimeout(serverSelectionTimeoutMS.toMillis, TimeUnit.MILLISECONDS)

      replicaSetName.foreach(
        replicaSetName => clusterSettingsBuilder.requiredReplicaSetName(replicaSetName)
      )

      val connectionPoolSettingsBuilder = ConnectionPoolSettings
        .builder()
        .maxConnectionIdleTime(poolOptions.maxConnectionIdleTime, TimeUnit.SECONDS)
        .maxSize(poolOptions.maxSize)
        .minSize(poolOptions.minSize)
        .maintenanceInitialDelay(poolOptions.maintenanceInitialDelay, TimeUnit.SECONDS)

      connectionPoolListener.foreach(
        listener => connectionPoolSettingsBuilder.addConnectionPoolListener(listener)
      )

      val connectionPoolSettings = connectionPoolSettingsBuilder.build()

      val compressorList = new ArrayBuffer[MongoCompressor]()
      compressors.foreach(
        compression => {
          if (CompressionSnappy.equalsIgnoreCase(compression)) {
            compressorList.+=(MongoCompressor.createSnappyCompressor())
          }
          else if (CompressionZlib.equalsIgnoreCase(compression)) {
            compressorList.+=(MongoCompressor.createZlibCompressor())
          }
          else if (CompressionZstd.equalsIgnoreCase(compression)) {
            compressorList.+=(MongoCompressor.createZstdCompressor())
          }
        }
      )

      val builder = MongoClientSettings
        .builder()
        .applicationName(applicationName)
        .applyToConnectionPoolSettings(
          (b: ConnectionPoolSettings.Builder) => b.applySettings(connectionPoolSettings)
        )
        .applyToClusterSettings(
          (b: ClusterSettings.Builder) => b.applySettings(clusterSettingsBuilder.build())
        )
        .compressorList(compressorList.asJava)

      commandListener.foreach(
        listener => builder.addCommandListener(listener)
      )

      // TLS is only ever switched on here, never off: tls = false leaves the driver defaults untouched.
      // tlsAllowInvalidHostnames only takes effect together with tls = true.
      if (tls) {
        builder.applyToSslSettings(
          (b: SslSettings.Builder) => b.enabled(true).invalidHostNameAllowed(tlsAllowInvalidHostnames)
        )
      }

      if (userName.isDefined != password.isDefined) {
        throw new IllegalArgumentException(
          "MongoConfig: userName and password must be set together (userName defined: %s, password defined: %s), refusing to connect without credentials."
            .format(userName.isDefined, password.isDefined)
        )
      }

      if (userName.isDefined && password.isDefined) {
        val credential: MongoCredential = createCredential(userName.get, authDatabase, password.get.value.toCharArray)
        builder.credential(credential).build()
      }
      else {
        builder.build()
      }
    }
  }

  def fullServerAddressList: List[ServerAddress] = {
    val hostClientBasedList = List(new ServerAddress(host, port))
    val internalServerAddressList = if (serverAddressList.nonEmpty) {
      hostClientBasedList ++ serverAddressList
    }
    else {
      hostClientBasedList
    }
    internalServerAddressList.distinct
  }
}

object MongoConfig extends ConfigHelper {
  val DefaultHost                       = "127.0.0.1"
  val DefaultPort                       = 27017
  val DefaultAuthenticationDatabaseName = "admin"
  val DefaultApplicationName            = "mongocampdb-app"

  val DefaultPoolMaxConnectionIdleTime   = 60
  val DefaultPoolMaxSize                 = 50
  val DefaultPoolMinSize                 = 0
  val DefaultPoolMaintenanceInitialDelay = 0

  val DefaultServerSelectionTimeout: FiniteDuration =
    FiniteDuration(ClusterSettings.builder().build().getServerSelectionTimeout(TimeUnit.MILLISECONDS), TimeUnit.MILLISECONDS)

  val CompressionSnappy = "snappy"
  val CompressionZlib   = "zlib"
  val CompressionZstd   = "zstd"

  val DefaultConfigPathPrefix = "mongodb"

  def fromPath(configPath: String = DefaultConfigPathPrefix): MongoConfig = {

    def poolOptionsConfig(key: String, default: Int): Int = {
      if (conf.hasPath("%s.pool.%s".format(configPath, key))) {
        conf.getInt("%s.pool.%s".format(configPath, key))
      }
      else {
        default
      }
    }

    val port: Int = intConfig(configPath, "port", DefaultPort)

    val compressors: List[String] = {
      if (conf.hasPath("%s.compressors".format(configPath))) {
        conf.getStringList("%s.compressors".format(configPath)).asScala.toList
      }
      else {
        List()
      }
    }

    val host            = stringConfig(configPath, "host", DefaultHost).get
    val database = stringConfig(configPath, "database").getOrElse(
      throw new IllegalArgumentException("Missing required config value '%s.database'".format(configPath))
    )
    val userName        = stringConfig(configPath, "userName")
    val password        = stringConfig(configPath, "password").map(Secret(_))
    val authDatabase    = stringConfig(configPath, "authDatabase", DefaultAuthenticationDatabaseName).get
    val applicationName = stringConfig(configPath, "applicationName", DefaultApplicationName).get
    val replicaSetName  = stringConfig(configPath, "replicaSetName").map(_.trim).filter(_.nonEmpty)

    val serverSelectionTimeoutMS: FiniteDuration = durationConfig(configPath, "serverSelectionTimeoutMS", DefaultServerSelectionTimeout)

    val poolOptions = MongoPoolOptions(
      poolOptionsConfig("maxConnectionIdleTime", DefaultPoolMaxConnectionIdleTime),
      poolOptionsConfig("maxSize", DefaultPoolMaxSize),
      poolOptionsConfig("minSize", DefaultPoolMinSize),
      poolOptionsConfig("maintenanceInitialDelay", DefaultPoolMaintenanceInitialDelay)
    )

    val additionalServerAddresses: List[ServerAddress] = {
      if (conf.hasPath("%s.additionalServerAddresses".format(configPath))) {
        conf.getStringList("%s.additionalServerAddresses".format(configPath)).asScala.toList.map(extractServerAddressFromString)
      }
      else {
        List.empty
      }
    }

    val tls                      = booleanConfig(configPath, "tls")
    val tlsAllowInvalidHostnames = booleanConfig(configPath, "tlsAllowInvalidHostnames")

    MongoConfig(
      database,
      host,
      port,
      applicationName,
      userName,
      password,
      authDatabase,
      poolOptions,
      compressors,
      serverAddressList = additionalServerAddresses,
      replicaSetName = replicaSetName,
      serverSelectionTimeoutMS = serverSelectionTimeoutMS,
      tls = tls,
      tlsAllowInvalidHostnames = tlsAllowInvalidHostnames
    )
  }

  def extractServerAddressFromString(serverString: String): ServerAddress = {
    // ServerAddress parses "host", "host:port" and "[ipv6]:port"
    new ServerAddress(serverString)
  }

}
