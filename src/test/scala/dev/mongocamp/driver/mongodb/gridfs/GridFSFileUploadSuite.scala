package dev.mongocamp.driver.mongodb.gridfs

import better.files.File
import com.mongodb.event.CommandListener
import com.mongodb.event.CommandStartedEvent
import dev.mongocamp.driver.mongodb._
import dev.mongocamp.driver.mongodb.database.DatabaseProvider
import dev.mongocamp.driver.mongodb.database.MongoConfig
import dev.mongocamp.driver.mongodb.test.TestDatabase
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.FilterInputStream
import java.io.IOException
import java.io.InputStream
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.CountDownLatch
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import org.bson.types.ObjectId
import org.mongodb.scala.Document
import org.mongodb.scala.Observable
import org.mongodb.scala.ObservableFuture
import org.mongodb.scala.Observer
import org.mongodb.scala.Subscription
import scala.concurrent.duration._
import scala.concurrent.Await

class GridFSFileUploadSuite extends munit.FunSuite {

  override def munitTimeout: Duration = 120.seconds

  private val Chunk = 1024

  private def withDao(name: String, provider: DatabaseProvider = TestDatabase.provider)(body: GridFSDAO => Unit): Unit = {
    val dao = new GridFSDAO(provider, s"file_upload_$name") {}
    dao.drop().result(60)
    try body(dao)
    finally dao.drop().result(60)
  }

  private def withFile(size: Int)(body: (File, Array[Byte]) => Unit): Unit = {
    val bytes = new Array[Byte](size)
    new scala.util.Random(size).nextBytes(bytes)
    val file = File.newTemporaryFile()
    try body(file.writeByteArray(bytes), bytes)
    finally file.delete(swallowIOExceptions = true)
  }

  /** Counts the opened and the closed streams. */
  private class Source(open: () => InputStream, size: () => Long) {
    val opened = new AtomicInteger(0)
    val closed = new AtomicInteger(0)

    val source: GridFSChunkedUpload.FileSource = GridFSChunkedUpload.FileSource(
      () => {
        opened.incrementAndGet()
        new FilterInputStream(open()) {
          override def close(): Unit = {
            closed.incrementAndGet()
            super.close()
          }
        }
      },
      size
    )
  }

  private def upload(
    dao: GridFSDAO,
    source: GridFSChunkedUpload.Source,
    budget: GridFSUploadBudget = new GridFSUploadBudget(1024 * 1024),
    chunkSize: Int = Chunk
  ): Observable[ObjectId] =
    new GridFSChunkedUpload(dao.filesCollection, dao.chunksCollection, "file.bin", source, Document(), chunkSize, budget)

  private def content(dao: GridFSDAO, id: ObjectId): Seq[Byte] = {
    val out = new ByteArrayOutputStream()
    dao.downloadStreamResult(id, out, 30.seconds)
    out.toByteArray.toSeq
  }

  private def assertNothingStored(dao: GridFSDAO): Unit = {
    assertEquals(dao.Files.count().result(), 0L)
    assertEquals(dao.Chunks.count().result(), 0L)
  }

  private def eventually(condition: => Boolean): Unit = {
    val deadline = 20.seconds.fromNow
    while (!condition && deadline.hasTimeLeft()) Thread.sleep(10)
    assert(condition)
  }

  private def result(future: scala.concurrent.Future[Seq[ObjectId]]): ObjectId = Await.result(future, 60.seconds).head

  test("content and length are correct for files at the borders of chunks and steps") {
    withDao("content") {
      dao =>
        val chunk = Base.DefaultChunkSize
        List(0, 1, chunk, 8 * chunk, 8 * chunk + 1).foreach {
          size =>
            withFile(size) {
              (file, bytes) =>
                dao.drop().result()
                val id = dao.uploadFile("file.bin", file, Map("group" -> "a")).result(30)
                assertEquals(content(dao, id), bytes.toSeq)
                val stored = dao.findById(id).result()
                assertEquals(stored.getLength, size.toLong)
                assertEquals(stored.getMetadata.getString("group"), "a")
                assertEquals(dao.Chunks.count().result(), ((size + chunk - 1) / chunk).toLong)
            }
        }
    }
  }

