package dev.mongocamp.driver.mongodb.dao

import better.files.File
import com.typesafe.config.ConfigFactory
import dev.mongocamp.driver.mongodb._
import dev.mongocamp.driver.mongodb.test.ImportTempFiles
import dev.mongocamp.driver.mongodb.test.TestDatabase
import dev.mongocamp.driver.MongoImplicits
import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.nio.file.Path
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executor
import java.util.concurrent.RejectedExecutionException
import java.util.concurrent.TimeUnit
import org.bson.BsonInt32
import org.mongodb.scala.BulkWriteResult
import org.mongodb.scala.Document
import org.mongodb.scala.Observer
import org.mongodb.scala.Subscription
import scala.concurrent.duration._
import scala.jdk.CollectionConverters._

class ImportJsonFileSuite extends munit.FunSuite with MongoImplicits {

  override val munitTimeout: Duration = 5.minutes

  private val maxWait = 5.minutes

  private val badLine = """{ "name" : """

  private val tempDir: Path = Files.createTempDirectory("import-json-suite")

  override def afterAll(): Unit = {
    File(tempDir).delete(swallowIOExceptions = true)
  }

  private def newDao(suffix: String): MongoDAO[Document] = new MongoDAO[Document](TestDatabase.provider, s"import-json-$suffix") {}

  private def withDao(suffix: String)(body: MongoDAO[Document] => Unit): Unit = {
    val dao = newDao(suffix)
    dao.drop().result(maxWait)
    try body(dao)
    finally dao.drop().result(maxWait)
  }

  private def withFile(lines: Seq[String])(body: Path => Unit): Unit = {
    val path = Files.createTempFile(tempDir, "import-json-", ".json")
    try {
      Files.write(path, lines.asJava, StandardCharsets.UTF_8)
      body(path)
    }
    finally Files.deleteIfExists(path)
  }

  private def docLines(count: Int, idOffset: Int = 0): Seq[String] = (0 until count).map(
    i => s"""{ "_id" : ${i + idOffset}, "value" : "v${i + idOffset}" }"""
  )

  private def count(dao: MongoDAO[Document]): Long = dao.count().result(maxWait)

  // 15a: characterization, GREEN before and after the change

  test("importJsonFile(file:) of a valid file imports all lines and leaves no temp file") {
    withDao("file-url") {
      dao =>
        val marker = "marker-" + java.util.UUID.randomUUID()
        withFile(docLines(3).map(_.stripSuffix(" }") + s""", "marker" : "$marker" }""")) {
          path =>
            val before = ImportTempFiles.snapshot()
            val result = dao.importJsonFile(path.toUri.toURL).result(maxWait)
            assertEquals(result.getInsertedCount, 3)
            assertEquals(count(dao), 3L)
            assertEquals(
              ImportTempFiles.leaked(before)(
                bytes => new String(bytes, "UTF-8").contains(marker)
              ),
              Set.empty[String]
            )
        }
    }
  }

  test("importJsonFile of a non-file URL imports and leaves no temp file") {
    val marker = "name-" + java.util.UUID.randomUUID()
    val server = com.sun.net.httpserver.HttpServer.create(new java.net.InetSocketAddress("localhost", 0), 0)
    server.createContext(
      "/good.json",
      exchange => {
        val bytes = s"""{ "marker" : "$marker" }""".getBytes("UTF-8")
        exchange.sendResponseHeaders(200, bytes.length.toLong)
        exchange.getResponseBody.write(bytes)
        exchange.close()
      }
    )
    server.start()
    try {
      withDao("http-url") {
        dao =>
          val before = ImportTempFiles.snapshot()
          val port   = server.getAddress.getPort
          val result = dao.importJsonFile(java.net.URI.create(s"http://localhost:$port/good.json").toURL).result(maxWait)
          assertEquals(result.getInsertedCount, 1)
          assertEquals(count(dao), 1L)
          assertEquals(
            ImportTempFiles.leaked(before)(
              bytes => new String(bytes, "UTF-8").contains(marker)
            ),
            Set.empty[String]
          )
      }
    }
    finally server.stop(0)
  }

