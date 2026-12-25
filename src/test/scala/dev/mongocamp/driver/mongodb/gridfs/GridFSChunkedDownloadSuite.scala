package dev.mongocamp.driver.mongodb.gridfs

import com.mongodb.event.CommandListener
import com.mongodb.event.CommandStartedEvent
import com.mongodb.MongoGridFSException
import dev.mongocamp.driver.mongodb._
import dev.mongocamp.driver.mongodb.database.DatabaseProvider
import dev.mongocamp.driver.mongodb.database.MongoConfig
import dev.mongocamp.driver.mongodb.test.TestDatabase
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import org.bson.types.ObjectId
import org.bson.BsonDocument
import org.mongodb.scala.model.Filters.and
import org.mongodb.scala.model.Filters.equal
import org.mongodb.scala.Document
import org.mongodb.scala.Observer
import org.mongodb.scala.Subscription
import scala.concurrent.duration._
import scala.jdk.CollectionConverters._

class GridFSChunkedDownloadSuite extends munit.FunSuite {

  override def munitTimeout: Duration = 60.seconds

  private val Chunks  = 25
  private val content = {
    val bytes = new Array[Byte](Chunks * 1024 - 100)
    new scala.util.Random(7).nextBytes(bytes)
    bytes
  }

  private def withFile(name: String, provider: DatabaseProvider = TestDatabase.provider)(body: (GridFSDAO, ObjectId) => Unit): Unit = {
    val dao = new GridFSDAO(provider, s"chunked_download_$name") {}
    dao.drop().result(60)
    try body(dao, dao.insertOne("file.bin", new ByteArrayInputStream(content), chunkSizeBytes = 1024).result())
    finally dao.drop().result(60)
  }

  private def download(dao: GridFSDAO, id: ObjectId): Array[Byte] = {
    val out = new ByteArrayOutputStream()
    dao.downloadStreamResult(id, out, 20.seconds)
    out.toByteArray
  }

  private def withListener(body: (DatabaseProvider, () => List[BsonDocument]) => Unit): Unit = {
    val commands = new ConcurrentLinkedQueue[BsonDocument]()
    val listener = new CommandListener {
      override def commandStarted(event: CommandStartedEvent): Unit = commands.add(event.getCommand.clone())
    }
    val provider = DatabaseProvider(MongoConfig.fromPath("unit.test.mongo").copy(commandListener = List(listener)))
    try body(provider, () => commands.asScala.toList)
    finally provider.closeClient()
  }

  test("content and order are correct for every number of chunks per batch") {
    withFile("content") {
      (dao, id) =>
        assertEquals(download(dao, id).toSeq, content.toSeq)
        List(1, 3, 4, 25, 100).foreach {
          batch =>
            val buffers = dao.downloadToObservable(id, batch).resultList(20)
            assertEquals(buffers.size, Chunks)
            assertEquals(buffers.flatMap(_.array()).toSeq, content.toSeq)
        }
    }
  }

  test("the chunks are read with the batch size") {
    withListener {
      (provider, commands) =>
        withFile("batch", provider) {
          (dao, id) =>
            def batchSizes = commands()
              .filter(
                c => (c.containsKey("find") && c.getString("find").getValue.endsWith(".chunks")) || c.containsKey("getMore")
              )
              .map(_.getNumber("batchSize").intValue())
            download(dao, id)
            assertEquals(batchSizes.distinct, List(4))
            assert(batchSizes.size >= 7, batchSizes.toString)
            val before = batchSizes.size
            dao.downloadStreamResult(id, new ByteArrayOutputStream(), 20.seconds, 10)
            assertEquals(batchSizes.drop(before).distinct, List(10))
        }
    }
  }

  test("large chunks reduce the number of chunks per response") {
    val mb = 1024 * 1024
    assertEquals(List(1024, 255 * 1024, 256 * 1024, 512 * 1024, mb, 15 * mb).map(GridFSChunkedDownload.batchSizeFor(4, _)), List(4, 4, 3, 1, 1, 1))
    assertEquals(List(256 * 1024, mb, 15 * mb).map(GridFSChunkedDownload.batchSizeFor(20, _)), List(19, 4, 1))
    withListener {
      (provider, commands) =>
        withFile("large_chunks", provider) {
          (dao, _) =>
            val bytes = new Array[Byte](3 * mb + 5)
            new scala.util.Random(3).nextBytes(bytes)
            val id = dao.insertOne("large.bin", new ByteArrayInputStream(bytes), chunkSizeBytes = mb).result()
            assertEquals(download(dao, id).toSeq, bytes.toSeq)
            val find = commands().filter(
              c => c.containsKey("find") && c.getString("find").getValue.endsWith(".chunks")
            )
            assertEquals(find.map(_.getNumber("batchSize").intValue()), List(1))
        }
    }
  }

