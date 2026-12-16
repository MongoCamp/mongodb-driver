package dev.mongocamp.driver.mongodb.database

import com.typesafe.scalalogging.LazyLogging
import dev.mongocamp.driver.mongodb.operation.ObservableIncludes
import java.util.concurrent.TimeUnit
import java.util.Date
import org.mongodb.scala.model.IndexOptions
import org.mongodb.scala.ListIndexesObservable
import scala.concurrent.duration.Duration

case class MongoIndex(
  name: String,
  fields: List[String],
  unique: Boolean,
  version: Int,
  namespace: String,
  keys: Map[String, Any],
  weights: Map[String, Any],
  expire: Boolean,
  expireAfterSeconds: Long,
  text: Boolean,
  fetched: Date,
  map: Map[String, Any]
)

object MongoIndex extends ObservableIncludes with LazyLogging {

  def indexOptionsWithName(name: Option[String]): IndexOptions = {
    if (name.isDefined) {
      IndexOptions().name(name.get)
    }
    else {
      IndexOptions()
    }
  }

  def hasIndexForFieldWithName(listIndexesObservable: ListIndexesObservable[Map[String, Any]], fieldName: String, maxWait: Int): Boolean = {
    hasIndexForFieldWithName(listIndexesObservable, fieldName, Duration(maxWait, TimeUnit.SECONDS))
  }

  def hasIndexForFieldWithName(
    listIndexesObservable: ListIndexesObservable[Map[String, Any]],
    fieldName: String,
    maxWait: Duration = DefaultMaxWaitDuration
  ): Boolean = {
    hasIndexForFieldInDocuments(listIndexesObservable.resultList(maxWait), fieldName)
  }

  def convertIndexDocumentsToMongoIndexList(listIndexesObservable: ListIndexesObservable[Map[String, Any]], maxWait: Int): List[MongoIndex] = {
    convertIndexDocumentsToMongoIndexList(listIndexesObservable, Duration(maxWait, TimeUnit.SECONDS))
  }

  def convertIndexDocumentsToMongoIndexList(
    listIndexesObservable: ListIndexesObservable[Map[String, Any]],
    maxWait: Duration = DefaultMaxWaitDuration
  ): List[MongoIndex] = convertIndexDocuments(listIndexesObservable.resultList(maxWait))

  private[database] def hasIndexForFieldInDocuments(docs: => Seq[Map[String, Any]], fieldName: String): Boolean =
    convertIndexDocuments(docs).exists(_.fields.contains(fieldName))

  private[database] def convertIndexDocuments(docs: => Seq[Map[String, Any]]): List[MongoIndex] = {
    docs.map(
      indexOptions =>
        MongoIndex(
          indexOptions("name").toString,
          if (indexOptions.contains("textIndexVersion"))
            indexOptions.getOrElse("weights", Map()).asInstanceOf[Map[String, _]].keys.toList
          else
            indexOptions.getOrElse("key", Map.empty[String, Any]).asInstanceOf[Map[String, _]].keys.toList,
          indexOptions.getOrElse("unique", indexOptions("name").toString.equalsIgnoreCase("_id_")).asInstanceOf[Boolean],
          indexOptions.getOrElse("v", -1).asInstanceOf[Int],
          indexOptions.getOrElse("ns", "").toString,
          indexOptions.getOrElse("key", Map.empty[String, Any]).asInstanceOf[Map[String, _]],
          indexOptions.getOrElse("weights", Map()).asInstanceOf[Map[String, _]],
          indexOptions.contains("expireAfterSeconds"),
          indexOptions.getOrElse("expireAfterSeconds", -1).toString.toLong,
          indexOptions.contains("textIndexVersion"),
          new Date(),
          indexOptions
        )
    ).toList
  }

}