  test("importJsonFile with a bad line 3 throws with the line number and the cause and imports nothing") {
    withDao("bad-line") {
      dao =>
        withFile(Seq(docLines(1).head, docLines(1, 1).head, badLine)) {
          path =>
            val e = intercept[IllegalArgumentException](dao.importJsonFile(File(path)))
            assert(e.getMessage.contains("line 3"), e.getMessage)
            assert(e.getCause != null)
            assertEquals(count(dao), 0L)
        }
    }
  }

  test("importJsonFile skips blank lines but counts them") {
    withDao("blank-lines") {
      dao =>
        withFile(Seq(docLines(1).head, "", "   ", docLines(1, 1).head)) {
          path =>
            assertEquals(dao.importJsonFile(File(path)).result(maxWait).getInsertedCount, 2)
        }
        withFile(Seq(docLines(1, 10).head, "", badLine)) {
          path =>
            val e = intercept[IllegalArgumentException](dao.importJsonFile(File(path)))
            assert(e.getMessage.contains("line 3"), e.getMessage)
        }
    }
  }

  test("importJsonFile of a missing file throws FileNotFoundException") {
    val dao = newDao("missing")
    intercept[java.io.FileNotFoundException](dao.importJsonFile(File(tempDir.resolve("does-not-exist.json"))))
  }

  test("importJsonFile of an empty file returns an acknowledged zero result") {
    withDao("empty") {
      dao =>
        withFile(Seq.empty) {
          path =>
            val result = dao.importJsonFile(File(path)).result(maxWait)
            assert(result.wasAcknowledged())
            assertEquals(result.getInsertedCount, 0)
            assertEquals(count(dao), 0L)
        }
    }
  }

  test("importJsonFile of an empty file or blank lines only can be subscribed once") {
    withDao("empty-once") {
      dao =>
        withFile(Seq("", "   ")) {
          path =>
            val observable = dao.importJsonFile(File(path))
            assertEquals(observable.result(maxWait).getInsertedCount, 0)
            intercept[IllegalStateException](observable.result(maxWait))
        }
    }
  }

  // 15b: tests for the two pass import

  // RED now: the listener is never called, today one bulkWrite of all lines
  test("importJsonFile writes 10500 lines in 11 batches and merges the result with shifted indices") {
    withDao("batches") {
      dao =>
        val sizes = new CopyOnWriteArrayList[Int]()
        dao.importBatchListener = (size: Int) => { sizes.add(size); () }
        withFile(docLines(10500)) {
          path =>
            val result = dao.importJsonFile(File(path), 1000).result(maxWait)
            assertEquals(sizes.asScala.toList, List.fill(10)(1000) :+ 500)
            assertEquals(result.getInsertedCount, 10500)
            val indices = result.getInserts.asScala.map(_.getIndex).toList
            assertEquals(indices.size, 10500)
            assertEquals(indices.sorted, (0 until 10500).toList)
            assertEquals(count(dao), 10500L)
        }
    }
  }

  // GREEN now (single parse pass before any write), must stay GREEN: batching must not write before the whole file is validated
  test("importJsonFile with a bad line 10400 writes nothing and names the line") {
    withDao("bad-late-line") {
      dao =>
        val sizes = new CopyOnWriteArrayList[Int]()
        dao.importBatchListener = (size: Int) => { sizes.add(size); () }
        val lines = docLines(10500).updated(10399, badLine)
        withFile(lines) {
          path =>
            val e = intercept[IllegalArgumentException](dao.importJsonFile(File(path), 1000))
            assert(e.getMessage.contains("line 10400"), e.getMessage)
            assertEquals(count(dao), 0L)
            assert(sizes.isEmpty)
        }
    }
  }

  // RED now: neither listener is called. The write of batch k must happen before batch k + 1 is parsed (pass 2 is O(batch))
  test("importJsonFile parses batch k + 1 only after batch k was handed to the write") {
    withDao("parse-order") {
      dao =>
        val parsed        = new AtomicInteger(0)
        val parsedAtBatch = new CopyOnWriteArrayList[Int]()
        dao.importParseListener = (_: Int) => { parsed.incrementAndGet(); () }
        dao.importBatchListener = (_: Int) => { parsedAtBatch.add(parsed.get()); () }
        withFile(docLines(3500)) {
          path =>
            dao.importJsonFile(File(path), 1000).result(maxWait)
            assertEquals(parsedAtBatch.asScala.toList, List(1000, 2000, 3000, 3500))
        }
    }
  }

