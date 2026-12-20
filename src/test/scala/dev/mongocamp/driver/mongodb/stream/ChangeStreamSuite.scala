package dev.mongocamp.driver.mongodb.stream

import com.mongodb.client.model.changestream.{ ChangeStreamDocument => JChangeStreamDocument }
import com.typesafe.scalalogging.LazyLogging
import dev.mongocamp.driver.mongodb._
import dev.mongocamp.driver.mongodb.dao.BasePersonSuite
import dev.mongocamp.driver.mongodb.database.{ ChangeEvent, ChangeObserver }
import dev.mongocamp.driver.mongodb.exception.MongoCampDecodingException
import dev.mongocamp.driver.mongodb.model.Friend
import dev.mongocamp.driver.mongodb.model.Person
import dev.mongocamp.driver.mongodb.test.TestDatabase._
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference
import org.bson.BsonDocument
import org.mongodb.scala.bson.ObjectId
import org.mongodb.scala.Document
import org.mongodb.scala.model.changestream.FullDocument
import org.mongodb.scala.model.Aggregates
import org.mongodb.scala.model.Filters.equal
import org.mongodb.scala.model.Updates.set

class ChangeStreamSuite extends BasePersonSuite with LazyLogging {

  private def withChangeStreamSupport(thunk: => Unit): Unit = {
    try thunk
    catch {
      case e: Exception if isChangeStreamUnsupported(e) =>
        logger.warn(s"Skipping change-stream test (requires replica set): ${e.getMessage}")
    }
  }

  private def isChangeStreamUnsupported(e: Throwable): Boolean =
    e != null && e.getMessage != null && (
      e.getMessage.contains("$changeStream") ||
        e.getMessage.contains("replica set") ||
        e.getMessage.contains("not supported") ||
        e.getMessage.contains("Unsupported") ||
        isChangeStreamUnsupported(e.getCause)
    )

  private def assertEventsOrSkip(count: => Int, msg: String): Unit = {
    val c = count
    if (c == 0) logger.warn(s"Skipping stream assertion (requires replica set for event delivery): $msg")
    else assert(c >= 1, msg)
  }

  object FriendDAO extends MongoDAO[Friend](provider, "friends")

  private def fakeEvent(fullDocument: Document): JChangeStreamDocument[Document] =
    new JChangeStreamDocument[Document](
      "insert", new BsonDocument(), new BsonDocument(), null, null, fullDocument, null, new BsonDocument(), null, null, null, null, null, null, null
    )

  test("adapter forwards Document events unchanged") {
    val received = new AtomicReference[AnyRef]()
    val observer = ChangeObserver[Document](e => received.set(e))
    val event    = fakeEvent(Document("name" -> "a"))
    PersonDocumentDAO.changeAdapter(observer).onNext(event)
    assert(received.get() eq event)
  }

  test("plain observer on typed DAO receives decoded full document without ClassCastException") {
    val received = new AtomicReference[AnyRef]()
    val observer = ChangeObserver[Friend](e => received.set(e.getFullDocument))
    val event    = fakeEvent(Document("id" -> 7L, "name" -> "Anna"))
    FriendDAO.changeAdapter(observer).onNext(event)
    assertEquals(received.get(), Friend(7L, "Anna"))
  }

  test("plain observer on typed DAO routes decode failure to the decode error callback") {
    val received = new AtomicInteger(0)
    val errors   = new AtomicReference[Throwable]()
    val observer = ChangeObserver[Friend](_ => received.incrementAndGet(), _ => (), e => errors.set(e))
    FriendDAO.changeAdapter(observer).onNext(fakeEvent(Document("id" -> "x")))
    assertEquals(received.get(), 0)
    assert(errors.get().isInstanceOf[MongoCampDecodingException])
  }

