package dev.mongocamp.driver.mongodb.json

import org.bson.BsonDocument
import org.bson.BsonValue
import scala.jdk.CollectionConverters._

/** Task 10b (RED until `BsonJson` exists): the direct BSON to JSON conversion equals the old `asMap` + `encodeMapStringAny` path. Needs the seam
  * `private[mongodb] object BsonJson { def toJson(value: org.bson.BsonValue): io.circe.Json }` in package `dev.mongocamp.driver.mongodb.json`.
  */
class BsonJsonSuite extends munit.FunSuite {
  import BsonJsonFixtures._

  private lazy val generated: Vector[BsonDocument] = generatedDocuments()

  test("the corpus has 30 documents and the generator 500 deterministic ones") {
    assertEquals(corpus.size, 30)
    assertEquals(generated.size, 500)
    assertEquals(generatedDocuments().map(_.toJson), generated.map(_.toJson))
  }

  corpus.foreach {
    case (name, document) =>
      test(s"toJson equals the old path for '$name'") {
        assertEquals(canonical(BsonJson.toJson(document)), canonical(oldDocumentToJson(document)))
      }
  }

  test("toJson equals the old path for 500 generated documents") {
    generated.zipWithIndex.foreach {
      case (document, index) =>
        assertEquals(canonical(BsonJson.toJson(document)), canonical(oldDocumentToJson(document)), s"generated document $index: ${document.toJson}")
    }
  }

  test("object keys are in document order for the corpus") {
    corpus.foreach {
      case (name, document) =>
        assertEquals(jsonShape(BsonJson.toJson(document)), bsonShape(document), name)
    }
  }

  test("object keys are in document order for 500 generated documents") {
    generated.zipWithIndex.foreach {
      case (document, index) =>
        assertEquals(jsonShape(BsonJson.toJson(document)), bsonShape(document), s"generated document $index")
    }
  }

  test("every non-container value of the corpus converts like encodeAnyToJson(fromBson(value))") {
    corpus.foreach {
      case (name, document) =>
        document.entrySet().asScala.foreach {
          e =>
            val value: BsonValue = e.getValue
            if (!value.isDocument && !value.isArray) {
              assertEquals(canonical(BsonJson.toJson(value)), canonical(oldValueToJson(value)), s"$name ${e.getKey}")
            }
        }
    }
  }

  test("a top level array of scalars converts like encodeAnyToJson(fromBson(array))") {
    val scalars = corpus(24)._2.get("a")
    assertEquals(canonical(BsonJson.toJson(scalars)), canonical(oldValueToJson(scalars)))
  }

  test("decimal128 NaN, Infinity and negative zero throw like the old path (ArithmeticException)") {
    unconvertibleDecimals.foreach {
      case (name, value) =>
        intercept[ArithmeticException](BsonJson.toJson(value))
        intercept[ArithmeticException](oldDocumentToJson(new BsonDocument("v", value)))
        intercept[ArithmeticException](BsonJson.toJson(new BsonDocument("v", value)))
        assert(name.nonEmpty)
    }
  }

  test("quirk, kept bug-compatible: a document inside an array inside an array converts like the old path (an object with the field underlying holding BsonDocument.toString)") {
    assertEquals(canonical(BsonJson.toJson(quirkDocument)), canonical(oldDocumentToJson(quirkDocument)))
  }

  quirkDocuments.foreach {
    case (name, document) =>
      test(s"quirk, kept bug-compatible: $name converts like the old path") {
        assertEquals(canonical(BsonJson.toJson(document)), canonical(oldDocumentToJson(document)))
      }
  }

  test("a top level array with a document inside converts like the old path") {
    assertEquals(canonical(BsonJson.toJson(quirkArray)), canonical(oldValueToJson(quirkArray)))
  }
}