  // RED now: today the listener is never called (one bulkWrite); the error itself surfaces today as well
  test("importJsonFile with a duplicate key in batch 3 fails and leaves batches 1 and 2 written") {
    withDao("duplicate-key") {
      dao =>
        val sizes = new CopyOnWriteArrayList[Int]()
        dao.importBatchListener = (size: Int) => { sizes.add(size); () }
        // line 2500 (batch 3) repeats the _id of line 1
        val lines = docLines(3500).updated(2499, docLines(1).head)
        withFile(lines) {
          path =>
            // the error is thrown by the observable, not by the call
            val observable = dao.importJsonFile(File(path), 1000)
            intercept[com.mongodb.MongoBulkWriteException](observable.result(maxWait))
            assertEquals(sizes.asScala.toList, List(1000, 1000, 1000))
            val written = count(dao)
            assert(written >= 2000L && written < 3000L, s"written: $written")
        }
    }
  }

  // GREEN now (the whole file is read in the call), must stay GREEN: the validated content is imported, not the later content of the original
  test("importJsonFile imports the validated content if the original changes before the subscription") {
    withDao("snapshot-content") {
      dao =>
        withFile(docLines(3)) {
          path =>
            val observable = dao.importJsonFile(File(path), 1000)
            Files.write(path, docLines(5, 100).asJava, StandardCharsets.UTF_8)
            val result = observable.result(maxWait)
            assertEquals(result.getInsertedCount, 3)
            assertEquals(count(dao), 3L)
        }
    }
  }

  // RED now: the snapshot listener is never called
  test("importJsonFile deletes the snapshot after completion") {
    withDao("snapshot-complete") {
      dao =>
        val snapshots = new CopyOnWriteArrayList[Path]()
        dao.importSnapshotListener = (path: Path) => { snapshots.add(path); () }
        withFile(docLines(10)) {
          path =>
            val observable = dao.importJsonFile(File(path), 4)
            assertEquals(snapshots.size, 1)
            // pass 1 wrote the snapshot, pass 2 has not run yet
            assert(Files.exists(snapshots.get(0)), "snapshot must exist until the observable terminates")
            observable.result(maxWait)
            assert(!Files.exists(snapshots.get(0)), s"snapshot left: ${snapshots.get(0)}")
        }
    }
  }

  // RED now: the snapshot listener is never called
  test("importJsonFile deletes the snapshot after an error") {
    withDao("snapshot-error") {
      dao =>
        val snapshots = new CopyOnWriteArrayList[Path]()
        dao.importSnapshotListener = (path: Path) => { snapshots.add(path); () }
        withFile(docLines(10).updated(5, docLines(1).head)) {
          path =>
            val observable = dao.importJsonFile(File(path), 4)
            assertEquals(snapshots.size, 1)
            intercept[com.mongodb.MongoBulkWriteException](observable.result(maxWait))
            assert(!Files.exists(snapshots.get(0)), s"snapshot left: ${snapshots.get(0)}")
        }
    }
  }

  // GREEN now (the temp file is deleted in the call), must stay GREEN with the deletion moved to the termination of the observable
  test("importJsonFile of a non-file URL leaves no temp file after an error of the observable") {
    val marker = "name-" + java.util.UUID.randomUUID()
    val server = com.sun.net.httpserver.HttpServer.create(new java.net.InetSocketAddress("localhost", 0), 0)
    server.createContext(
      "/dup.json",
      exchange => {
        val bytes = s"""{ "_id" : 1, "marker" : "$marker" }\n{ "_id" : 1, "marker" : "$marker" }""".getBytes("UTF-8")
        exchange.sendResponseHeaders(200, bytes.length.toLong)
        exchange.getResponseBody.write(bytes)
        exchange.close()
      }
    )
    server.start()
    try {
      withDao("http-error") {
        dao =>
          val before     = ImportTempFiles.snapshot()
          val port       = server.getAddress.getPort
          val observable = dao.importJsonFile(java.net.URI.create(s"http://localhost:$port/dup.json").toURL)
          intercept[com.mongodb.MongoBulkWriteException](observable.result(maxWait))
          assertEquals(
            ImportTempFiles.leaked(before)(
              bytes => new String(bytes, "UTF-8").contains(marker)
            ),
            Set.empty[String]
          )
      }
    }
    finally server.stop(0)
  }

