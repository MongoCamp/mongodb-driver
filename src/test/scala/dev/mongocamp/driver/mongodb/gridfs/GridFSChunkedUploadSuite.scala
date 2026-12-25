package dev.mongocamp.driver.mongodb.gridfs

import dev.mongocamp.driver.mongodb._
import dev.mongocamp.driver.mongodb.database.DatabaseProvider
import dev.mongocamp.driver.mongodb.database.MongoConfig
import dev.mongocamp.driver.mongodb.test.TestDatabase
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import java.nio.ByteBuffer
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import org.bson.types.ObjectId
import org.mongodb.scala.model.Filters.equal
import org.mongodb.scala.Document
import org.mongodb.scala.Observable
import org.mongodb.scala.ObservableFuture
import org.mongodb.scala.Observer
import org.mongodb.scala.Subscription
import scala.annotation.nowarn
import scala.concurrent.duration._

class GridFSChunkedUploadSuite extends munit.FunSuite {

  override def munitTimeout: Duration = 60.seconds

  private val ChunkSize = Base.DefaultChunkSize

  private def withDao(name: String)(body: GridFSDAO => Unit): Unit = {
    val dao = new GridFSDAO(TestDatabase.provider, s"chunked_upload_$name") {}
    dao.drop().result(60)
    try body(dao)
    finally dao.drop().result(60)
  }

  private def randomBytes(size: Int): Array[Byte] = {
    val bytes = new Array[Byte](size)
    new scala.util.Random(size).nextBytes(bytes)
    bytes
  }

  private def content(dao: GridFSDAO, id: ObjectId): Array[Byte] = {
    val out = new ByteArrayOutputStream()
    dao.downloadStreamResult(id, out, 30.seconds)
    out.toByteArray
  }

  private def assertNothingStored(dao: GridFSDAO): Unit = {
    assertEquals(dao.Files.count().result(), 0L)
    assertEquals(dao.Chunks.count().result(), 0L)
  }

  /** A source with `count` buffers that calls `onRequest` before every buffer. */
  private class TestSource(count: Int, buffer: Int => ByteBuffer, onRequest: Int => Unit = _ => (), end: Option[Throwable] = None)
      extends Observable[ByteBuffer] {
    val delivered = new AtomicInteger(0)
    val requested = new AtomicLong(0)
    val cancelled = new AtomicBoolean(false)

    override def subscribe(observer: Observer[? >: ByteBuffer]): Unit =
      observer.onSubscribe(new Subscription {
        override def request(n: Long): Unit = {
          requested.addAndGet(n)
          val index = delivered.get()
          onRequest(index)
          if (index < count) {
            delivered.incrementAndGet()
            observer.onNext(buffer(index))
          }
          else end.fold(observer.onComplete())(observer.onError)
        }
        override def unsubscribe(): Unit     = cancelled.set(true)
        override def isUnsubscribed: Boolean = cancelled.get()
      })
  }

  test("the source is read at most one batch ahead of the database") {
    withDao("backpressure") {
      dao =>
        val maxAhead = new AtomicLong(0)
        val source   = new TestSource(
          40,
          _ => ByteBuffer.wrap(new Array[Byte](ChunkSize)),
          delivered => {
            val ahead = delivered - dao.Chunks.count().result()
            maxAhead.getAndUpdate(math.max(_, ahead))
          }
        )
        val id = dao.upload("backpressure.bin", source).result(30)
        assertEquals(source.requested.get(), 41L)
        assert(maxAhead.get() < 8L, s"${maxAhead.get()} chunks were read ahead")
        assertEquals(dao.Chunks.count(equal("files_id", id)).result(), 40L)
        assertEquals(dao.findById(id).result().getLength, 40L * ChunkSize)
    }
  }

