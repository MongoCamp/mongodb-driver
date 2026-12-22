package dev.mongocamp.driver.mongodb.database

case class MongoPoolOptions(
  maxConnectionIdleTime: Int = MongoPoolOptions.DefaultMaxConnectionIdleTime,
  maxSize: Int = MongoPoolOptions.DefaultMaxSize,
  minSize: Int = MongoPoolOptions.DefaultMinSize,
  maintenanceInitialDelay: Int = MongoPoolOptions.DefaultMaintenanceInitialDelay
)

object MongoPoolOptions {
  val DefaultMaxConnectionIdleTime   = 60
  val DefaultMaxSize                 = 50
  val DefaultMinSize                 = 0
  val DefaultMaintenanceInitialDelay = 0
}