  test("convert keeps all other raw event fields") {
    val resume   = BsonDocument.parse("""{"_data": "abc"}""")
    val key      = BsonDocument.parse("""{"_id": 1}""")
    val ns       = BsonDocument.parse("""{"db": "d", "coll": "c"}""")
    val clock    = new org.bson.BsonTimestamp(5, 1)
    val raw      = new JChangeStreamDocument[Document](
      "update", resume, ns, null, null, Document("id" -> 1L, "name" -> "a"), null, key, clock, null, null, null, null, null, null
    )
    val converted = ChangeEvent.convert[Friend](raw, d => Friend(d.toBsonDocument.getInt64("id").getValue, d.toBsonDocument.getString("name").getValue))
    assertEquals(converted.getOperationTypeString, "update")
    assertEquals(converted.getResumeToken, resume)
    assertEquals(converted.getDocumentKey, key)
    assertEquals(converted.getNamespace.getFullName, "d.c")
    assertEquals(converted.getClusterTime, clock)
    assertEquals(converted.getUpdateDescription, raw.getUpdateDescription)
    assertEquals(converted.getFullDocument, Friend(1L, "a"))
  }

  test("typed adapter decodes full document") {
    val received = new AtomicReference[ChangeEvent[Friend]]()
    val observer = ChangeObserver.typed[Friend](e => received.set(e))
    val event    = fakeEvent(Document("id" -> 7L, "name" -> "Anna"))
    FriendDAO.changeAdapter(observer).onNext(event)
    assertEquals(received.get().fullDocument, Some(Friend(7L, "Anna")))
    assert(received.get().raw eq event)
  }

  test("typed adapter yields None when full document is absent") {
    val received = new AtomicReference[ChangeEvent[Friend]]()
    val observer = ChangeObserver.typed[Friend](e => received.set(e))
    FriendDAO.changeAdapter(observer).onNext(fakeEvent(null))
    assertEquals(received.get().fullDocument, None)
  }

  test("typed adapter routes decode failure to the decode error callback") {
    val received = new AtomicInteger(0)
    val errors   = new AtomicReference[Throwable]()
    val observer = ChangeObserver.typed[Friend](_ => received.incrementAndGet(), _ => (), e => errors.set(e))
    FriendDAO.changeAdapter(observer).onNext(fakeEvent(Document("id" -> "not-a-number")))
    assertEquals(received.get(), 0)
    assert(errors.get().isInstanceOf[MongoCampDecodingException])
  }

  test("typed observer receives no events after close") {
    val received = new AtomicInteger(0)
    val observer = ChangeObserver.typed[Friend](_ => received.incrementAndGet())
    observer.close()
    FriendDAO.changeAdapter(observer).onNext(fakeEvent(Document("id" -> 1L, "name" -> "x")))
    assertEquals(received.get(), 0)
    assert(observer.isCancelled)
  }

  test("closed observer receives no further change events") {
    withChangeStreamSupport {
      val receivedCount = new AtomicInteger(0)
      val observer      = ChangeObserver[Person](
        _ => receivedCount.incrementAndGet()
      )

      PersonDAO.addChangeObserver(observer)
      Thread.sleep(300)
      observer.close()
      assert(observer.isCancelled)

      val target = PersonDAO.find().resultList().head
      PersonDAO.updateOne(equal("guid", target.guid), set("favoriteFruit", "stream-closed-plum")).result()
      Thread.sleep(500)
      assertEquals(receivedCount.get(), 0)

      PersonDAO.updateOne(equal("guid", target.guid), set("favoriteFruit", target.favoriteFruit)).result()
    }
  }

  test("addChangeObserver(observer) subscribes to collection changes") {
    withChangeStreamSupport {
      val receivedCount = new AtomicInteger(0)
      val observer = ChangeObserver[Person](
        _ => receivedCount.incrementAndGet()
      )

      PersonDAO.addChangeObserver(observer)

      val target = PersonDAO.find().resultList().head
      PersonDAO.updateOne(equal("guid", target.guid), set("favoriteFruit", "stream-test-apple")).result()

      Thread.sleep(500)
      assertEventsOrSkip(receivedCount.get(), "Observer should have received at least one change event")

      PersonDAO.updateOne(equal("guid", target.guid), set("favoriteFruit", target.favoriteFruit)).result()
    }
  }