  // RED now: batchSize is ignored
  test("importJsonFile with a batch size <= 0 throws IllegalArgumentException") {
    withDao("batch-size") {
      dao =>
        withFile(docLines(3)) {
          path =>
            intercept[IllegalArgumentException](dao.importJsonFile(File(path), 0))
            intercept[IllegalArgumentException](dao.importJsonFile(File(path), -1))
            assertEquals(count(dao), 0L)
        }
    }
  }

  // review follow-ups

  private def waitUntilGone(path: Path): Unit = {
    val arguments = java.lang.management.ManagementFactory.getRuntimeMXBean.getInputArguments.asScala
    assume(!arguments.contains("-XX:+DisableExplicitGC"), "System.gc() is disabled by -XX:+DisableExplicitGC")
    val deadline = System.nanoTime() + 2.minutes.toNanos
    while (Files.exists(path) && System.nanoTime() < deadline) {
      System.gc()
      // allocate garbage between the collections, so a collector that defers the work has a reason to run
      (0 until 16).foreach(
        _ => new Array[Byte](1024 * 1024)
      )
      Thread.sleep(100)
    }
    assert(!Files.exists(path), s"snapshot left: $path")
  }

  // the observable is not referenced after the method returned
  private def dropObservable(dao: MongoDAO[Document], path: Path): Path = {
    val snapshots = new CopyOnWriteArrayList[Path]()
    dao.importSnapshotListener = (snapshot: Path) => { snapshots.add(snapshot); () }
    dao.importJsonFile(File(path), 4)
    snapshots.get(0)
  }

  // the subscription is not referenced after the method returned and never requests
  private def subscribeWithoutRequest(dao: MongoDAO[Document], path: Path): Path = {
    val snapshots = new CopyOnWriteArrayList[Path]()
    dao.importSnapshotListener = (snapshot: Path) => { snapshots.add(snapshot); () }
    dao
      .importJsonFile(File(path), 4)
      .subscribe(new Observer[BulkWriteResult] {
        override def onSubscribe(subscription: Subscription): Unit = ()
        override def onNext(result: BulkWriteResult): Unit         = ()
        override def onError(e: Throwable): Unit                   = ()
        override def onComplete(): Unit                            = ()
      })
    snapshots.get(0)
  }

  test("importJsonFile fails a second subscription with an IllegalStateException") {
    withDao("second-subscription") {
      dao =>
        withFile(docLines(3)) {
          path =>
            val observable = dao.importJsonFile(File(path), 1000)
            assertEquals(observable.result(maxWait).getInsertedCount, 3)
            intercept[IllegalStateException](observable.result(maxWait))
            assertEquals(count(dao), 3L)
        }
    }
  }

  test("importJsonFile runs the batches on a thread of the I/O pool") {
    withDao("io-thread") {
      dao =>
        val threads = new CopyOnWriteArrayList[Thread]()
        val names   = new CopyOnWriteArrayList[String]()
        dao.importBatchListener = (_: Int) => { threads.add(Thread.currentThread()); names.add(Thread.currentThread().getName); () }
        withFile(docLines(10)) {
          path =>
            dao.importJsonFile(File(path), 4).result(maxWait)
            assertEquals(threads.size, 3)
            assert(!threads.asScala.exists(_ eq Thread.currentThread()))
            assert(names.asScala.forall(_.startsWith("mongocamp-gridfs-io-")), names.toString)
        }
    }
  }

