package dev.mongocamp.driver.mongodb.dao

import dev.mongocamp.driver.mongodb._
import dev.mongocamp.driver.mongodb.exception.MongoCampDecodingException
import dev.mongocamp.driver.mongodb.test.TestDatabase
import org.bson.types.Decimal128
import org.bson.types.ObjectId
import org.bson.BsonArray
import org.bson.BsonDateTime
import org.bson.BsonDecimal128
import org.bson.BsonDocument
import org.bson.BsonInt32
import org.bson.BsonInt64
import org.bson.BsonObjectId
import org.bson.BsonString
import org.bson.BsonType
import org.bson.BsonValue
import org.mongodb.scala.Document
import scala.concurrent.duration._
import scala.jdk.CollectionConverters._

case class WithDocuments(_id: Int, doc: Document, docs: List[Document], opt: Option[Document])

/** A `Document` field of a case class is read from the JSON object the library writes (typed read of a DAO). */
class DocumentFieldDaoSuite extends munit.FunSuite {

  override val munitTimeout: Duration = 5.minutes

  private val maxWait = 5.minutes

  private val collectionName = "document_field_dao"

  private def array(values: BsonValue*): BsonArray = new BsonArray(values.asJava)

  private def nested: BsonDocument =
    new BsonDocument("s", new BsonString("x")).append("i", new BsonInt32(1)).append("n", new BsonDocument("l", array(new BsonInt32(1), new BsonInt32(2))))

  private def withCollection[A](documents: Document*)(body: MongoDAO[WithDocuments] => A): A = {
    val raw = new MongoDAO[Document](TestDatabase.provider, collectionName) {}
    raw.drop().result(maxWait)
    try {
      documents.foreach(
        d => raw.insertOne(d).result(maxWait)
      )
      body(new MongoDAO[WithDocuments](TestDatabase.provider, collectionName) {})
    }
    finally raw.drop().result(maxWait)
  }

  test("a typed read converts Document, List[Document] and Option[Document] fields") {
    val written = Document(
      new BsonDocument("_id", new BsonInt32(1))
        .append("doc", nested)
        .append("docs", array(nested, new BsonDocument("a", new BsonInt32(2))))
        .append("opt", nested)
    )
    withCollection(written) {
      dao =>
        val read = dao.find("_id", 1).result(maxWait)
        assertEquals(read.doc, Document(nested))
        assertEquals(read.docs.size, 2)
        assertEquals(read.docs.head, Document(nested))
        assertEquals(read.docs(1), Document(new BsonDocument("a", new BsonInt32(2))))
        assertEquals(read.opt, Some(Document(nested)))
    }
  }

  test("a missing optional Document field is read as None") {
    val written = Document(new BsonDocument("_id", new BsonInt32(2)).append("doc", nested).append("docs", array()))
    withCollection(written) {
      dao =>
        val read = dao.find("_id", 2).result(maxWait)
        assertEquals(read.doc, Document(nested))
        assertEquals(read.docs, Nil)
        assertEquals(read.opt, None)
    }
  }

  test("a Document of the model is written by insertOne and read back with nested ObjectId and Date as strings") {
    val value = WithDocuments(
      5,
      Document("n" -> Document("oid" -> new ObjectId("507f1f77bcf86cd799439011"), "at" -> new java.util.Date(0L), "s" -> "x")),
      List(Document("i" -> 1)),
      None
    )
    withCollection() {
      dao =>
        dao.insertOne(value).result(maxWait)
        val read = dao.find("_id", 5).result(maxWait)
        val n    = read.doc.toBsonDocument.get("n").asDocument()
        assertEquals(n.get("oid"), new BsonString("507f1f77bcf86cd799439011"))
        assertEquals(n.get("at"), new BsonString("1970-01-01T00:00:00Z"))
        assertEquals(n.get("s"), new BsonString("x"))
        assertEquals(read.docs, List(Document("i" -> 1)))
        assertEquals(read.opt, None)
    }
  }

  test("characterization: a typed read and replaceOne change the BSON types of a Document field") {
    val typed = new BsonDocument("oid", new BsonObjectId(new ObjectId("507f1f77bcf86cd799439011")))
      .append("at", new BsonDateTime(0L))
      .append("l", new BsonInt64(5L))
      .append("dec", new BsonDecimal128(new Decimal128(new java.math.BigDecimal("1.50"))))
    val written = Document(new BsonDocument("_id", new BsonInt32(3)).append("doc", typed).append("docs", array()))
    withCollection(written) {
      dao =>
        val raw    = new MongoDAO[Document](TestDatabase.provider, collectionName) {}
        val read   = dao.find("_id", 3).result(maxWait)
        val before = raw.find("_id", 3).result(maxWait).toBsonDocument.get("doc").asDocument()
        assertEquals(before.get("oid").getBsonType, BsonType.OBJECT_ID)
        assertEquals(before.get("at").getBsonType, BsonType.DATE_TIME)
        assertEquals(before.get("l").getBsonType, BsonType.INT64)
        assertEquals(before.get("dec").getBsonType, BsonType.DECIMAL128)
        dao.replaceOne(read).result(maxWait)
        val after = raw.find("_id", 3).result(maxWait).toBsonDocument.get("doc").asDocument()
        // ObjectId and Date are strings after the typed read, Int64 is Int32 (the value fits), Decimal128 1.50 is kept
        assertEquals(after.get("oid").getBsonType, BsonType.STRING)
        assertEquals(after.get("at").getBsonType, BsonType.STRING)
        assertEquals(after.get("l").getBsonType, BsonType.INT32)
        assertEquals(after.get("dec").getBsonType, BsonType.DECIMAL128)
    }
  }

  test("a List[Document] with an element that is no object fails with MongoCampDecodingException") {
    val written = Document(new BsonDocument("_id", new BsonInt32(4)).append("doc", nested).append("docs", array(nested, new BsonInt32(1))))
    withCollection(written) {
      dao =>
        intercept[MongoCampDecodingException](dao.find("_id", 4).resultList())
    }
  }
}
