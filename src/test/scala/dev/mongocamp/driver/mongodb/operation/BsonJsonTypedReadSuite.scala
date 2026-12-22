package dev.mongocamp.driver.mongodb.operation

import dev.mongocamp.driver.mongodb._
import dev.mongocamp.driver.mongodb.json.BsonJsonFixtures
import dev.mongocamp.driver.mongodb.test.TestDatabase
import io.circe.Decoder
import java.util.Date
import org.mongodb.scala.model.Sorts
import org.mongodb.scala.Document

final case class TypedReadInner(city: String, zip: Option[String], geo: List[Double])

final case class TypedReadItem(
  _id: Int,
  name: String,
  count: Long,
  score: Double,
  active: Boolean,
  created: Date,
  nickname: Option[String],
  tags: List[String],
  inner: TypedReadInner,
  attributes: Map[String, Int]
)

/** Task 10b: a typed read of 5 000 documents through a DAO equals the result of the old path (copy of `asMap` + `encodeMapStringAny` decoded with the DAO
  * decoder). Compiles against the old code, so it is a characterization before and a guard after the change.
  */
class BsonJsonTypedReadSuite extends munit.FunSuite {

  private val collectionName = "bson-json-typed-read-test"

  object TypedDAO extends MongoDAO[TypedReadItem](TestDatabase.provider, collectionName)

  object UntypedDAO extends MongoDAO[Document](TestDatabase.provider, collectionName)

  private def item(i: Int): TypedReadItem = TypedReadItem(
    _id = i,
    name = s"name $i",
    count = i.toLong * 1000003L,
    score = i / 7.0,
    active = i % 2 == 0,
    created = new Date(1714557600000L + i * 1000L - (if (i % 5 == 0) 2000000000000L else 0L)),
    nickname = if (i % 3 == 0) None else Some(s"nick$i"),
    tags = (0 until (i % 4))
      .map(
        n => s"tag$n"
      )
      .toList,
    inner = TypedReadInner(s"city${i % 50}", if (i % 2 == 0) Some(s"${1000 + i}") else None, List(i / 3.0, -i / 5.0)),
    attributes = (0 until (i % 6))
      .map(
        n => s"attr$n" -> (i + n)
      )
      .toMap
  )

  private val items: Seq[TypedReadItem] = (1 to 5000).map(item)

  override def beforeAll(): Unit = {
    TypedDAO.drop().result()
    TypedDAO.insertMany(items).result()
  }

  override def afterAll(): Unit = TypedDAO.drop().result()

  test("a typed read of 5 000 documents equals the old path") {
    val decoder = implicitly[Decoder[TypedReadItem]]
    val typed   = TypedDAO.find(sort = Sorts.ascending("_id")).resultList()
    val raw     = UntypedDAO.find(sort = Sorts.ascending("_id")).resultList()
    assertEquals(typed.size, 5000)
    assertEquals(raw.size, 5000)
    val old = raw.map {
      document =>
        decoder.decodeJson(BsonJsonFixtures.oldDocumentToJson(document.toBsonDocument)) match {
          case Right(value)  => value
          case Left(failure) => fail(s"old path failed to decode $document: ${failure.getMessage}")
        }
    }
    assertEquals(typed, old)
  }

  test("a typed read of 5 000 documents returns the stored objects") {
    val typed = TypedDAO.find(sort = Sorts.ascending("_id")).resultList()
    assertEquals(typed, items.toList)
  }

  test("a typed read through documentToObject equals the old path for a single document") {
    val decoder  = implicitly[Decoder[TypedReadItem]]
    val document = UntypedDAO.find(Document("_id" -> 77)).result()
    val expected = decoder.decodeJson(BsonJsonFixtures.oldDocumentToJson(document.toBsonDocument)).toOption.get
    assertEquals(TypedDAO.documentToObject[TypedReadItem](document, decoder), expected)
  }
}