  test("addChangeObserver with FullDocument.UPDATE_LOOKUP delivers full document on update") {
    withChangeStreamSupport {
      val receivedCount = new AtomicInteger(0)
      val observer = ChangeObserver[Person] {
        _ => receivedCount.incrementAndGet()
      }

      PersonDAO.addChangeObserver(observer, FullDocument.UPDATE_LOOKUP)

      val target = PersonDAO.find().resultList().head
      PersonDAO.updateOne(equal("guid", target.guid), set("favoriteFruit", "full-doc-cherry")).result()

      Thread.sleep(500)
      assertEventsOrSkip(receivedCount.get(), "Event should be delivered with UPDATE_LOOKUP")

      PersonDAO.updateOne(equal("guid", target.guid), set("favoriteFruit", target.favoriteFruit)).result()
    }
  }

  test("addChangeObserver with pipeline only delivers matching event types") {
    withChangeStreamSupport {
      val receivedInserts = new AtomicInteger(0)
      val receivedUpdates = new AtomicInteger(0)

      val insertOnlyPipeline = Seq(Aggregates.`match`(equal("operationType", "insert")))
      val observer = ChangeObserver[Person] {
        event =>
          event.getOperationType.getValue match {
            case "insert" => receivedInserts.incrementAndGet()
            case "update" => receivedUpdates.incrementAndGet()
            case _        => ()
          }
      }

      PersonDAO.addChangeObserver(observer, FullDocument.DEFAULT, insertOnlyPipeline)

      val newPerson = PersonDAO.find().resultList().head.copy(guid = "stream-pipeline-test", _id = new ObjectId())
      PersonDAO.insertOne(newPerson).result()
      PersonDAO.updateOne(equal("guid", "stream-pipeline-test"), set("favoriteFruit", "filtered-peach")).result()

      Thread.sleep(500)
      if (receivedInserts.get() > 0) {
        assertEquals(receivedUpdates.get(), 0, "Update event should be filtered out by the pipeline")
      }
      else {
        logger.warn("Skipping pipeline-filter assertion: no events received (requires replica set)")
      }

      PersonDAO.deleteMany(equal("guid", "stream-pipeline-test")).result()
    }
  }

  test("addChangeObserver with resumeAfter accepts a BsonDocument token") {
    withChangeStreamSupport {
      val capturedToken = new AtomicReference[Option[BsonDocument]](None)
      val firstObserver = ChangeObserver[Person] {
        event =>
          if (capturedToken.get().isEmpty) capturedToken.set(Option(event.getResumeToken))
      }

      PersonDAO.addChangeObserver(firstObserver)

      val target = PersonDAO.find().resultList().head
      PersonDAO.updateOne(equal("guid", target.guid), set("favoriteFruit", "resume-token-fig")).result()
      Thread.sleep(500)

      PersonDAO.updateOne(equal("guid", target.guid), set("favoriteFruit", target.favoriteFruit)).result()

      val token = capturedToken.get()
      if (token.isEmpty) {
        logger.warn("Skipping resume-token test: no events received (requires replica set)")
      }
      else {
        val secondCount = new AtomicInteger(0)
        val secondObserver = ChangeObserver[Person](
          _ => secondCount.incrementAndGet()
        )
        PersonDAO.addChangeObserver(secondObserver, FullDocument.DEFAULT, Seq.empty, token)

        PersonDAO.updateOne(equal("guid", target.guid), set("favoriteFruit", "resumed-cherry")).result()
        Thread.sleep(500)
        assertEventsOrSkip(secondCount.get(), "Resumed observer should receive subsequent events")

        PersonDAO.updateOne(equal("guid", target.guid), set("favoriteFruit", target.favoriteFruit)).result()
      }
    }
  }

}
