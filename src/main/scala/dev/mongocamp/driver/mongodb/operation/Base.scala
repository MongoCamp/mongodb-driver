package dev.mongocamp.driver.mongodb.operation

import com.typesafe.scalalogging.LazyLogging
import dev.mongocamp.driver.mongodb._
import dev.mongocamp.driver.mongodb.bson.BsonConverter
import dev.mongocamp.driver.mongodb.database.MongoIndex
import dev.mongocamp.driver.mongodb.exception.MongoCampDecodingException
import io.circe.syntax._
import io.circe.Decoder
import org.mongodb.scala.bson.conversions.Bson
import org.mongodb.scala.model.CountOptions
import org.mongodb.scala.model.DropIndexOptions
import org.mongodb.scala.model.IndexOptions
import org.mongodb.scala.model.Indexes
import org.mongodb.scala.model.Sorts._
import org.mongodb.scala.Document
import org.mongodb.scala.ListIndexesObservable
import org.mongodb.scala.MongoCollection
import org.mongodb.scala.Observable
import org.mongodb.scala.SingleObservable
import scala.concurrent.duration.durationToPair
import scala.concurrent.duration.Duration
import scala.reflect.ClassTag

abstract class Base[A](implicit classTag: ClassTag[A]) extends LazyLogging {

  def documentToObject[A](document: Document, decoder: Decoder[A]): A = {
    // the method type parameter shadows the class-level A; the cast is safe because callers pass the DAO's own decoder
    decodeDocument(document, decoder.asInstanceOf[Decoder[Any]]).asInstanceOf[A]
  }

  private def decodeDocument(document: Document, decoder: Decoder[Any]): Any = {
    if (classTag.runtimeClass == classOf[Document]) {
      document
    }
    else {
      val helperMap = BsonConverter.asMap(document)
      decoder.decodeJson(helperMap.asJson) match {
        case Right(value) => value
        case Left(failure) =>
          throw new MongoCampDecodingException(
            s"Error decoding document to ${classTag.runtimeClass.getSimpleName}: ${failure.getMessage}",
            failure
          )
      }
    }
  }

  protected def coll: MongoCollection[Document]

  def count(filter: Bson = Document(), options: CountOptions = CountOptions()): Observable[Long] = {
    coll.countDocuments(filter, options)
  }

  def drop(): Observable[Unit] = coll.drop()

  def createIndexForField(fieldName: String, sortAscending: Boolean = true, options: IndexOptions = IndexOptions()): SingleObservable[String] = {
    if (sortAscending) {
      createIndex(ascending(fieldName), options)
    }
    else {
      createIndex(descending(fieldName), options)
    }
  }

  def createIndexForFieldWithName(fieldName: String, sortAscending: Boolean = true, name: String): SingleObservable[String] = {
    createIndexForField(fieldName, sortAscending, MongoIndex.indexOptionsWithName(Some(name)))
  }

  def createUniqueIndexForField(fieldName: String, sortAscending: Boolean = true, name: Option[String] = None): SingleObservable[String] = {
    createIndexForField(fieldName, sortAscending, MongoIndex.indexOptionsWithName(name).unique(true))
  }

  def createHashedIndexForField(fieldName: String, options: IndexOptions = IndexOptions()): SingleObservable[String] = {
    createIndex(Indexes.hashed(fieldName), options)
  }

  def createTextIndexForField(fieldName: String, options: IndexOptions = IndexOptions()): SingleObservable[String] = {
    createIndex(Indexes.text(fieldName), options)
  }

  def createExpiringIndexForField(
    fieldName: String,
    duration: Duration,
    sortAscending: Boolean = true,
    name: Option[String] = None
  ): SingleObservable[String] = {
    createIndexForField(fieldName, sortAscending, MongoIndex.indexOptionsWithName(name).expireAfter(duration._1, duration._2))
  }

  def createIndex(key: Bson, options: IndexOptions = IndexOptions()): SingleObservable[String] = coll.createIndex(key, options)

  def dropIndexForName(name: String, options: DropIndexOptions = new DropIndexOptions()): SingleObservable[Unit] = {
    coll.dropIndex(name, options)
  }

  def dropIndex(keys: Bson, options: DropIndexOptions = new DropIndexOptions()): SingleObservable[Unit] = {
    coll.dropIndex(keys, options)
  }

  // the index documents keep the order of `key` and `weights` (the default codec decodes them into a hash ordered `Map`)
  def listIndexes: ListIndexesObservable[Map[String, Any]] = coll.withCodecRegistry(MongoIndex.orderedMapCodecRegistry(coll.codecRegistry)).listIndexes[Map[String, Any]]()

  def indexList(): List[MongoIndex] = MongoIndex.convertIndexesObservable(coll.listIndexes[Document]())

  def indexForName(name: String): Option[MongoIndex] = indexList().find(_.name.equals(name))

  def hasIndexForField(fieldName: String): Boolean = indexList().exists(
    index => index.fields.contains(fieldName)
  )

}
