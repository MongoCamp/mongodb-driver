package dev.mongocamp.driver.mongodb.operation

import dev.mongocamp.driver.mongodb._
import dev.mongocamp.driver.mongodb.database.DatabaseProvider.CollectionSeparator
import dev.mongocamp.driver.mongodb.database.MongoIndex
import dev.mongocamp.driver.mongodb.test.TestDatabase
import munit.FunSuite
import org.mongodb.scala.bson.collection.immutable.Document
import org.mongodb.scala.model.IndexOptions
import org.mongodb.scala.model.Indexes
import scala.jdk.CollectionConverters._

// fix round 4, M3 and M7: MongoIndex keeps the index key order on both read paths (indexList() and convertIndexDocumentsToMongoIndexList)
class MongoIndexOrderSuite extends FunSuite {

  private val schema = "mongocamp-unit-test"

  private def dao(name: String) = TestDatabase.provider.dao(s"$schema$CollectionSeparator$name")

  private def withCollection[A](names: String*)(body: => A): A = {
    names.foreach(
      n => dao(n).drop().result()
    )
    try body
    finally
      names.foreach(
        n => dao(n).drop().result()
      )
  }

  // the index document as the server returns it (BsonDocument keeps the order)
  private def rawIndex(collection: String, indexName: String): org.bson.BsonDocument =
    dao(collection).collection
      .listIndexes[Document]()
      .resultList()
      .map(_.toBsonDocument)
      .find(_.getString("name").getValue == indexName)
      .getOrElse(fail(s"index $indexName not found on $collection"))

  private def keyOrder(document: org.bson.BsonDocument): List[String] = document.entrySet().asScala.toList.map(_.getKey)

  private def viaConvert(collection: String, indexName: String): MongoIndex =
    MongoIndex.convertIndexDocumentsToMongoIndexList(dao(collection).listIndexes).find(_.name == indexName).getOrElse(fail(s"index $indexName not converted"))

  private def viaIndexList(collection: String, indexName: String): MongoIndex =
    dao(collection).indexList().find(_.name == indexName).getOrElse(fail(s"index $indexName not in indexList()"))

  // ---- M3: keys order of a compound index with more than four fields

  private val eightFields = List("kilo", "bravo", "yankee", "delta", "quebec", "alpha", "mike", "echo")

  test("MongoIndex keys and fields keep the key order of an 8-field index, from indexList() and from convertIndexDocumentsToMongoIndexList") {
    withCollection("fix4_idx_order") {
      dao("fix4_idx_order").insertOne(Document("kilo" -> 1)).result()
      dao("fix4_idx_order")
        .createIndex(
          Indexes.compoundIndex(
            eightFields.map(
              f => Indexes.ascending(f)
            )*
          ),
          IndexOptions().name("eight_idx")
        )
        .result()
      val serverOrder = keyOrder(rawIndex("fix4_idx_order", "eight_idx").getDocument("key"))
      assertEquals(serverOrder, eightFields, "the server keeps the creation order")

      val fromIndexList = viaIndexList("fix4_idx_order", "eight_idx")
      assertEquals(fromIndexList.keys.keys.toList, serverOrder, "indexList().keys")
      assertEquals(fromIndexList.fields, serverOrder, "indexList().fields")

      val converted = viaConvert("fix4_idx_order", "eight_idx")
      assertEquals(converted.keys.keys.toList, serverOrder, "convertIndexDocumentsToMongoIndexList(listIndexes).keys")
      assertEquals(converted.fields, serverOrder, "convertIndexDocumentsToMongoIndexList(listIndexes).fields")
    }
  }

  // ---- M3: weights order of a text index with more than four weighted fields

  private val sixTextFields = List("tango", "charlie", "xray", "golf", "lima", "foxtrot")

  test("MongoIndex weights and fields keep the server's weights order of a 6-field text index, from both read paths") {
    withCollection("fix4_text_order") {
      dao("fix4_text_order").insertOne(Document("tango" -> "x")).result()
      dao("fix4_text_order")
        .createIndex(
          Indexes.compoundIndex(
            sixTextFields.map(
              f => Indexes.text(f)
            )*
          ),
          IndexOptions().name("six_text")
        )
        .result()
      val serverWeights = keyOrder(rawIndex("fix4_text_order", "six_text").getDocument("weights"))
      assertEquals(serverWeights.toSet, sixTextFields.toSet)

      val fromIndexList = viaIndexList("fix4_text_order", "six_text")
      assertEquals(fromIndexList.weights.keys.toList, serverWeights, "indexList().weights")
      assertEquals(fromIndexList.fields, serverWeights, "indexList().fields")

      val converted = viaConvert("fix4_text_order", "six_text")
      assertEquals(converted.weights.keys.toList, serverWeights, "convertIndexDocumentsToMongoIndexList(listIndexes).weights")
      assertEquals(converted.fields, serverWeights, "convertIndexDocumentsToMongoIndexList(listIndexes).fields")
    }
  }

  // ---- M7: compound text index with a normal field before or after the text field

  test("MongoIndex fields of a text index {a: 1, t: text} list a, then t") {
    withCollection("fix4_text_lead") {
      dao("fix4_text_lead").insertOne(Document("a" -> 1, "t" -> "x")).result()
      dao("fix4_text_lead").createIndex(Indexes.compoundIndex(Indexes.ascending("a"), Indexes.text("t")), IndexOptions().name("a_t_text")).result()
      assertEquals(viaIndexList("fix4_text_lead", "a_t_text").fields, List("a", "t"), "indexList()")
      assertEquals(viaConvert("fix4_text_lead", "a_t_text").fields, List("a", "t"), "convertIndexDocumentsToMongoIndexList")
    }
  }

  test("MongoIndex fields of a text index {t: text, z: 1} list t, then z") {
    withCollection("fix4_text_trail") {
      dao("fix4_text_trail").insertOne(Document("t" -> "x", "z" -> 1)).result()
      dao("fix4_text_trail").createIndex(Indexes.compoundIndex(Indexes.text("t"), Indexes.ascending("z")), IndexOptions().name("t_z_text")).result()
      assertEquals(viaIndexList("fix4_text_trail", "t_z_text").fields, List("t", "z"), "indexList()")
      assertEquals(viaConvert("fix4_text_trail", "t_z_text").fields, List("t", "z"), "convertIndexDocumentsToMongoIndexList")
    }
  }
}
