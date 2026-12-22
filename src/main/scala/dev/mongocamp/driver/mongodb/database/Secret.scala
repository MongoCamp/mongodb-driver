package dev.mongocamp.driver.mongodb.database

/** Wraps a clear text secret (for example a password) so it does not show up in `toString`, logs or reflective conversions. Java serialization contains the
  * clear text.
  */
@SerialVersionUID(1L)
final class Secret(private val clearText: String) extends Serializable {

  /** The clear text. */
  def value: String = clearText

  override def toString: String = Secret.Mask

  override def equals(other: Any): Boolean =
    other match {
      case that: Secret => clearText == that.value
      case _            => false
    }

  override def hashCode(): Int = clearText.hashCode
}

object Secret {
  val Mask = "***"

  def apply(value: String): Secret = new Secret(value)
}