  test("importJsonFile deletes the snapshot and stops after a cancel in the first batch") {
    withDao("cancel") {
      dao =>
        val sizes        = new CopyOnWriteArrayList[Int]()
        val snapshots    = new CopyOnWriteArrayList[Path]()
        val signals      = new CopyOnWriteArrayList[String]()
        val subscription = new AtomicReference[Subscription]()
        val cancelled    = new CountDownLatch(1)
        dao.importSnapshotListener = (path: Path) => { snapshots.add(path); () }
        dao.importBatchListener = (size: Int) => {
          sizes.add(size)
          subscription.get().unsubscribe()
          cancelled.countDown()
        }
        withFile(docLines(10)) {
          path =>
            dao
              .importJsonFile(File(path), 4)
              .subscribe(new Observer[BulkWriteResult] {
                override def onSubscribe(s: Subscription): Unit    = { subscription.set(s); s.request(1) }
                override def onNext(result: BulkWriteResult): Unit = { signals.add("next"); () }
                override def onError(e: Throwable): Unit           = { signals.add("error"); () }
                override def onComplete(): Unit                    = { signals.add("complete"); () }
              })
            assert(cancelled.await(maxWait.toSeconds, TimeUnit.SECONDS))
            assert(!Files.exists(snapshots.get(0)), s"snapshot left: ${snapshots.get(0)}")
            // a batch that is running while the cancel arrives is the only one that may be written
            Thread.sleep(1000)
            assertEquals(sizes.asScala.toList, List(4))
            assert(signals.isEmpty, signals.toString)
            assert(count(dao) <= 4L)
        }
    }
  }

  test("importJsonFile signals one error and deletes the snapshot when the executor rejects the second step") {
    withDao("rejected") {
      dao =>
        val sizes     = new CopyOnWriteArrayList[Int]()
        val snapshots = new CopyOnWriteArrayList[Path]()
        val errors    = new CopyOnWriteArrayList[Throwable]()
        val signals   = new AtomicInteger(0)
        val done      = new CountDownLatch(1)
        val calls     = new AtomicInteger(0)
        val original  = dao.importExecutor
        dao.importSnapshotListener = (path: Path) => { snapshots.add(path); () }
        dao.importBatchListener = (size: Int) => { sizes.add(size); () }
        dao.importExecutor = new Executor {
          override def execute(command: Runnable): Unit = {
            if (calls.incrementAndGet() > 1) throw new RejectedExecutionException("rejected by the test")
            original.execute(command)
          }
        }
        try {
          withFile(docLines(10)) {
            path =>
              dao
                .importJsonFile(File(path), 4)
                .subscribe(new Observer[BulkWriteResult] {
                  override def onSubscribe(s: Subscription): Unit    = s.request(1)
                  override def onNext(result: BulkWriteResult): Unit = { signals.incrementAndGet(); () }
                  override def onError(e: Throwable): Unit           = { errors.add(e); signals.incrementAndGet(); done.countDown() }
                  override def onComplete(): Unit                    = { signals.incrementAndGet(); () }
                })
              assert(done.await(maxWait.toSeconds, TimeUnit.SECONDS))
              assertEquals(errors.size, 1)
              assert(errors.get(0).isInstanceOf[RejectedExecutionException], errors.get(0).toString)
              assertEquals(signals.get, 1)
              assert(!Files.exists(snapshots.get(0)), s"snapshot left: ${snapshots.get(0)}")
              assertEquals(sizes.asScala.toList, List(4))
          }
        }
        finally dao.importExecutor = original
    }
  }

