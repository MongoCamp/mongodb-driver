package dev.mongocamp.driver.mongodb.database

import com.typesafe.scalalogging.LazyLogging
import dev.mongocamp.driver.mongodb.bson.BsonConverter
import dev.mongocamp.driver.mongodb.operation.ObservableIncludes
import java.util.concurrent.TimeUnit
import java.util.Date
import org.bson.codecs.configuration.CodecRegistries
import org.bson.codecs.configuration.CodecRegistry
import org.bson.codecs.BsonDocumentCodec
import org.bson.codecs.Codec
import org.bson.codecs.DecoderContext
import org.bson.codecs.EncoderContext
import org.bson.BsonArray
import org.bson.BsonDocument
import org.bson.BsonReader
import org.bson.BsonValue
import org.bson.BsonWriter
import org.mongodb.scala.bson.collection.immutable.Document
import org.mongodb.scala.model.IndexOptions
import org.mongodb.scala.ListIndexesObservable
import scala.collection.immutable.ListMap
import scala.concurrent.duration.Duration
import scala.jdk.CollectionConverters._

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

  /** Converts the index documents of `listIndexes`. `dao.listIndexes` decodes them keeping the order of `key` and `weights`; a `Map` that already lost its
    * order (a plain Scala `Map` above four entries, for example from a collection with another codec registry) cannot be restored, use `indexList()` then.
    */
  def convertIndexDocumentsToMongoIndexList(
    listIndexesObservable: ListIndexesObservable[Map[String, Any]],
    maxWait: Duration = DefaultMaxWaitDuration
  ): List[MongoIndex] = convertIndexDocuments(listIndexesObservable.resultList(maxWait))

  /** Reads the indexes from documents: the `key` and `weights` documents keep the order of the index (a plain `Map` loses it above four fields). */
  def convertIndexesObservable(listIndexesObservable: ListIndexesObservable[Document], maxWait: Duration = DefaultMaxWaitDuration): List[MongoIndex] =
    readIndexDocuments(listIndexesObservable, maxWait).map(_._1)

  // the indexes with the documents as the server returned them (for values that must keep their exact BSON form, e.g. the partial filter)
  private[mongodb] def readIndexDocuments(
    listIndexesObservable: ListIndexesObservable[Document],
    maxWait: Duration = DefaultMaxWaitDuration
  ): List[(MongoIndex, Document)] = {
    val documents = listIndexesObservable.resultList(maxWait)
    convertIndexDocuments(
      documents.map(
        d => orderedMap(d.toBsonDocument)
      )
    ).zip(documents)
  }

  // documents become ListMaps (recursively), so every document of the index keeps its order
  private[database] def orderedMap(document: BsonDocument): Map[String, Any] =
    ListMap.from(
      document
        .entrySet()
        .asScala
        .toList
        .map(
          e => e.getKey -> orderedValue(e.getValue)
        )
    )

  private def orderedValue(value: BsonValue): Any = value match {
    case d: BsonDocument => orderedMap(d)
    case a: BsonArray    => a.getValues.asScala.toList.map(orderedValue)
    case other           => BsonConverter.fromBson(other)
  }

  // decodes index documents into order keeping maps, used by `listIndexes` (the default codec decodes into a hash ordered `Map`)
  private[mongodb] object OrderedMapCodec extends Codec[Map[String, Any]] {
    private val documentCodec = new BsonDocumentCodec()

    override def decode(reader: BsonReader, decoderContext: DecoderContext): Map[String, Any] = orderedMap(documentCodec.decode(reader, decoderContext))

    override def encode(writer: BsonWriter, value: Map[String, Any], encoderContext: EncoderContext): Unit =
      documentCodec.encode(writer, BsonConverter.toBson(value).asDocument(), encoderContext)

    override def getEncoderClass: Class[Map[String, Any]] = classOf[Map[String, Any]]
  }

  private[mongodb] def orderedMapCodecRegistry(registry: CodecRegistry): CodecRegistry =
    CodecRegistries.fromRegistries(CodecRegistries.fromCodecs(OrderedMapCodec), registry)

  private[database] def hasIndexForFieldInDocuments(docs: => Seq[Map[String, Any]], fieldName: String): Boolean =
    convertIndexDocuments(docs).exists(_.fields.contains(fieldName))

  // the key fields in key order; a text index stores its text fields as `_fts`/`_ftsx`, its fields come from `weights` at that place
  private def indexFields(indexOptions: Map[String, Any]): List[String] = {
    val keyFields = indexOptions.getOrElse("key", Map.empty[String, Any]).asInstanceOf[Map[String, ?]].keys.toList
    if (indexOptions.contains("textIndexVersion")) {
      val textFields = indexOptions.getOrElse("weights", Map()).asInstanceOf[Map[String, ?]].keys.toList
      if (keyFields.contains("_fts"))
        keyFields.flatMap {
          case "_fts"  => textFields
          case "_ftsx" => Nil
          case field   => List(field)
        }
      else textFields
    }
    else keyFields
  }

  private[database] def convertIndexDocuments(docs: => Seq[Map[String, Any]]): List[MongoIndex] = {
    docs
      .map(
        indexOptions =>
          MongoIndex(
            indexOptions("name").toString,
            indexFields(indexOptions),
            indexOptions.getOrElse("unique", indexOptions("name").toString.equalsIgnoreCase("_id_")) match {
              case b: Boolean => b
              case n: Number  => n.doubleValue() != 0
              case _          => false
            },
            indexOptions.getOrElse("v", -1).asInstanceOf[Int],
            indexOptions.getOrElse("ns", "").toString,
            indexOptions.getOrElse("key", Map.empty[String, Any]).asInstanceOf[Map[String, ?]],
            indexOptions.getOrElse("weights", Map()).asInstanceOf[Map[String, ?]],
            indexOptions.contains("expireAfterSeconds"),
            indexOptions.getOrElse("expireAfterSeconds", -1).toString.toLong,
            indexOptions.contains("textIndexVersion"),
            new Date(),
            indexOptions
          )
      )
      .toList
  }

}
