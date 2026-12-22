package dev.mongocamp.driver.mongodb.operation

import dev.mongocamp.driver.mongodb._
import dev.mongocamp.driver.mongodb.bson.BsonConverter._
import dev.mongocamp.driver.mongodb.database.DatabaseProvider
import io.circe.Decoder
import org.bson.BsonValue
import org.mongodb.scala.bson.conversions.Bson
import org.mongodb.scala.bson.ObjectId
import org.mongodb.scala.model.Filters._
import org.mongodb.scala.ClientSession
import org.mongodb.scala.DistinctObservable
import org.mongodb.scala.Document
import org.mongodb.scala.FindObservable
import org.mongodb.scala.MongoCollection
import org.mongodb.scala.Observable
import scala.reflect.ClassTag

abstract class Search[A]()(implicit ct: ClassTag[A], decoder: Decoder[A]) extends Base[A] {

  protected def coll: MongoCollection[Document]

  private def limited(find: FindObservable[Document], limit: Int, skip: Int): FindObservable[Document] = {
    if (limit > 0 && limit != Int.MaxValue) {
      find.limit(limit).skip(skip)
    }
    else {
      find.skip(skip)
    }
  }

  def find(filter: Bson = Document(), sort: Bson = Document(), projection: Bson = Document(), limit: Int = 0, skip: Int = 0): Observable[A] = {
    limited(coll.find(filter).sort(sort).projection(projection), limit, skip).map(
      doc => documentToObject[A](doc, decoder)
    )
  }

  def findById(oid: ObjectId): Observable[A] = {
    find(equal(DatabaseProvider.ObjectIdKey, oid))
  }

  def find(name: String, value: Any): Observable[A] = {
    find(equal(name, toBson(value)))
  }

  def distinct[S <: Any](fieldName: String, filter: Bson = Document()): DistinctObservable[BsonValue] = {
    coll.distinct[BsonValue](fieldName, filter)
  }

  def distinctResult[S <: Any](fieldName: String, filter: Bson = Document()): Seq[S] = {
    distinct(fieldName, filter)
      .resultList()
      .map(
        v => fromBson(v).asInstanceOf[S]
      )
  }

  def findAggregated(pipeline: Seq[Bson], allowDiskUse: Boolean = false): Observable[A] = {
    val aggregateObservable = coll.aggregate(pipeline).allowDiskUse(allowDiskUse)
    aggregateObservable.map(decodeAggregated)
  }

  // the ClassTag makes `case a: A` a real runtime check: it only matches if A is Document or a supertype, otherwise the document is decoded
  private def decodeAggregated(doc: Document): A = doc match {
    case a: A => a
    case _    => documentToObject[A](doc, decoder)
  }

  private[mongodb] def findCursor(filter: Bson, sort: Bson, projection: Bson, batchSize: Int): Observable[A] = {
    coll
      .find(filter)
      .sort(sort)
      .projection(projection)
      .batchSize(batchSize)
      .map(
        doc => documentToObject[A](doc, decoder)
      )
  }

  private[mongodb] def aggregateCursor(pipeline: Seq[Bson], allowDiskUse: Boolean, batchSize: Int): Observable[A] = {
    coll
      .aggregate(pipeline)
      .allowDiskUse(allowDiskUse)
      .batchSize(batchSize)
      .map(decodeAggregated)
  }

  def find(session: ClientSession, filter: Bson, sort: Bson, projection: Bson, limit: Int, skip: Int): Observable[A] = {
    limited(coll.find(session, filter).sort(sort).projection(projection), limit, skip).map(
      doc => documentToObject[A](doc, decoder)
    )
  }

  def find(session: ClientSession, filter: Bson): Observable[A] =
    find(session, filter, Document(), Document(), 0, 0)

  def find(session: ClientSession): Observable[A] =
    find(session, Document(), Document(), Document(), 0, 0)

}
