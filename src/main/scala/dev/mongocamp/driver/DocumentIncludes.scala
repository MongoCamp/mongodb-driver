package dev.mongocamp.driver

import dev.mongocamp.driver.mongodb.bson.BsonConverter
import dev.mongocamp.driver.mongodb.database.DatabaseProvider
import dev.mongocamp.driver.mongodb.lucene.LuceneQueryConverter
import dev.mongocamp.driver.mongodb.Converter
import org.apache.lucene.search.Query
import org.bson.types.ObjectId
import org.mongodb.scala.bson.conversions.Bson
import org.mongodb.scala.documentToUntypedDocument
import org.mongodb.scala.Document
import scala.jdk.CollectionConverters._
import scala.language.implicitConversions

trait DocumentIncludes {
  implicit def mapToBson(value: Map[?, ?]): Bson = Converter.toDocument(value)

  implicit def luceneQueryBson(query: Query): Bson = LuceneQueryConverter.toDocument(query)

  implicit def documentFromJavaMap(map: java.util.Map[String, Any]): Document = documentFromScalaMap(map.asScala.toMap)

  implicit def documentFromMutableMap(map: collection.mutable.Map[String, Any]): Document = documentFromScalaMap(map.toMap)

  implicit def documentFromScalaMap(map: Map[String, Any]): Document = Converter.toDocument(map)

  implicit def documentFromDocument(doc: org.bson.Document): Document = Converter.toDocument(doc)

  implicit def mapFromDocument(document: Document): Map[String, Any] = BsonConverter.asMap(document)

  implicit def mapListFromDocuments(documents: List[Document]): List[Map[String, Any]] = BsonConverter.asMapList(documents)

  // ObjectId
  @deprecated("use new ObjectId(str) explicitly", "4.0.0")
  implicit def stringToObjectId(str: String): ObjectId = new ObjectId(str)

  implicit def documentToObjectId(doc: Document): ObjectId = {
    doc.getObjectId(DatabaseProvider.ObjectIdKey)
  }

}
