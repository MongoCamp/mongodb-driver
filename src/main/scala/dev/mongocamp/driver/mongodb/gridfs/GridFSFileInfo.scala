package dev.mongocamp.driver.mongodb.gridfs

import org.bson.BsonValue
import org.mongodb.scala.bson.ObjectId
import org.mongodb.scala.gridfs.GridFSFile
import org.mongodb.scala.Document

/** The values of a document in `<bucket>.files` that a download needs. A download that gets them does not query `<bucket>.files`.
  *
  * @param fileName
  *   only used in error messages
  */
final case class GridFSFileInfo(id: ObjectId, length: Long, chunkSize: Int, fileName: String = "") {
  require(id != null, "id must not be null")
  require(length >= 0, "length must not be negative, was " + length)
  require(chunkSize > 0, "chunkSize must be positive, was " + chunkSize)
}

object GridFSFileInfo {

  /** The values of a file found with the MongoDB driver. Throws an `IllegalArgumentException` when the stored length or chunk size is invalid. */
  def fromFile(file: GridFSFile): GridFSFileInfo = GridFSFileInfo(file.getObjectId, file.getLength, file.getChunkSize, nameOf(file.getFilename))

  /** Reads a document of `<bucket>.files`. `length` and `chunkSize` can be stored as Int32, Int64 or Double without fraction. A missing `filename` is allowed,
    * other fields are ignored.
    *
    * @return
    *   None when `_id`, `length` or `chunkSize` is missing or invalid
    */
  def fromDocument(document: Document): Option[GridFSFileInfo] = {
    val file = document.toBsonDocument
    for {
      id        <- Option(file.get("_id")).filter(_.isObjectId).map(_.asObjectId().getValue)
      length    <- wholeNumber(file.get("length"))
      chunkSize <- wholeNumber(file.get("chunkSize"))
      info      <- fromValues(id, length, chunkSize, Option(file.get("filename")).filter(_.isString).map(_.asString().getValue).getOrElse(""))
    } yield info
  }

  /** Creates the info from single values.
    *
    * @return
    *   None when a value is invalid (no id, a negative length, a chunk size that is not positive or no Int)
    */
  def fromValues(id: ObjectId, length: Long, chunkSize: Long, fileName: String = ""): Option[GridFSFileInfo] =
    if (id != null && length >= 0 && chunkSize > 0 && chunkSize <= Int.MaxValue) Some(GridFSFileInfo(id, length, chunkSize.toInt, nameOf(fileName))) else None

  private def nameOf(fileName: String): String = Option(fileName).getOrElse("")

  private def wholeNumber(value: BsonValue): Option[Long] =
    if (value == null) None
    else if (value.isInt32) Some(value.asInt32().getValue.toLong)
    else if (value.isInt64) Some(value.asInt64().getValue)
    else if (value.isDouble) {
      val number = value.asDouble().getValue
      // the bounds exclude NaN, infinity and everything that a Long cannot hold
      if (number > Long.MinValue.toDouble && number < Long.MaxValue.toDouble && number == math.rint(number)) Some(number.toLong) else None
    }
    else None
}
