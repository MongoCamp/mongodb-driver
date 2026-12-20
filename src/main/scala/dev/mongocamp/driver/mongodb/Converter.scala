package dev.mongocamp.driver.mongodb

import dev.mongocamp.driver.mongodb.bson.BsonConverter
import org.mongodb.scala.bsonDocumentToDocument
import org.mongodb.scala.Document

object Converter {

  def toDocument(value: Any): Document = {
    val bson = BsonConverter.toBson(value)
    if (!bson.isDocument) {
      val typeName = if (value == null) "null" else value.getClass.getName
      throw new IllegalArgumentException(s"Cannot convert a value of type $typeName (BSON type ${bson.getBsonType}) to a Document")
    }
    bson.asDocument()
  }

}
