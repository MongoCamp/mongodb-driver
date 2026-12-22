package dev.mongocamp.driver.mongodb

import dev.mongocamp.driver.mongodb.database.DatabaseProvider
import dev.mongocamp.driver.DocumentIncludes
import munit.FunSuite
import org.apache.lucene.search.MatchAllDocsQuery
import org.bson.types.ObjectId
import org.mongodb.scala.documentToUntypedDocument
import org.mongodb.scala.Document

class DocumentIncludesSuite extends FunSuite with DocumentIncludes {

  test("mapToBson should convert Map to Bson") {
    val map  = Map("key" -> "value")
    val bson = mapToBson(map)
    assert(bson.isInstanceOf[Document])
    assertEquals(bson.toBsonDocument.toJson(), "{\"key\": \"value\"}")
    assertEquals(bson.asInstanceOf[Document].getString("key"), "value")
  }

  test("luceneQueryBson should convert Lucene Query to Bson") {
    val query = MatchAllDocsQuery.INSTANCE
    val bson  = luceneQueryBson(query)
    assert(bson.isInstanceOf[Document])
  }

  test("documentFromJavaMap should convert java.util.Map to Document") {
    val javaMap = new java.util.HashMap[String, Any]()
    javaMap.put("key", "value")
    val document = documentFromJavaMap(javaMap)
    assert(document.isInstanceOf[Document])
    assertEquals(document.toBsonDocument.toJson(), "{\"key\": \"value\"}")
    assertEquals(document.getString("key"), "value")
  }

  test("documentFromMutableMap should convert mutable.Map to Document") {
    val mutableMap: scala.collection.mutable.Map[String, Any] = scala.collection.mutable.Map("key" -> "value")
    val document                                              = documentFromMutableMap(mutableMap)
    assert(document.isInstanceOf[Document])
    assertEquals(document.toBsonDocument.toJson(), "{\"key\": \"value\"}")
    assertEquals(document.getString("key"), "value")
  }

  test("documentFromScalaMap should convert Map to Document") {
    val map      = Map("key" -> "value")
    val document = documentFromScalaMap(map)
    assert(document.isInstanceOf[Document])
    assertEquals(document.toBsonDocument.toJson(), "{\"key\": \"value\"}")
    assertEquals(document.getString("key"), "value")
  }

  test("documentFromDocument should convert org.bson.Document to Document") {
    val bsonDoc  = new org.bson.Document("key", "value")
    val document = documentFromDocument(bsonDoc)
    assert(document.isInstanceOf[Document])
    assertEquals(document.toBsonDocument.toJson(), "{\"key\": \"value\"}")
    assertEquals(document.getString("key"), "value")
  }

  test("mapFromDocument should convert Document to Map") {
    val document = Document("key" -> "value")
    val map      = mapFromDocument(document)
    assert(map.isInstanceOf[Map[?, ?]])
    assertEquals(map("key"), "value")
  }

  test("mapListFromDocuments should convert List of Documents to List of Maps") {
    val documents = List(Document("key" -> "value"))
    val mapList   = mapListFromDocuments(documents)
    assert(mapList.isInstanceOf[List[?]])
    assertEquals(mapList.head("key"), "value")
  }

  test("stringToObjectId should convert String to ObjectId") {
    val str = "507f1f77bcf86cd799439011"
    @annotation.nowarn("cat=deprecation")
    val objectId = stringToObjectId(str)
    assert(objectId.isInstanceOf[ObjectId])
    assertEquals(objectId.toHexString, str)
  }

  test("documentToObjectId should extract ObjectId from Document") {
    val objectId          = new ObjectId()
    val document          = Document(DatabaseProvider.ObjectIdKey -> objectId)
    val extractedObjectId = documentToObjectId(document)
    assertEquals(extractedObjectId, objectId)
  }

  // characterization tests (refactor: documentFrom* delegates to Converter.toDocument)
  test("documentFromScalaMap keeps null values as BsonNull and nested maps") {
    val document = documentFromScalaMap(Map("a" -> null, "b" -> Map("c" -> 1)))
    assertEquals(document.toBsonDocument.toJson(), "{\"a\": null, \"b\": {\"c\": 1}}")
  }

  test("documentFromDocument converts nested org.bson.Document, lists and null") {
    val inner   = new org.bson.Document("c", 1)
    val bsonDoc = new org.bson.Document("inner", inner)
      .append("list", java.util.Arrays.asList(1, 2))
      .append("nothing", null)
    val document = documentFromDocument(bsonDoc)
    assertEquals(document.toBsonDocument.toJson(), "{\"inner\": {\"c\": 1}, \"list\": [1, 2], \"nothing\": null}")
  }

  test("documentFromScalaMap with Option and Date values") {
    val date     = new java.util.Date(1000L)
    val document = documentFromScalaMap(Map("some" -> Some("x"), "none" -> None, "date" -> date))
    assertEquals(document.toBsonDocument.toJson(), "{\"some\": \"x\", \"none\": null, \"date\": {\"$date\": \"1970-01-01T00:00:01Z\"}}")
  }

  test("documentFromDocument preserves key order for more than four entries") {
    val bsonDoc = new org.bson.Document()
    List("z", "y", "x", "w", "v", "u", "a").foreach(
      k => bsonDoc.append(k, 1)
    )
    val document = documentFromDocument(bsonDoc)
    assertEquals(document.toBsonDocument.toJson(), "{\"z\": 1, \"y\": 1, \"x\": 1, \"w\": 1, \"v\": 1, \"u\": 1, \"a\": 1}")
  }

  test("documentFromScalaMap keeps order of an ordered map") {
    val map      = scala.collection.immutable.ListMap[String, Any]("z" -> 1, "y" -> 1, "x" -> 1, "w" -> 1, "v" -> 1, "a" -> 1)
    val document = documentFromScalaMap(map)
    assertEquals(document.toBsonDocument.toJson(), "{\"z\": 1, \"y\": 1, \"x\": 1, \"w\": 1, \"v\": 1, \"a\": 1}")
  }
}
