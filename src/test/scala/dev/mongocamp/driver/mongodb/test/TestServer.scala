package dev.mongocamp.driver.mongodb.test

import com.typesafe.config.ConfigFactory

/** Settings of the MongoDB server the test suite runs against, read from `unit.test.mongo` of application.conf (single source of truth),
  * overridable by environment variables:
  *   - MONGODB_TEST_HOST (default localhost)
  *   - MONGODB_TEST_PORT (default 27017)
  *   - MONGODB_VERSION (optional, expected server version like 4.4, 8.3 or 8.0.4)
  * A set but empty MONGODB_TEST_HOST fails fast, leave a variable unset instead of setting it to an empty string. A bad value (empty
  * host, host with surrounding whitespace, invalid port) fails in the initialiser of this object, so look at the first failing suite.
  */
object TestServer {
  private def env(name: String): Option[String] = sys.env.get(name).map(_.trim).filter(_.nonEmpty)

  private val mongoConfig = ConfigFactory.load().getConfig("unit.test.mongo")

  val host: String = {
    val value = mongoConfig.getString("host")
    if (value.isEmpty) throw new IllegalArgumentException("unit.test.mongo.host (MONGODB_TEST_HOST) must not be empty, leave the variable unset to use localhost")
    if (value != value.trim) throw new IllegalArgumentException(s"unit.test.mongo.host (MONGODB_TEST_HOST) must not have surrounding whitespace but is '$value'")
    value
  }
  val port: Int = {
    val value = mongoConfig.getString("port")
    value.toIntOption.filter(p => p >= 1 && p <= 65535).getOrElse(throw new IllegalArgumentException(s"unit.test.mongo.port (MONGODB_TEST_PORT) must be a port number from 1 to 65535 but is '$value'"))
  }

  def hostAndPort: String = s"$host:$port"

  val jdbcUrl: String =
    s"jdbc:mongodb://$hostAndPort/mongocamp-unit-test?retryWrites=true&loadBalanced=false&serverSelectionTimeoutMS=5000&connectTimeoutMS=10000"

  /** Version of the running server as (major, minor), read from buildInfo. */
  def serverVersion: (Int, Int) = {
    import dev.mongocamp.driver.mongodb._
    import org.mongodb.scala.bson.collection.immutable.Document
    import scala.jdk.CollectionConverters._
    val buildInfo: Document = TestDatabase.provider.runCommand(Document("buildInfo" -> 1)).result()
    val parts = buildInfo("versionArray").asArray().getValues.asScala.map(_.asNumber().intValue()).toList
    (parts.head, parts(1))
  }

  /** Expected server version from MONGODB_VERSION as (major, minor, optional patch). */
  val expectedVersion: Option[(Int, Int, Option[Int])] = env("MONGODB_VERSION").map { value =>
    value.split('.').toList.map(_.takeWhile(_.isDigit)) match {
      case major :: minor :: patch :: _ if patch.nonEmpty => (major.toInt, minor.toInt, Some(patch.toInt))
      case major :: minor :: _                            => (major.toInt, minor.toInt, None)
      case _ => throw new IllegalArgumentException(s"MONGODB_VERSION must look like X.Y or X.Y.Z but is '$value'")
    }
  }
}
