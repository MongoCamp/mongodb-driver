package dev.mongocamp.driver.mongodb.bson

/** Marker for an exception that was read back from storage and carries the class name it was stored with. `BsonConverter` writes this name instead of the class
  * name of the reading class.
  */
trait HasStoredClassName {

  /** The stored class name, `None` if it is unknown. */
  def className: Option[String]
}
