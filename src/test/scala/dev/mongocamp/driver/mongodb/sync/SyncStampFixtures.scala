package dev.mongocamp.driver.mongodb.sync

import dev.mongocamp.driver.mongodb._
import dev.mongocamp.driver.mongodb.database.DatabaseProvider
import org.mongodb.scala.bson.collection.immutable.Document
import org.mongodb.scala.bson.BsonString
import org.mongodb.scala.bson.ObjectId
import org.mongodb.scala.model.Filters.exists
import scala.jdk.CollectionConverters._

// shared helpers of the stamping and re-read suites of Task 11 (no production seams)
object SyncStampFixtures {

  val IdCollection     = "sync-test-m5-id"
  val CustomCollection = "sync-test-m5-custom"
  val ReferenceName    = "sync-test-m5-reference"

  def newSyncer(): MongoSyncer = MongoSyncer.fromPath(sourceConfigPath = "unit.test.mongo", targetConfigPath = "unit.test.mongo.local")

  def reset(syncer: MongoSyncer, names: String*): Unit =
    names.foreach(
      name => {
        syncer.source.collection(name).drop().result()
        syncer.target.collection(name).drop().result()
      }
    )

  def numbered(from: Int, to: Int, tag: String = "v"): Seq[Document] =
    (from to to).map(
      i => Document("_id" -> new ObjectId(), "n" -> i, "tag" -> tag)
    )

  def customDoc(customId: String, value: String): Document =
    Document("_id" -> new ObjectId(), "customId" -> BsonString(customId), "value" -> BsonString(value))

  def insert(db: DatabaseProvider, name: String, docs: Seq[Document]): Unit =
    if (docs.nonEmpty) db.collection(name).insertMany(docs).result()

  private def withoutStamps(doc: Document): Document =
    doc - MongoSyncOperation.SyncColumnLastSync - MongoSyncOperation.SyncColumnLastUpdate

  // all documents of the collection without the stamp columns, ordered by the field `n`
  def numberedDocs(db: DatabaseProvider, name: String): Seq[Document] =
    db.dao(name).find().resultList().map(withoutStamps).sortBy(_("n").asInt32().getValue)

  // (customId, value) of all documents, ordered by customId
  def customPairs(db: DatabaseProvider, name: String): List[(String, String)] =
    db.dao(name)
      .find()
      .resultList()
      .map(
        d => (d("customId").asString().getValue, d("value").asString().getValue)
      )
      .toList
      .sorted

  def stampedCount(db: DatabaseProvider, name: String): Long =
    db.collection(name).countDocuments(exists(MongoSyncOperation.SyncColumnLastSync)).result()

  def stampedNumbers(db: DatabaseProvider, name: String): Set[Int] =
    db.dao(name).find(exists(MongoSyncOperation.SyncColumnLastSync)).resultList().map(_("n").asInt32().getValue).toSet

  def stampedCustomIds(db: DatabaseProvider, name: String): Set[String] =
    db.dao(name).find(exists(MongoSyncOperation.SyncColumnLastSync)).resultList().map(_("customId").asString().getValue).toSet

  def toList[T](queue: java.util.concurrent.ConcurrentLinkedQueue[T]): List[T] = queue.asScala.toList
}
