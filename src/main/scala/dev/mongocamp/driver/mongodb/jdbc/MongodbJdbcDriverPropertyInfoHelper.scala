package dev.mongocamp.driver.mongodb.jdbc
import dev.mongocamp.driver.mongodb.database.MongoConfig
import dev.mongocamp.driver.mongodb.jdbc.MongodbJdbcDriverPropertyInfoHelper._

object MongodbJdbcDriverPropertyInfoHelper {
  val ApplicationName = "appName"
  val Database        = "database"

  /** Connection property (also URL option): `lenient` (default) or `strict`, see `MongoJdbcConnection.setAutoCommit`. */
  val Transactions        = "transactions"
  val TransactionsLenient = "lenient"
  val TransactionsStrict  = "strict"

  val AuthUser       = "user"
  val AuthPassword   = "password"
  val AuthDatabase   = "auth_database"
  val DefaultAuthDB  = "admin"
  @deprecated("Use MongoConfig.DefaultApplicationName", "4.0.0")
  val DefaultAppName = "mongodb-driver"
}

case class MongodbJdbcDriverPropertyInfoHelper() {

  def getPropertyInfo: Array[java.sql.DriverPropertyInfo] = {
    Array(
      createPropertyInfo(AuthUser, null, Some("The username to authenticate")),
      createPropertyInfo(AuthPassword, null, Some("The password to authenticate")),
      createPropertyInfo(AuthDatabase, DefaultAuthDB, Some("The database where user info is stored. (most cases 'admin')")),
      createPropertyInfo(ApplicationName, MongoConfig.DefaultApplicationName, Some("The application name which is visible in the MongoDB logs.")),
      createPropertyInfo(Database, null, Some("The default database to connect to for the driver")),
      createPropertyInfo(
        Transactions,
        TransactionsLenient,
        Some("lenient: setAutoCommit(false) is accepted with a SQLWarning, strict: setAutoCommit(false) throws SQLFeatureNotSupportedException"),
        Some(Array(TransactionsLenient, TransactionsStrict))
      )
    )
  }

  private def createPropertyInfo(key: String, value: String, description: Option[String] = None, choices: Option[Array[String]] = None): java.sql.DriverPropertyInfo = {
    val prop = new java.sql.DriverPropertyInfo(key, value)
    description.foreach(prop.description = _)
    choices.foreach(prop.choices = _)
    prop
  }
}
