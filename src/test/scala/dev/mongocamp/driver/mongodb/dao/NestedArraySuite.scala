package dev.mongocamp.driver.mongodb.dao

import dev.mongocamp.driver.mongodb._
import dev.mongocamp.driver.mongodb.test.TestDatabase
import org.bson.BsonArray
import org.bson.BsonDocument
import org.bson.BsonInt32
import org.bson.BsonString
import org.bson.BsonValue
import org.mongodb.scala.Document
import scala.concurrent.duration._

case class NestedArrayLeaf(name: String, tags: List[String])

case class NestedArrayInner(x: Int, leaf: NestedArrayLeaf)

case class NestedArrayTwo(_id: Int, rows: List[List[NestedArrayInner]])

case class NestedArrayThree(_id: Int, cube: List[List[List[NestedArrayInner]]])

case class NestedArrayMixed(_id: Int, numbers: List[List[Int]], rows: List[List[NestedArrayInner]], direct: List[NestedArrayInner])

/** A document inside an array inside an array is read into the typed model of a DAO. */
class NestedArraySuite extends munit.FunSuite {

  override val munitTimeout: Duration = 5.minutes

  private val maxWait = 5.minutes

  private def array(values: BsonValue*): BsonArray = new BsonArray(java.util.Arrays.asList(values*))

  private def int(i: Int): BsonValue = new BsonInt32(i)

  private def inner(x: Int): BsonValue =
    new BsonDocument("x", int(x))
      .append("leaf", new BsonDocument("name", new BsonString(s"n$x")).append("tags", array(new BsonString("a"), new BsonString("b"))))

  private def root(id: Int, fields: (String, BsonValue)*): Document = {
    val bson = new BsonDocument("_id", int(id))
    fields.foreach(
      f => bson.append(f._1, f._2)
    )
    Document(bson)
  }

  private def leaf(x: Int): NestedArrayInner = NestedArrayInner(x, NestedArrayLeaf(s"n$x", List("a", "b")))

  private def withCollection[A](suffix: String, document: Document)(body: String => A): A = {
    val name = s"nested-array-$suffix"
    val raw  = new MongoDAO[Document](TestDatabase.provider, name) {}
    raw.drop().result(maxWait)
    try {
      raw.insertOne(document).result(maxWait)
      body(name)
    }
    finally raw.drop().result(maxWait)
  }

  test("a typed read of List[List[Inner]] converts the documents of the nested arrays") {
    withCollection("two", root(1, "rows" -> array(array(inner(1), inner(2)), array(inner(3))))) {
      name =>
        val dao = new MongoDAO[NestedArrayTwo](TestDatabase.provider, name) {}
        assertEquals(dao.find().result(maxWait), NestedArrayTwo(1, List(List(leaf(1), leaf(2)), List(leaf(3)))))
    }
  }

  test("a typed read of List[List[List[Inner]]] converts the documents of the deeper arrays") {
    withCollection("three", root(1, "cube" -> array(array(array(inner(1)), array(inner(2), inner(3))), array(array(inner(4)))))) {
      name =>
        val dao = new MongoDAO[NestedArrayThree](TestDatabase.provider, name) {}
        assertEquals(dao.find().result(maxWait), NestedArrayThree(1, List(List(List(leaf(1)), List(leaf(2), leaf(3))), List(List(leaf(4))))))
    }
  }

  test("a typed read of a model with List[List[Int]], List[List[Inner]] and List[Inner] stays correct") {
    val document = root(1, "numbers" -> array(array(int(1), int(2)), array(int(3))), "rows" -> array(array(inner(1))), "direct" -> array(inner(2), inner(3)))
    withCollection("mixed", document) {
      name =>
        val dao = new MongoDAO[NestedArrayMixed](TestDatabase.provider, name) {}
        assertEquals(dao.find().result(maxWait), NestedArrayMixed(1, List(List(1, 2), List(3)), List(List(leaf(1))), List(leaf(2), leaf(3))))
    }
  }
}