  test("parallel uploads store whole steps, also when they wait for memory") {
    val inserts  = new AtomicInteger(0)
    val listener = new CommandListener {
      override def commandStarted(event: CommandStartedEvent): Unit =
        if (event.getCommandName == "insert" && event.getCommand.getString("insert").getValue.endsWith(".chunks")) inserts.incrementAndGet()
    }
    val provider = DatabaseProvider(MongoConfig.fromPath("unit.test.mongo").copy(commandListener = List(listener)))
    try
      withDao("steps", provider) {
        dao =>
          val chunk = Base.DefaultChunkSize
          withFile(17 * chunk + 5) {
            (file, bytes) =>
              // 20 uploads want to hold 40 MB
              val budget = new GridFSUploadBudget(25L * 1024 * 1024)
              val source = new Source(() => file.newInputStream, () => file.size)
              val ids    = (1 to 20).map(
                _ => upload(dao, source.source, budget, chunk).toFuture()
              )
              ids.foreach(
                id => assertEquals(content(dao, result(id)), bytes.toSeq)
              )
              assertEquals(inserts.get(), 20 * 3)
              assertEquals(budget.availableBytes, budget.totalBytes)
              assertEquals((source.opened.get(), source.closed.get()), (20, 20))
          }
      }
    finally provider.closeClient()
  }

  test("parallel uploads do not block each other when the memory is enough for one chunk only") {
    withDao("small_budget") {
      dao =>
        withFile(12 * Chunk + 5) {
          (file, bytes) =>
            List(Chunk.toLong, 1L).foreach {
              memory =>
                val budget = new GridFSUploadBudget(memory)
                val ids    = (1 to 20).map {
                  i =>
                    // uploads of both kinds share the memory
                    val source =
                      if (i % 2 == 0) GridFSChunkedUpload.FileSource(() => file.newInputStream, () => file.size)
                      else GridFSChunkedUpload.BufferSource(GridFSStreamObservable(new ByteArrayInputStream(bytes), 1000))
                    upload(dao, source, budget).toFuture()
                }
                ids.foreach(
                  id => assertEquals(content(dao, result(id)), bytes.toSeq)
                )
                assertEquals(budget.availableBytes, budget.totalBytes)
            }
        }
    }
  }

  test("only the memory of the rest of the file is reserved") {
    withDao("rest") {
      dao =>
        val budget   = new GridFSUploadBudget(1024 * 1024)
        val reserved = new LinkedBlockingQueue[Long]()
        val stream   = new ByteArrayInputStream(new Array[Byte](2 * Chunk + 1)) {
          override def readNBytes(length: Int): Array[Byte] = {
            reserved.add(budget.totalBytes - budget.availableBytes)
            super.readNBytes(length)
          }
        }
        // FilterInputStream does not forward readNBytes
        upload(dao, GridFSChunkedUpload.FileSource(() => stream, () => 2L * Chunk + 1), budget).result()
        assertEquals(reserved.toArray.toList.distinct, List[Any](3L * Chunk))
        assertEquals(budget.availableBytes, budget.totalBytes)
    }
  }

  test("the size of the file is only a hint") {
    withDao("hint") {
      dao =>
        withFile(20 * Chunk + 7) {
          (file, bytes) =>
            val sizes = List[() => Long](() => 0L, () => 5L, () => 1000000000L, () => throw new IOException("no size"))
            sizes.foreach {
              size =>
                val source = new Source(() => file.newInputStream, size)
                val id     = upload(dao, source.source).result(30)
                assertEquals(content(dao, id), bytes.toSeq)
                assertEquals(dao.findById(id).result().getLength, bytes.length.toLong)
                assertEquals((source.opened.get(), source.closed.get()), (1, 1))
            }
        }
    }
  }