  test("buffers of any size are stored as chunks of the chunk size") {
    withDao("buffers") {
      dao =>
        val bytes = randomBytes(100000)
        List(1000, 1024, 4096, 7001, 100000).foreach {
          bufferSize =>
            val parts  = bytes.grouped(bufferSize).toVector
            val source = new TestSource(
              parts.size,
              i => if (i % 2 == 0) ByteBuffer.wrap(parts(i)) else ByteBuffer.allocateDirect(parts(i).length).put(parts(i)).flip().asInstanceOf[ByteBuffer]
            )
            val id = dao.upload(s"b$bufferSize", source, chunkSizeBytes = 4096).result(30)
            assertEquals(content(dao, id).toSeq, bytes.toSeq)
            val chunks = dao.Chunks.find(equal("files_id", id), Document("n" -> 1)).resultList()
            assertEquals(chunks.map(_.toBsonDocument.getInt32("n").getValue), (0 until 25).toList)
            assertEquals(chunks.map(_.toBsonDocument.getBinary("data").getData.length), List.fill(24)(4096) :+ (100000 - 24 * 4096))
        }
    }
  }

  test("a file whose size is a multiple of the chunk size has no empty last chunk") {
    withDao("multiple") {
      dao =>
        val id = dao.insertOne("exact", new ByteArrayInputStream(randomBytes(8 * 1024)), chunkSizeBytes = 1024).result()
        assertEquals(dao.Chunks.count().result(), 8L)
        assertEquals(content(dao, id).length, 8 * 1024)
    }
  }

  test("an empty file has no chunks and can be downloaded") {
    withDao("empty") {
      dao =>
        val id = dao.insertOne("empty", new ByteArrayInputStream(Array())).result()
        assertEquals(dao.Chunks.count().result(), 0L)
        assertEquals(dao.findById(id).result().getLength, 0L)
        assertEquals(content(dao, id).length, 0)
    }
  }

  test("a read error in the middle of the file leaves neither chunks nor a file") {
    withDao("read_error") {
      dao =>
        val closed = new AtomicBoolean(false)
        val chunks = new AtomicLong(0)
        val stream = new InputStream {
          private var position                                       = 0
          override def read(): Int                                   = throw new UnsupportedOperationException
          override def read(b: Array[Byte], off: Int, len: Int): Int = {
            if (position >= 20 * 1024) {
              chunks.set(dao.Chunks.count().result())
              throw new IOException("disk error")
            }
            position += math.min(len, 512)
            math.min(len, 512)
          }
          override def close(): Unit = closed.set(true)
        }
        // the budget allows two chunks, so some are stored before the error
        val upload = new GridFSChunkedUpload(
          dao.filesCollection,
          dao.chunksCollection,
          "broken",
          GridFSStreamObservable(stream, 1024),
          Document(),
          1024,
          new GridFSUploadBudget(2048)
        )
        assertEquals(intercept[IOException](upload.result(30)).getMessage, "disk error")
        assert(chunks.get() > 0L)
        assert(closed.get())
        assertNothingStored(dao)
    }
  }

  test("a cancelled upload is removed and cancels the source") {
    withDao("cancel") {
      dao =>
        val reached                     = new CountDownLatch(1)
        @volatile var sub: Subscription = null
        val stored                      = new AtomicLong(0)
        val signals                     = new AtomicInteger(0)
        val source                      = new TestSource(
          1000,
          _ => ByteBuffer.wrap(new Array[Byte](ChunkSize)),
          index =>
            if (index == 20) {
              stored.set(dao.Chunks.count().result())
              sub.unsubscribe()
              reached.countDown()
            }
        )
        dao
          .upload("cancelled.bin", source)
          .subscribe(new Observer[ObjectId] {
            override def onSubscribe(s: Subscription): Unit = {
              sub = s
              s.request(1)
            }
            override def onNext(result: ObjectId): Unit = signals.incrementAndGet()
            override def onError(e: Throwable): Unit    = signals.incrementAndGet()
            override def onComplete(): Unit             = signals.incrementAndGet()
          })
        // evaluated before the assert: munit holds a lock while it evaluates a condition
        val wasReached = reached.await(30, TimeUnit.SECONDS)
        assert(wasReached)
        assertEquals(stored.get(), 16L)
        val deadline = 20.seconds.fromNow
        while (dao.Chunks.count().result() > 0L && deadline.hasTimeLeft()) Thread.sleep(20)
        assert(source.cancelled.get())
        assert(source.delivered.get() <= 21)
        assertNothingStored(dao)
        assertEquals(signals.get(), 0)
    }
  }