  test("importJsonFile cancelled from another thread while a write runs signals nothing and deletes the snapshot") {
    withDao("cancel-foreign") {
      dao =>
        val sizes        = new CopyOnWriteArrayList[Int]()
        val snapshots    = new CopyOnWriteArrayList[Path]()
        val signals      = new CopyOnWriteArrayList[String]()
        val subscription = new AtomicReference[Subscription]()
        val batchStarted = new CountDownLatch(1)
        dao.importSnapshotListener = (path: Path) => { snapshots.add(path); () }
        dao.importBatchListener = (size: Int) => { sizes.add(size); batchStarted.countDown() }
        withFile(docLines(5000)) {
          path =>
            dao
              .importJsonFile(File(path), 2500)
              .subscribe(new Observer[BulkWriteResult] {
                override def onSubscribe(s: Subscription): Unit    = { subscription.set(s); s.request(1) }
                override def onNext(result: BulkWriteResult): Unit = { signals.add("next"); () }
                override def onError(e: Throwable): Unit           = { signals.add("error"); () }
                override def onComplete(): Unit                    = { signals.add("complete"); () }
              })
            assert(batchStarted.await(maxWait.toSeconds, TimeUnit.SECONDS))
            subscription.get().unsubscribe()
            val deadline = System.nanoTime() + maxWait.toNanos
            while (Files.exists(snapshots.get(0)) && System.nanoTime() < deadline) Thread.sleep(50)
            assert(!Files.exists(snapshots.get(0)), s"snapshot left: ${snapshots.get(0)}")
            assert(signals.isEmpty, signals.toString)
            // the batch that was running is the only one that may be written
            assert(sizes.size <= 2 && sizes.get(0) == 2500, sizes.toString)
            assert(count(dao) <= sizes.asScala.sum.toLong)
        }
    }
  }

  test("importJsonFile fails a request of 0 with an IllegalArgumentException and deletes the snapshot") {
    withDao("request-zero") {
      dao =>
        val snapshots = new CopyOnWriteArrayList[Path]()
        val errors    = new CopyOnWriteArrayList[Throwable]()
        dao.importSnapshotListener = (path: Path) => { snapshots.add(path); () }
        withFile(docLines(10)) {
          path =>
            dao
              .importJsonFile(File(path), 4)
              .subscribe(new Observer[BulkWriteResult] {
                override def onSubscribe(s: Subscription): Unit    = s.request(0)
                override def onNext(result: BulkWriteResult): Unit = ()
                override def onError(e: Throwable): Unit           = { errors.add(e); () }
                override def onComplete(): Unit                    = ()
              })
            assertEquals(errors.size, 1)
            assert(errors.get(0).isInstanceOf[IllegalArgumentException], errors.get(0).toString)
            assert(!Files.exists(snapshots.get(0)), s"snapshot left: ${snapshots.get(0)}")
            assertEquals(count(dao), 0L)
        }
    }
  }

  test("importJsonFile deletes the snapshot of an observable that is never subscribed when it is garbage collected") {
    withDao("never-subscribed") {
      dao =>
        withFile(docLines(10)) {
          path =>
            val snapshot = dropObservable(dao, path)
            waitUntilGone(snapshot)
        }
    }
  }

  test("importJsonFile deletes the snapshot of a subscription that never requests when it is garbage collected") {
    withDao("never-requested") {
      dao =>
        withFile(docLines(10)) {
          path =>
            val snapshot = subscribeWithoutRequest(dao, path)
            waitUntilGone(snapshot)
        }
    }
  }

  test("importJsonFile names a snapshot that changed after the validation") {
    withDao("snapshot-changed") {
      dao =>
        val snapshots = new CopyOnWriteArrayList[Path]()
        dao.importSnapshotListener = (path: Path) => { snapshots.add(path); () }
        withFile(docLines(3)) {
          path =>
            val observable = dao.importJsonFile(File(path), 1000)
            Files.write(snapshots.get(0), Seq(docLines(1).head, badLine).asJava, StandardCharsets.UTF_8)
            val e = intercept[IllegalStateException](observable.result(maxWait))
            assert(e.getMessage.contains("changed after validation") && e.getMessage.contains("line 2"), e.getMessage)
            assertEquals(count(dao), 0L)
        }
    }
  }

  test("importJsonFile reports a duplicate key in batch 3 with the merged result and the indices of the file") {
    withDao("duplicate-key-merged") {
      dao =>
        // two blank lines in front: the indices count documents, not lines. The document with index 2499 (batch 3) repeats the _id of document 0
        val lines = Seq("", "   ") ++ docLines(3500).updated(2499, docLines(1).head)
        withFile(lines) {
          path =>
            val observable = dao.importJsonFile(File(path), 1000)
            val e          = intercept[com.mongodb.MongoBulkWriteException](observable.result(maxWait))
            assertEquals(e.getWriteErrors.size, 1)
            assertEquals(e.getWriteErrors.get(0).getIndex, 2499)
            assert(e.getWriteResult.wasAcknowledged())
            assertEquals(e.getWriteResult.getInsertedCount.toLong, count(dao))
            assert(e.getWriteResult.getInsertedCount >= 2000)
        }
    }
  }