  test("a file that grows or shrinks during the upload is stored as it was read") {
    withDao("changing") {
      dao =>
        def changed(change: File => Unit): Seq[Byte] = {
          var stored = Seq.empty[Byte]
          withFile(5 * Chunk) {
            (file, _) =>
              // room for two chunks per step, the file changes after the first step
              val calls  = new AtomicInteger(0)
              val source = GridFSChunkedUpload.FileSource(
                () => file.newInputStream,
                () => {
                  if (calls.incrementAndGet() == 2) change(file)
                  file.size
                }
              )
              val id = upload(dao, source, new GridFSUploadBudget(2 * Chunk)).result(30)
              stored = content(dao, id)
              assertEquals(dao.findById(id).result().getLength, stored.size.toLong)
              assertEquals(stored, file.byteArray.toSeq.padTo(stored.size, 0.toByte).take(stored.size))
          }
          stored
        }
        assertEquals(changed(_.appendByteArray(new Array[Byte](3 * Chunk + 1))).size, 8 * Chunk + 1)
        assertEquals(
          changed {
            file =>
              val channel = java.nio.channels.FileChannel.open(file.path, java.nio.file.StandardOpenOption.WRITE)
              try channel.truncate(3L * Chunk + 9)
              finally channel.close()
          }.size,
          3 * Chunk + 9
        )
    }
  }

  test("a read error and a missing file leave nothing behind") {
    withDao("read_error") {
      dao =>
        val budget  = new GridFSUploadBudget(2 * Chunk)
        val failing = new Source(
          () =>
            new InputStream {
              private var position                                       = 0
              override def read(): Int                                   = throw new UnsupportedOperationException
              override def read(b: Array[Byte], off: Int, len: Int): Int = {
                if (position >= 5 * Chunk) throw new IOException("disk error")
                position += len
                len
              }
            },
          () => 100L * Chunk
        )
        assertEquals(intercept[IOException](upload(dao, failing.source, budget).result(30)).getMessage, "disk error")
        assertEquals((failing.opened.get(), failing.closed.get()), (1, 1))
        assertEquals(budget.availableBytes, budget.totalBytes)
        assertNothingStored(dao)
        intercept[java.nio.file.NoSuchFileException](dao.uploadFile("x", File("/does/not/exist")).result(30))
        assertNothingStored(dao)
    }
  }

  test("a fatal error of the read ends the upload") {
    withDao("fatal") {
      dao =>
        val budget = new GridFSUploadBudget(2 * Chunk)
        val source = new Source(() => new InputStream { override def read(): Int = throw new OutOfMemoryError("test") }, () => 1L)
        val error  = new LinkedBlockingQueue[Throwable]()
        upload(dao, source.source, budget).subscribe((_: ObjectId) => (), (t: Throwable) => { error.add(t); () })
        assertEquals(Option(error.poll(20, TimeUnit.SECONDS)).map(_.getMessage), Some("test"))
        assertEquals(budget.availableBytes, budget.totalBytes)
        assertEquals(source.closed.get(), 1)
    }
  }

  test("a write error closes the file and gives the memory back") {
    withDao("write_error") {
      dao =>
        withFile(20 * Chunk) {
          (file, _) =>
            val budget = new GridFSUploadBudget(2 * Chunk)
            val source = new Source(() => file.newInputStream, () => file.size)
            // rejects the chunks from number 4 on
            dao.chunksCollection.insertOne(Document("files_id" -> new ObjectId(), "n" -> 0)).result()
            TestDatabase.provider
              .database()
              .runCommand(Document("collMod" -> dao.chunksCollectionName, "validator" -> Document("n" -> Document("$lt" -> 4))))
              .result()
            intercept[com.mongodb.MongoException](upload(dao, source.source, budget).result(30))
            assertEquals((source.opened.get(), source.closed.get()), (1, 1))
            assertEquals(budget.availableBytes, budget.totalBytes)
            assertEquals(dao.Files.count().result(), 0L)
            assertEquals(dao.Chunks.count().result(), 1L)
        }
    }
  }