  test("a failing cleanup does not hide the first error") {
    val provider = DatabaseProvider(MongoConfig.fromPath("unit.test.mongo"))
    withDao("cleanup_error") {
      checkDao =>
        val dao    = new GridFSDAO(provider, checkDao.bucketName) {}
        val source = new TestSource(
          10,
          _ => ByteBuffer.wrap(new Array[Byte](ChunkSize)),
          index => if (index == 10) provider.closeClient(),
          end = Some(new IOException("source failed"))
        )
        val error = intercept[IOException](dao.upload("x", source).result(30))
        assertEquals(error.getMessage, "source failed")
        assertEquals(error.getSuppressed.length, 1)
        assertEquals(checkDao.Files.count().result(), 0L)
    }
  }

  test("the indexes are created, unique for the chunks") {
    withDao("indexes") {
      dao =>
        dao.insertOne("a", new ByteArrayInputStream(Array[Byte](1))).result()
        dao.insertOne("b", new ByteArrayInputStream(Array[Byte](1))).result()
        def indexes(collection: org.mongodb.scala.MongoCollection[Document]) = collection.listIndexes[Document]().resultList().map(_.toBsonDocument)
        val files                                                            = indexes(dao.filesCollection).filter(_.getDocument("key").containsKey("filename"))
        val chunks = indexes(dao.chunksCollection).filter(_.getDocument("key").containsKey("files_id"))
        assertEquals(files.map(_.getDocument("key").toJson), List("""{"filename": 1, "uploadDate": 1}"""))
        assertEquals(chunks.map(_.getDocument("key").toJson), List("""{"files_id": 1, "n": 1}"""))
        assert(chunks.head.getBoolean("unique").getValue)
    }
  }

  test("an existing index of the MongoDB driver is kept") {
    withDao("old_index") {
      dao =>
        dao.chunksCollection.createIndex(Document("files_id" -> 1.0, "n" -> 1.0)).result()
        val id = dao.insertOne("a", new ByteArrayInputStream(Array[Byte](1, 2))).result()
        assertEquals(content(dao, id).toList, List[Byte](1, 2))
        assertEquals(dao.chunksCollection.listIndexes[Document]().resultList().size, 2)
    }
  }

  test("the file document has the fields of the GridFS specification and the MongoDB driver can read the file") {
    withDao("compatible") {
      dao =>
        val bytes = randomBytes(5000)
        val id    = dao.insertOne("spec.bin", new ByteArrayInputStream(bytes), Map("group" -> "a"), 1024).result()
        val file  = dao.Files.find(equal("_id", id)).result().toBsonDocument
        assertEquals(file.keySet().toArray.toList.map(_.toString), List("_id", "filename", "length", "chunkSize", "uploadDate", "metadata"))
        assertEquals(file.getInt64("length").getValue, 5000L)
        assertEquals(file.getInt32("chunkSize").getValue, 1024)
        assertEquals(file.getDocument("metadata").getString("group").getValue, "a")
        @nowarn("cat=deprecation")
        val read = dao.download(id).resultList().map(_.remaining()).sum
        assertEquals(read, 5000)
    }
  }

