package dev.mongocamp.driver.mongodb.sync

case class MongoSyncException(message: String) extends Exception(message)

/** An exception read back from the sync log. `className` is the class name of the stored exception (`None` if it was stored as a plain string), `getMessage` is the stored message and `null` if
  * none was stored, so an empty and a missing message can be told apart.
  */
final class StoredSyncException(val className: Option[String], storedMessage: Option[String]) extends MongoSyncException(storedMessage.orNull) {
  override def toString: String = s"${className.getOrElse(classOf[MongoSyncException].getName)}: ${getMessage}"
}