  test("a file with the default chunk size of 4.0.2 can be read") {
    withFile("old_default") {
      (dao, _) =>
        val bytes = new Array[Byte](5 * 256 * 1024 + 7)
        new scala.util.Random(5).nextBytes(bytes)
        val id = dao.insertOne("old.bin", new ByteArrayInputStream(bytes), chunkSizeBytes = 256 * 1024).result()
        assertEquals(dao.findById(id).result().getChunkSize, 256 * 1024)
        assertEquals(download(dao, id).toSeq, bytes.toSeq)
    }
  }

  test("a missing chunk ends the download with an error that names the file and the chunk") {
    withFile("missing") {
      (dao, id) =>
        dao.Chunks.deleteOne(and(equal("files_id", id), equal("n", Chunks - 1))).result()
        val last = intercept[MongoGridFSException](download(dao, id))
        assert(last.getMessage.contains(s"chunk ${Chunks - 1}") && last.getMessage.contains(id.toString), last.getMessage)
        dao.Chunks.deleteOne(and(equal("files_id", id), equal("n", 11))).result()
        val middle = intercept[MongoGridFSException](download(dao, id))
        assert(middle.getMessage.contains("chunk 11") && middle.getMessage.contains("file.bin"), middle.getMessage)
        dao.Chunks.deleteMany(equal("files_id", id)).result()
        intercept[MongoGridFSException](download(dao, id))
    }
  }

  test("a chunk of a wrong size and a chunk too many are errors") {
    withFile("damaged") {
      (dao, id) =>
        val data = org.mongodb.scala.bson.BsonBinary(Array[Byte](1, 2, 3))
        dao.Chunks.insertOne(Document("files_id" -> id, "n" -> Chunks, "data" -> data)).result()
        assert(intercept[MongoGridFSException](download(dao, id)).getMessage.contains(s"Unexpected chunk $Chunks"))
        dao.chunksCollection.updateOne(and(equal("files_id", id), equal("n", 5)), org.mongodb.scala.model.Updates.set("data", data)).result()
        assert(intercept[MongoGridFSException](download(dao, id)).getMessage.contains("Chunk 5 has 3 bytes"))
    }
  }

  test("an unknown file is an error") {
    withFile("unknown") {
      (dao, _) =>
        val id = new ObjectId()
        assert(intercept[MongoGridFSException](download(dao, id)).getMessage.contains(id.toString))
    }
  }

  test("only requested chunks are delivered and a cancel closes the cursor") {
    withListener {
      (provider, commands) =>
        withFile("demand", provider) {
          (dao, id) =>
            val received        = new LinkedBlockingQueue[ByteBuffer]()
            val ended           = new AtomicInteger(0)
            var s: Subscription = null
            dao
              .downloadToObservable(id)
              .subscribe(new Observer[ByteBuffer] {
                override def onSubscribe(subscription: Subscription): Unit = s = subscription
                override def onNext(buffer: ByteBuffer): Unit              = received.add(buffer)
                override def onError(e: Throwable): Unit                   = ended.incrementAndGet()
                override def onComplete(): Unit                            = ended.incrementAndGet()
              })
            def getMores = commands().count(_.containsKey("getMore"))
            s.request(2)
            assert(received.poll(10, TimeUnit.SECONDS) != null && received.poll(10, TimeUnit.SECONDS) != null)
            assertEquals(received.poll(300, TimeUnit.MILLISECONDS), null)
            assertEquals(getMores, 0)
            s.request(4)
            (1 to 4).foreach(
              _ => assert(received.poll(10, TimeUnit.SECONDS) != null)
            )
            assertEquals(received.poll(300, TimeUnit.MILLISECONDS), null)
            assertEquals(getMores, 1)
            s.unsubscribe()
            val deadline = 10.seconds.fromNow
            while (!commands().exists(_.containsKey("killCursors")) && deadline.hasTimeLeft()) Thread.sleep(20)
            assert(commands().exists(_.containsKey("killCursors")))
            assertEquals(ended.get(), 0)
        }
    }
  }

  test("invalid parameters and requests are reported") {
    withFile("invalid") {
      (dao, id) =>
        intercept[IllegalArgumentException](dao.downloadToObservable(id, 0))
        val target = better.files.File.newTemporaryFile().write("old")
        try {
          intercept[IllegalArgumentException](dao.download(id, target, 0))
          assertEquals(target.contentAsString, "old")
          assertEquals(dao.downloadFileResult(id, target, 20.seconds, 8), content.length.toLong)
          assertEquals(target.byteArray.toSeq, content.toSeq)
        }
        finally target.delete()
        val error = new LinkedBlockingQueue[Throwable]()
        dao
          .downloadToObservable(id)
          .subscribe(new Observer[ByteBuffer] {
            override def onSubscribe(s: Subscription): Unit = s.request(-1)
            override def onNext(buffer: ByteBuffer): Unit   = ()
            override def onError(e: Throwable): Unit        = error.add(e)
            override def onComplete(): Unit                 = ()
          })
        assert(error.poll(10, TimeUnit.SECONDS).isInstanceOf[IllegalArgumentException])
    }
  }
}