  test("every subscription of an upload stores its own file") {
    withDao("twice") {
      dao =>
        val bytes  = randomBytes(3000)
        val upload = dao.upload("twice", GridFSStreamObservable(() => new ByteArrayInputStream(bytes), 1024), chunkSizeBytes = 1024)
        val ids    = List(upload.result(), upload.result())
        assertEquals(ids.distinct.size, 2)
        ids.foreach(
          id => assertEquals(content(dao, id).toSeq, bytes.toSeq)
        )
    }
  }

  test("parallel uploads share the budget and give it back") {
    withDao("budget") {
      dao =>
        val budget = new GridFSUploadBudget(3 * 1024)
        val bytes  = randomBytes(20 * 1024 + 7)
        val done   = (1 to 10).map(
          i =>
            new GridFSChunkedUpload(
              dao.filesCollection,
              dao.chunksCollection,
              s"f$i",
              GridFSStreamObservable(new ByteArrayInputStream(bytes), 1024),
              Document(),
              1024,
              budget
            ).toFuture()
        )
        done.foreach(
          f => assertEquals(content(dao, scala.concurrent.Await.result(f, 30.seconds).head).toSeq, bytes.toSeq)
        )
        assertEquals(budget.availableBytes, budget.totalBytes)
    }
  }

  test("an upload callback may block on another upload") {
    withDao("nested") {
      dao =>
        val latch = new CountDownLatch(1)
        dao
          .insertOne("outer", new ByteArrayInputStream(Array[Byte](1)))
          .subscribe(
            (_: ObjectId) => {
              dao.insertOne("inner", new ByteArrayInputStream(Array[Byte](2))).result()
              latch.countDown()
            }
          )
        val finished = latch.await(20, TimeUnit.SECONDS)
        assert(finished)
    }
  }

  test("invalid requests and parameters are reported") {
    withDao("invalid") {
      dao =>
        intercept[IllegalArgumentException](dao.insertOne("a", new ByteArrayInputStream(Array()), chunkSizeBytes = 0))
        val error = new java.util.concurrent.LinkedBlockingQueue[Throwable]()
        dao
          .insertOne("a", new ByteArrayInputStream(Array[Byte](1)))
          .subscribe(new Observer[ObjectId] {
            override def onSubscribe(s: Subscription): Unit = s.request(0)
            override def onNext(result: ObjectId): Unit     = ()
            override def onError(e: Throwable): Unit        = error.add(e)
            override def onComplete(): Unit                 = ()
          })
        assert(error.poll(10, TimeUnit.SECONDS).isInstanceOf[IllegalArgumentException])
        assertNothingStored(dao)
    }
  }

  test("chunks per insert") {
    assertEquals(GridFSChunkedUpload.chunksPerInsertFor(255 * 1024), 8)
    assertEquals(GridFSChunkedUpload.chunksPerInsertFor(256 * 1024), 8)
    assertEquals(GridFSChunkedUpload.chunksPerInsertFor(15 * 1024 * 1024), 1)
    assertEquals(GridFSChunkedUpload.chunksPerInsertFor(1), 1000)
  }

  test("budget: waiting reservations are served in order, a too large one is reduced") {
    val budget = new GridFSUploadBudget(10)
    assert(budget.tryAcquire(6))
    assert(!budget.tryAcquire(6))
    val large = budget.acquire(100)
    val small = budget.acquire(1)
    assert(!budget.tryAcquire(1), "must not overtake a waiting reservation")
    assert(!large.isCompleted && !small.isCompleted)
    budget.release(6)
    assert(large.isCompleted && !small.isCompleted)
    budget.release(100)
    assert(small.isCompleted)
    budget.release(1)
    assertEquals(budget.availableBytes, 10L)
  }

  test("budget: only a positive number in the system property is used") {
    assertEquals(GridFSUploadBudget.configuredBytes(Some(" 1024 ")), Some(1024L))
    List(Some("0"), Some("-1"), Some("abc"), None).foreach(
      value => assertEquals(GridFSUploadBudget.configuredBytes(value), None)
    )
  }
}