  test("the batch size of the configuration falls back to the default for an invalid value, 0 and a negative value") {
    def size(value: String): Int = MongoDAO.importBatchSizeOf(ConfigFactory.parseString(s"dev.mongocamp.mongodb.import.batchSize = $value"))
    assertEquals(size("7"), 7)
    assertEquals(size("\"abc\""), MongoDAO.DefaultImportBatchSize)
    assertEquals(size("0"), MongoDAO.DefaultImportBatchSize)
    assertEquals(size("-5"), MongoDAO.DefaultImportBatchSize)
    assertEquals(MongoDAO.importBatchSizeOf(ConfigFactory.empty()), MongoDAO.DefaultImportBatchSize)
  }

  test("the result merger shifts the indices by the offset of the batch and sums the counts") {
    val merger = new MongoDAO.ImportResultMerger()
    val first  = com.mongodb.bulk.BulkWriteResult.acknowledged(
      2,
      0,
      0,
      0,
      java.util.Collections.emptyList(),
      java.util.Arrays.asList(new com.mongodb.bulk.BulkWriteInsert(0, new BsonInt32(1)), new com.mongodb.bulk.BulkWriteInsert(1, new BsonInt32(2)))
    )
    val second = com.mongodb.bulk.BulkWriteResult.acknowledged(
      1,
      0,
      0,
      0,
      java.util.Collections.emptyList(),
      java.util.Collections.singletonList(new com.mongodb.bulk.BulkWriteInsert(0, new BsonInt32(3)))
    )
    merger.add(first, 0)
    merger.add(second, 2)
    val result = merger.result()
    assert(result.wasAcknowledged())
    assertEquals(result.getInsertedCount, 3)
    assertEquals(result.getInserts.asScala.map(_.getIndex).toList, List(0, 1, 2))
  }

  test("the result merger of an unacknowledged batch yields an unacknowledged result") {
    val merger = new MongoDAO.ImportResultMerger()
    merger.add(com.mongodb.bulk.BulkWriteResult.acknowledged(1, 0, 0, 0, java.util.Collections.emptyList(), java.util.Collections.emptyList()), 0)
    merger.add(com.mongodb.bulk.BulkWriteResult.unacknowledged(), 1)
    assert(!merger.result().wasAcknowledged())
  }

  test("importJsonFile signals an exception of onNext as one onError without onComplete") {
    withDao("observer-onnext-throws") {
      dao =>
        val snapshots = new CopyOnWriteArrayList[Path]()
        dao.importSnapshotListener = (path: Path) => { snapshots.add(path); () }
        val failure  = new IllegalStateException("onNext failed")
        val errors   = new CopyOnWriteArrayList[Throwable]()
        val complete = new AtomicInteger(0)
        val done     = new CountDownLatch(1)
        withFile(docLines(3)) {
          path =>
            dao
              .importJsonFile(File(path), 2)
              .subscribe(new Observer[BulkWriteResult] {
                override def onSubscribe(subscription: Subscription): Unit = subscription.request(1)
                override def onNext(result: BulkWriteResult): Unit         = throw failure
                override def onError(e: Throwable): Unit                   = {
                  errors.add(e)
                  done.countDown()
                }
                override def onComplete(): Unit = {
                  complete.incrementAndGet()
                  done.countDown()
                }
              })
            assert(done.await(1, TimeUnit.MINUTES), "no terminal signal")
            // give a wrong second signal the chance to arrive
            Thread.sleep(200)
            assertEquals(errors.size, 1)
            assert(errors.get(0) eq failure)
            assertEquals(complete.get, 0)
            assertEquals(snapshots.size, 1)
            assert(!Files.exists(snapshots.get(0)), s"snapshot left: ${snapshots.get(0)}")
        }
    }
  }
}
