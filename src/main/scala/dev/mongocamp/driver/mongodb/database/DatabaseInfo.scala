package dev.mongocamp.driver.mongodb.database

import dev.mongocamp.driver.mongodb._
import java.util.Date
import org.mongodb.scala.bson.Document
import org.mongodb.scala.documentToUntypedDocument

case class DatabaseInfo(name: String, sizeOnDisk: Double, empty: Boolean, fetched: Date, map: Map[String, Any])

object DatabaseInfo {

  def apply(document: Document): DatabaseInfo = {
    val name       = document.getString("name")
    val sizeOnDisk = document.getDoubleValue("sizeOnDisk")
    val empty      = document.getValueOption("empty") match {
      case Some(b: Boolean) => b
      case _                => false
    }
    DatabaseInfo(name, sizeOnDisk, empty, new Date(), document.asPlainMap)

  }
}
