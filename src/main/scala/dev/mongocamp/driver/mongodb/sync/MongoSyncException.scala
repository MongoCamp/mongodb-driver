package dev.mongocamp.driver.mongodb.sync

import dev.mongocamp.driver.mongodb.bson.HasStoredClassName

case class MongoSyncException(message: String) extends Exception(message)

/** An exception read back from the sync log. `className` is the class name of the stored exception (`None` if it was stored as a plain string), `getMessage` is
  * the stored message and `null` if none was stored, so an empty and a missing message can be told apart.
  */
final class StoredSyncException(val className: Option[String], storedMessage: Option[String])
    extends MongoSyncException(storedMessage.orNull)
    with HasStoredClassName {

  // the case class members of MongoSyncException ignore className, so equality, hashing and copy are defined here
  override def equals(other: Any): Boolean = other match {
    case that: StoredSyncException => className == that.className && Option(getMessage) == Option(that.getMessage)
    case _                         => false
  }

  // a plain MongoSyncException must not consider itself equal to a stored one, otherwise equals is not symmetric
  override def canEqual(other: Any): Boolean = other.isInstanceOf[StoredSyncException]

  override def hashCode(): Int = (className, Option(getMessage)).hashCode()

  override def copy(message: String = getMessage): MongoSyncException = new StoredSyncException(className, Option(message))

  // like Throwable.toString: the message is only appended if there is one
  override def toString: String = {
    val name = className.getOrElse(getClass.getName)
    if (getMessage == null) name else s"$name: $getMessage"
  }
}
