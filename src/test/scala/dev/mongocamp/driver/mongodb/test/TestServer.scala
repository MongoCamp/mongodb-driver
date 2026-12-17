package dev.mongocamp.driver.mongodb.test

/** Settings of the MongoDB server the test suite runs against, overridable by environment variables:
  *   - MONGODB_TEST_HOST (default localhost)
  *   - MONGODB_TEST_PORT (default 27017)
  *   - MONGODB_VERSION (optional, expected server version like 4.4, 8.3 or 8.0.4)
  * application.conf reads MONGODB_TEST_HOST and MONGODB_TEST_PORT as well.
  */
object TestServer {
  private def env(name: String): Option[String] = sys.env.get(name).map(_.trim).filter(_.nonEmpty)

  val host: String = env("MONGODB_TEST_HOST").getOrElse("localhost")
  val port: Int    = env("MONGODB_TEST_PORT").map(_.toInt).getOrElse(27017)

  def hostAndPort: String = s"$host:$port"

  val jdbcUrl: String =
    s"jdbc:mongodb://$hostAndPort/mongocamp-unit-test?retryWrites=true&loadBalanced=false&serverSelectionTimeoutMS=5000&connectTimeoutMS=10000"

  /** Expected server version from MONGODB_VERSION as (major, minor, optional patch). */
  val expectedVersion: Option[(Int, Int, Option[Int])] = env("MONGODB_VERSION").map { value =>
    value.split('.').toList.map(_.takeWhile(_.isDigit)) match {
      case major :: minor :: patch :: _ if patch.nonEmpty => (major.toInt, minor.toInt, Some(patch.toInt))
      case major :: minor :: _                            => (major.toInt, minor.toInt, None)
      case _ => throw new IllegalArgumentException(s"MONGODB_VERSION must look like X.Y or X.Y.Z but is '$value'")
    }
  }
}