  test("a cancel ends a blocked read, closes the file and removes the chunks") {
    withDao("cancel") {
      dao =>
        val budget  = new GridFSUploadBudget(2 * Chunk)
        val blocked = new CountDownLatch(1)
        val signals = new AtomicInteger(0)
        val source  = new Source(
          () =>
            new InputStream {
              private var position                                       = 0
              private val closed                                         = new CountDownLatch(1)
              override def read(): Int                                   = throw new UnsupportedOperationException
              override def read(b: Array[Byte], off: Int, len: Int): Int = {
                if (position >= 5 * Chunk) {
                  blocked.countDown()
                  closed.await()
                  throw new IOException("closed")
                }
                position += len
                len
              }
              override def close(): Unit = closed.countDown()
            },
          () => 100L * Chunk
        )
        @volatile var subscription: Subscription = null
        upload(dao, source.source, budget).subscribe(new Observer[ObjectId] {
          override def onSubscribe(s: Subscription): Unit = {
            subscription = s
            s.request(1)
          }
          override def onNext(result: ObjectId): Unit = signals.incrementAndGet()
          override def onError(e: Throwable): Unit    = signals.incrementAndGet()
          override def onComplete(): Unit             = signals.incrementAndGet()
        })
        val wasBlocked = blocked.await(20, TimeUnit.SECONDS)
        assert(wasBlocked)
        assertEquals(dao.Chunks.count().result(), 4L)
        subscription.unsubscribe()
        eventually(budget.availableBytes == budget.totalBytes && dao.Chunks.count().result() == 0L)
        assertEquals((source.opened.get(), source.closed.get()), (1, 1))
        assertNothingStored(dao)
        assertEquals(signals.get(), 0)
    }
  }

  test("a cancel while the upload waits for memory never opens the file") {
    withDao("cancel_waiting") {
      dao =>
        val budget = new GridFSUploadBudget(Chunk)
        assert(budget.tryAcquire(Chunk))
        val sized  = new CountDownLatch(1)
        val source = new Source(
          () => new ByteArrayInputStream(Array[Byte](1)),
          () => {
            sized.countDown()
            1L
          }
        )
        @volatile var subscription: Subscription = null
        upload(dao, source.source, budget).subscribe(new Observer[ObjectId] {
          override def onSubscribe(s: Subscription): Unit = {
            subscription = s
            s.request(1)
          }
          override def onNext(result: ObjectId): Unit = ()
          override def onError(e: Throwable): Unit    = ()
          override def onComplete(): Unit             = ()
        })
        val waiting = sized.await(20, TimeUnit.SECONDS)
        assert(waiting)
        subscription.unsubscribe()
        budget.release(Chunk)
        eventually(budget.availableBytes == budget.totalBytes)
        assertEquals(source.opened.get(), 0)
        assertNothingStored(dao)
    }
  }

  test("the file is opened by the first request, every subscription opens it again") {
    withDao("lazy") {
      dao =>
        val source                               = new Source(() => new ByteArrayInputStream(Array[Byte](1, 2)), () => 2L)
        val observable                           = upload(dao, source.source)
        @volatile var subscription: Subscription = null
        val ids                                  = new LinkedBlockingQueue[ObjectId]()
        observable.subscribe(new Observer[ObjectId] {
          override def onSubscribe(s: Subscription): Unit = subscription = s
          override def onNext(result: ObjectId): Unit     = ids.add(result)
          override def onError(e: Throwable): Unit        = ()
          override def onComplete(): Unit                 = ()
        })
        Thread.sleep(100)
        assertEquals(source.opened.get(), 0)
        subscription.request(1)
        val first  = ids.poll(20, TimeUnit.SECONDS)
        val second = observable.result()
        assertNotEquals(first, second)
        assertEquals((source.opened.get(), source.closed.get()), (2, 2))
        List(first, second).foreach(
          id => assertEquals(content(dao, id), Seq[Byte](1, 2))
        )
    }
  }
}
