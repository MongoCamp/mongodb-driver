package dev.mongocamp.driver.mongodb.sync

@deprecated("only SyncAll exists; parameter has no effect", "3.4.0")
object SyncStrategy extends Enumeration {
  type SyncStrategy = Value
  val SyncAll = Value
}
