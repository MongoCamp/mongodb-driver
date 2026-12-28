package dev.mongocamp.driver.mongodb.json

import better.files.Resource
import com.typesafe.scalalogging.LazyLogging
import io.circe.jawn.decode
import io.circe.Decoder
import io.circe.Encoder

class JsonConverter(dropNullValues: Boolean = false, defaultShouldLogAsError: Boolean = false) extends CirceCodecs with LazyLogging {

  def toJson[A <: Any](a: A)(implicit encoder: Encoder[A]): String = {
    import io.circe.syntax._
    if (dropNullValues) {
      a.asJson.deepDropNullValues.noSpaces
    }
    else {
      a.asJson.noSpaces
    }
  }

  def readJsonMap(fileContent: String): Map[String, Any] = {
    val decoded = decode[Map[String, Any]](fileContent)
    decoded.swap.foreach(
      error => logger.warn(s"Error while reading json map: ${decodeErrorMessage(error)}")
    )
    decoded.getOrElse(Map())
  }

  def readJsonMapFromFile(fileName: String): Map[String, Any] = {
    val fileContent = Resource.asString(fileName).getOrElse {
      logger.warn(s"Resource $fileName not found, reading an empty json map")
      "{}"
    }
    readJsonMap(fileContent)
  }

  private[json] def decodeErrorMessage(error: io.circe.Error): String = error.getMessage

  def toObjectRaw[A](jsonString: String)(implicit decoder: Decoder[A]): Either[io.circe.Error, A] = {
    val decodeResponse = decode[A](jsonString)
    decodeResponse
  }

  /** Decodes the json string and throws the `io.circe.Error` of `toObjectRaw` if it is invalid. */
  def toObjectOrThrow[A](jsonString: String)(implicit decoder: Decoder[A]): A = {
    toObjectRaw[A](jsonString).fold(error => throw error, identity)
  }

  @deprecated("returns null for invalid json, use toObjectOrThrow, toObjectOption or toObjectRaw", "4.0.4")
  def toObject[A](jsonString: String)(implicit decoder: Decoder[A]): A = {
    toObjectOption[A](jsonString, defaultShouldLogAsError).getOrElse(null.asInstanceOf[A])
  }

  @deprecated("returns null for invalid json, use toObjectOrThrow, toObjectOption or toObjectRaw", "4.0.4")
  def toObject[A](jsonString: String, shouldLogAsError: Boolean = defaultShouldLogAsError)(implicit decoder: Decoder[A]): A = {
    toObjectOption[A](jsonString, shouldLogAsError).getOrElse(null.asInstanceOf[A])
  }

  def toObjectOption[A](jsonString: String, shouldLogAsError: Boolean = defaultShouldLogAsError)(implicit decoder: Decoder[A]): Option[A] = {
    val decodeResponse = toObjectRaw[A](jsonString)
    decodeResponse match {
      case Left(error) =>
        if (shouldLogAsError) {
          logger.error(s"Error while decoding json: ${decodeErrorMessage(error)}")
        }
        else {
          logger.debug(s"Error while decoding json: ${decodeErrorMessage(error)}")
        }
      case Right(_) =>
    }
    decodeResponse.toOption
  }

}
