package dev.mongocamp.driver.mongodb

import better.files.File
import com.mongodb.bulk.BulkWriteError
import com.mongodb.bulk.BulkWriteInsert
import com.mongodb.bulk.BulkWriteUpsert
import com.mongodb.MongoBulkWriteException
import com.typesafe.config.Config
import com.typesafe.config.ConfigException
import com.typesafe.scalalogging.Logger
import dev.mongocamp.driver.mongodb.bson.BsonConverter
import dev.mongocamp.driver.mongodb.bson.DocumentHelper
import dev.mongocamp.driver.mongodb.database._
import dev.mongocamp.driver.mongodb.gridfs.GridFSIo
import dev.mongocamp.driver.mongodb.operation.Crud
import dev.mongocamp.driver.mongodb.utils.FileUtils
import io.circe.Decoder
import java.io.BufferedReader
import java.io.FileNotFoundException
import java.io.IOException
import java.lang.ref.Cleaner
import java.net.URI
import java.net.URL
import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.nio.file.Path
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference
import java.util.concurrent.Executor
import java.util.concurrent.TimeUnit
import java.util.Date
import org.bson.BsonDocument
import org.mongodb.scala.bson.conversions.Bson
import org.mongodb.scala.bsonDocumentToDocument
import org.mongodb.scala.model.changestream.ChangeStreamDocument
import org.mongodb.scala.model.changestream.FullDocument
import org.mongodb.scala.model.Accumulators._
import org.mongodb.scala.model.Aggregates._
import org.mongodb.scala.model.Filters._
import org.mongodb.scala.model.Projections
import org.mongodb.scala.BulkWriteResult
import org.mongodb.scala.Document
import org.mongodb.scala.MongoCollection
import org.mongodb.scala.Observable
import org.mongodb.scala.Observer
import org.mongodb.scala.SingleObservable
import org.mongodb.scala.Subscription
import scala.collection.mutable.ArrayBuffer
import scala.concurrent.duration.Duration
import scala.jdk.CollectionConverters._
import scala.reflect.ClassTag
import scala.util.control.NonFatal
import scala.util.Using

abstract class MongoDAO[A](provider: DatabaseProvider, collectionName: String)(implicit ct: ClassTag[A], decoder: Decoder[A]) extends Crud[A] {

  // resolved like `collection`: an unqualified collection name follows setDefaultDatabaseName, a qualified name ("db:coll") keeps its database
  def databaseName: String = provider.guessDatabaseName(collectionName)

  val name: String = provider.guessName(collectionName)

  /** The provider this DAO works on, e.g. to tell apart DAOs with the same collection name on different servers. */
  def databaseProvider: DatabaseProvider = provider

  private[mongodb] def elementClassName: String = ct.runtimeClass.getName

  // the plain collection together with the client generation and the database name it was built for, derived collections are never stored here
  @volatile private var cachedCollection: (Long, String, MongoCollection[Document]) = (-1L, null, null)

  def collection: MongoCollection[Document] = {
    // creates a missing client first, so the generation read below is the one of the client the collection is built for
    provider.client
    val generation = provider.clientGeneration
    // resolved like provider.collection does: an unqualified name follows setDefaultDatabaseName
    val resolvedDatabaseName = provider.guessDatabaseName(collectionName)
    val cached               = cachedCollection
    if (cached._3 != null && cached._1 == generation && cached._2 == resolvedDatabaseName) {
      cached._3
    }
    else {
      val created = provider.collection(collectionName)
      cachedCollection = (generation, resolvedDatabaseName, created)
      created
    }
  }

  def topologyType(): Observable[TopologyType.TopologyType] = provider.topologyType()

  def addChangeObserver(observer: ChangeObserver[A]): ChangeObserver[A] = {
    coll.watch[Document]().subscribe(changeAdapter(observer))
    observer
  }

  def addChangeObserver(observer: ChangeObserver[A], fullDocument: FullDocument): ChangeObserver[A] = {
    addChangeObserver(observer, fullDocument, Seq.empty, None)
  }

  def addChangeObserver(observer: ChangeObserver[A], fullDocument: FullDocument, pipeline: Seq[Bson]): ChangeObserver[A] = {
    addChangeObserver(observer, fullDocument, pipeline, None)
  }

  def addChangeObserver(observer: ChangeObserver[A], fullDocument: FullDocument, pipeline: Seq[Bson], resumeAfter: Option[BsonDocument]): ChangeObserver[A] = {
    watchChanges(observer, fullDocument, pipeline, resumeAfter)
    observer
  }

  def addChangeObserver(observer: TypedChangeObserver[A]): TypedChangeObserver[A] = {
    coll.watch[Document]().subscribe(changeAdapter(observer))
    observer
  }

  def addChangeObserver(observer: TypedChangeObserver[A], fullDocument: FullDocument): TypedChangeObserver[A] = {
    addChangeObserver(observer, fullDocument, Seq.empty, None)
  }

  def addChangeObserver(observer: TypedChangeObserver[A], fullDocument: FullDocument, pipeline: Seq[Bson]): TypedChangeObserver[A] = {
    addChangeObserver(observer, fullDocument, pipeline, None)
  }

  def addChangeObserver(
    observer: TypedChangeObserver[A],
    fullDocument: FullDocument,
    pipeline: Seq[Bson],
    resumeAfter: Option[BsonDocument]
  ): TypedChangeObserver[A] = {
    watchChanges(observer, fullDocument, pipeline, resumeAfter)
    observer
  }

  private def watchChanges(
    observer: CancellableChangeObserver[?, A],
    fullDocument: FullDocument,
    pipeline: Seq[Bson],
    resumeAfter: Option[BsonDocument]
  ): Unit = {
    val baseStream  = if (pipeline.nonEmpty) coll.watch[Document](pipeline) else coll.watch[Document]()
    val withFullDoc = baseStream.fullDocument(fullDocument)
    val finalStream = resumeAfter.fold(withFullDoc)(
      token => withFullDoc.resumeAfter(token)
    )
    finalStream.subscribe(changeAdapter(observer))
  }

  private[mongodb] def changeAdapter(observer: CancellableChangeObserver[?, A]): Observer[ChangeStreamDocument[Document]] =
    new Observer[ChangeStreamDocument[Document]] {
      override def onSubscribe(s: Subscription): Unit                  = observer.onSubscribe(s)
      override def onError(e: Throwable): Unit                         = observer.onError(e)
      override def onComplete(): Unit                                  = observer.onComplete()
      override def onNext(event: ChangeStreamDocument[Document]): Unit =
        observer.onRawEvent(event, document => documentToObject(document, decoder), ct.runtimeClass == classOf[Document])
    }

  def collectionStatus: Observable[CollectionStatus] = {
    provider
      .runCommand(Map("collStats" -> name), databaseName)
      .map(
        document => CollectionStatus(document)
      )
  }

  def compact: Observable[Option[CompactResult]] = {
    val startDate = new Date()
    provider
      .runCommand(Map("compact" -> name), databaseName)
      .map(
        document => CompactResult(s"$databaseName${DatabaseProvider.CollectionSeparator}$name", document, startDate)
      )
  }

  /** @param sampleSize
    *   use sample size greater 0 for better performance on big collections
    * @return
    *   List of column names
    */
  def columnNames(sampleSize: Int, maxWait: Int): List[String] = {
    columnNames(sampleSize, Duration(maxWait, TimeUnit.SECONDS))
  }

  def columnNames(sampleSize: Int = 0, maxWait: Duration = DefaultMaxWaitDuration): List[String] = {
    val projectStage = project(Projections.computed("tempArray", equal("$objectToArray", "$$ROOT")))
    val unwindStage  = unwind("$tempArray")
    val groupStage   = group("_id", addToSet("keySet", "$tempArray.k"))
    val pipeline     = {
      if (sampleSize > 0) {
        List(sample(sampleSize), projectStage, unwindStage, groupStage)
      }
      else {
        List(projectStage, unwindStage, groupStage)
      }
    }

    Raw
      .findAggregated(pipeline)
      .resultOption(maxWait)
      .flatMap(_.get("keySet"))
      .map(
        keySet => BsonConverter.fromBson(keySet).asInstanceOf[List[String]]
      )
      .getOrElse(List.empty)
  }

  protected def coll: MongoCollection[Document] = collection

  // internal object for raw document access
  object Raw extends MongoDAO[Document](provider, collectionName)

  /** Imports a file with one JSON document per line in two passes.
    *
    * Pass 1 runs in this call: it reads the whole file, parses every non-blank line (and discards the result) and copies the file to a temporary snapshot. If a
    * line cannot be parsed, nothing is imported and an [[IllegalArgumentException]] with the line number (cause: the parse exception) is thrown. Blank lines
    * are skipped but still counted in the line number. The original file is not read after the call returns.
    *
    * Pass 2 runs when the returned observable is subscribed: it re-reads the snapshot, parses again and writes batches of
    * `dev.mongocamp.mongodb.import.batchSize` documents (default 1000) one after the other. Reading and parsing run on threads of the shared I/O pool of the
    * library (`mongocamp-gridfs-io-*`), only one batch of documents is held in memory. The result is the merge of the results of all batches (it holds one
    * insert per document, the indices are the document indices of the file without the blank lines). The snapshot is deleted when the observable terminates
    * (completion, error or cancel). A write error (for example a duplicate key) in batch k fails the observable and leaves the batches before k written. The
    * [[com.mongodb.MongoBulkWriteException]] is rebuilt: its result is the merge of the batches 1 to k and its error indices are relative to the file. A batch
    * that was sent already can still land after an error or a cancel.
    *
    * The observable can be subscribed once, a second subscription fails with an [[IllegalStateException]]. If it is never subscribed, the snapshot is deleted
    * when the observable is garbage collected.
    *
    * `onNext`, `onComplete` and `onError` of the observer run on a thread of the I/O pool, with these exceptions: for an empty file (no documents) `onNext` and
    * `onComplete` run synchronously on the thread that calls `subscribe`; the second subscription (`onError`) is signalled on the thread that calls
    * `subscribe`, and so is a rejected execution of the pool (on the thread of `request`, or of the callback of the driver for a later batch). A NonFatal
    * exception thrown by `onNext` is signalled as `onError` (once, `onComplete` does not follow), the snapshot is deleted before. An exception thrown by
    * `onError` or `onComplete` is logged.
    *
    * @throws java.io.FileNotFoundException
    *   if the file does not exist
    */
  def importJsonFile(file: File): SingleObservable[BulkWriteResult] = importJsonFile(file, MongoDAO.configuredImportBatchSize)

  // test seams of the import, no public API: the size of every written batch, the path of the validated snapshot and the line number of every
  // document parsed for writing
  private[mongodb] var importBatchListener: Int => Unit                   = _ => ()
  private[mongodb] var importSnapshotListener: java.nio.file.Path => Unit = _ => ()
  private[mongodb] var importParseListener: Int => Unit                   = _ => ()

  // runs every step of pass 2 (reading and parsing a batch, subscribing its write) on the shared I/O pool; tests replace it
  @volatile private[mongodb] var importExecutor: Executor = GridFSIo.Executor

  private[mongodb] def importJsonFile(file: File, batchSize: Int): SingleObservable[BulkWriteResult] = {
    if (batchSize <= 0) {
      throw new IllegalArgumentException(s"The batch size of the import must be greater than 0, was $batchSize")
    }
    if (!file.exists) {
      throw new FileNotFoundException(s"File to import does not exist: ${file.pathAsString}")
    }
    // pass 1: validate every line and copy the validated content to the snapshot
    val snapshotPath = Files.createTempFile("mongodb-driver-import-snapshot", ".json")
    var keepSnapshot = false
    try {
      val documents =
        Using.resources(Files.newBufferedReader(file.path, StandardCharsets.UTF_8), Files.newBufferedWriter(snapshotPath, StandardCharsets.UTF_8)) {
          (reader, writer) =>
            var count      = 0
            var lineNumber = 0
            Iterator.continually(reader.readLine()).takeWhile(_ != null).foreach {
              line =>
                lineNumber += 1
                if (line.trim.nonEmpty) {
                  parseImportLine(line, lineNumber, file.pathAsString)
                  count += 1
                }
                writer.write(line)
                writer.newLine()
            }
            count
        }
      if (documents == 0) {
        new EmptyImportObservable()
      }
      else {
        importSnapshotListener(snapshotPath)
        val observable = new ImportObservable(new MongoDAO.ImportSnapshot(snapshotPath), file.pathAsString, batchSize)
        keepSnapshot = true
        observable
      }
    }
    finally
      if (!keepSnapshot) new MongoDAO.ImportSnapshot(snapshotPath).delete()
  }

  private def parseImportLine(line: String, lineNumber: Int, source: String): Document = {
    try DocumentHelper.documentFromJsonString(line).get
    catch {
      case e: Exception =>
        throw new IllegalArgumentException(s"Cannot parse line $lineNumber of $source, nothing was imported: ${e.getMessage}", e)
      case e: StackOverflowError =>
        throw new IllegalArgumentException(s"Cannot parse line $lineNumber of $source, nothing was imported: the document is nested too deeply", e)
    }
  }

  // pass 2 parses lines that pass 1 validated, so a failure means the snapshot was changed on disk
  private def parseSnapshotLine(line: String, lineNumber: Int, source: String): Document = {
    try DocumentHelper.documentFromJsonString(line).get
    catch {
      case e: Exception =>
        throw new IllegalStateException(
          s"The snapshot of $source changed after validation: cannot parse line $lineNumber, batches before were written: ${e.getMessage}",
          e
        )
    }
  }

  // the observable of an import without documents: like the other one it can be subscribed once, but it has no snapshot
  private class EmptyImportObservable extends SingleObservable[BulkWriteResult] {
    private val subscribed = new AtomicBoolean(false)

    override def subscribe(observer: Observer[? >: BulkWriteResult]): Unit = {
      if (subscribed.compareAndSet(false, true)) {
        SingleObservable(com.mongodb.bulk.BulkWriteResult.acknowledged(0, 0, 0, 0, java.util.Collections.emptyList(), java.util.Collections.emptyList()))
          .subscribe(observer)
      }
      else {
        observer.onSubscribe(new Subscription {
          override def request(n: Long): Unit  = ()
          override def unsubscribe(): Unit     = ()
          override def isUnsubscribed: Boolean = true
        })
        observer.onError(new IllegalStateException("The observable of this import can be subscribed only once, call importJsonFile again"))
      }
    }
  }

  // pass 2 of the import: one subscription, the snapshot is owned by it from the subscription on
  private class ImportObservable(snapshot: MongoDAO.ImportSnapshot, source: String, batchSize: Int) extends SingleObservable[BulkWriteResult] {
    MongoDAO.registerObservableForCleanup(this, snapshot)

    override def subscribe(observer: Observer[? >: BulkWriteResult]): Unit = {
      try {
        if (snapshot.claim()) {
          val subscription = new ImportSubscription(snapshot, source, batchSize, observer, importExecutor)
          // a subscription that is dropped without a termination would leave the snapshot behind
          MongoDAO.registerSubscriptionForCleanup(subscription, snapshot)
          try observer.onSubscribe(subscription)
          catch {
            case t: Throwable =>
              subscription.unsubscribe()
              throw t
          }
        }
        else {
          observer.onSubscribe(new Subscription {
            override def request(n: Long): Unit  = ()
            override def unsubscribe(): Unit     = ()
            override def isUnsubscribed: Boolean = true
          })
          observer.onError(new IllegalStateException("The observable of this import can be subscribed only once, call importJsonFile again"))
        }
      }
      finally java.lang.ref.Reference.reachabilityFence(this)
    }
  }

  private class ImportSubscription(
    snapshot: MongoDAO.ImportSnapshot,
    source: String,
    batchSize: Int,
    observer: Observer[? >: BulkWriteResult],
    executor: Executor
  ) extends Subscription {
    private val started    = new AtomicBoolean(false)
    private val terminated = new AtomicBoolean(false)

    // the subscription of the running write; the sentinel marks a cancel, a subscription that arrives after it is cancelled at once
    private val inner             = new AtomicReference[Subscription](null)
    private val cancelledSentinel = new Subscription {
      override def request(n: Long): Unit  = ()
      override def unsubscribe(): Unit     = ()
      override def isUnsubscribed: Boolean = true
    }
    @volatile private var reader: BufferedReader = null

    // only touched by the one running step (the next step starts from the completion of the write of the previous one)
    private var lineNumber = 0
    private var offset     = 0
    private val merger     = new MongoDAO.ImportResultMerger()

    override def request(n: Long): Unit = {
      if (n <= 0) finish(Left(new IllegalArgumentException("The demand of a subscription must be greater than 0")))
      else if (started.compareAndSet(false, true)) schedule()
    }

    override def unsubscribe(): Unit = {
      if (terminated.compareAndSet(false, true)) {
        cancelInner()
        cleanUp()
      }
    }

    // swaps in the sentinel and cancels the previous subscription (once, only the thread that swaps it out gets it)
    private def cancelInner(): Unit = {
      val previous = inner.getAndSet(cancelledSentinel)
      if (previous != null && (previous ne cancelledSentinel)) previous.unsubscribe()
    }

    override def isUnsubscribed: Boolean = terminated.get()

    // every step (reading and parsing a batch, subscribing the write) runs on the I/O pool, never on the callback thread of the driver
    private def schedule(): Unit = {
      try
        executor.execute(new Runnable {
          override def run(): Unit = writeNextBatch()
        })
      catch {
        case NonFatal(e)  => finish(Left(e))
        case t: Throwable =>
          abort(t)
          throw t
      }
    }

    private def readBatch(): Seq[Document] = {
      val docs = new ArrayBuffer[Document]()
      var eof  = false
      while (!eof && docs.size < batchSize) {
        val line = reader.readLine()
        if (line == null) {
          eof = true
        }
        else {
          lineNumber += 1
          if (line.trim.nonEmpty) {
            docs.+=(parseSnapshotLine(line, lineNumber, source))
            importParseListener(lineNumber)
          }
        }
      }
      docs.toSeq
    }

    private def writeNextBatch(): Unit = {
      if (!terminated.get()) {
        try {
          if (reader == null) {
            reader = Files.newBufferedReader(snapshot.path, StandardCharsets.UTF_8)
            if (terminated.get()) closeReader()
          }
          val batch = readBatch()
          if (batch.isEmpty) {
            finish(Right(merger.result()))
          }
          else {
            importBatchListener(batch.size)
            val batchOffset = offset
            offset += batch.size
            Raw
              .bulkWriteMany(batch)
              .subscribe(new Observer[BulkWriteResult] {
                override def onSubscribe(subscription: Subscription): Unit = {
                  // the previous write is complete, replace its subscription unless a cancel set the sentinel meanwhile
                  var replaced  = false
                  var cancelled = false
                  while (!replaced && !cancelled) {
                    val previous = inner.get()
                    if (previous eq cancelledSentinel) cancelled = true
                    else replaced = inner.compareAndSet(previous, subscription)
                  }
                  if (cancelled || terminated.get()) subscription.unsubscribe()
                  // a cancel between the swap and this call can still reach the subscription at the same time (the driver subscription
                  // tolerates it, the result is dropped)
                  else subscription.request(1)
                }
                override def onNext(result: BulkWriteResult): Unit = merger.add(result, batchOffset)
                override def onError(e: Throwable): Unit           = finish(Left(relativeToFile(e, batchOffset)))
                override def onComplete(): Unit                    = schedule()
              })
          }
        }
        catch {
          case NonFatal(e)  => finish(Left(e))
          case t: Throwable =>
            abort(t)
            throw t
        }
      }
    }

    // the exception of batch k reports the batch only: rebuild it with the result of all batches so far and indices relative to the file
    private def relativeToFile(e: Throwable, batchOffset: Int): Throwable = {
      e match {
        case bulk: MongoBulkWriteException =>
          merger.add(bulk.getWriteResult, batchOffset)
          val errors = new java.util.ArrayList[BulkWriteError]()
          bulk.getWriteErrors.asScala.foreach(
            error => errors.add(new BulkWriteError(error.getCode, error.getMessage, error.getDetails, error.getIndex + batchOffset))
          )
          val rebuilt = new MongoBulkWriteException(merger.result(), errors, bulk.getWriteConcernError, bulk.getServerAddress, bulk.getErrorLabels)
          rebuilt.addSuppressed(bulk)
          rebuilt
        case other => other
      }
    }

    private def closeReader(): Unit = {
      val current = reader
      if (current != null) {
        try current.close()
        catch {
          case _: IOException => ()
        }
      }
    }

    private def cleanUp(): Unit = {
      closeReader()
      snapshot.delete()
    }

    // a fatal error: terminate, tell the observer once as far as possible (best effort), the error is rethrown to the caller
    private def abort(t: Throwable): Unit = {
      if (terminated.compareAndSet(false, true)) {
        cancelInner()
        cleanUp()
        try observer.onError(t)
        catch {
          case e: Throwable => MongoDAO.Log.error(s"observer failed in onError: ${e.getMessage}", e)
        }
      }
    }

    private def signal(name: String)(body: => Unit): Unit = {
      try body
      catch {
        case NonFatal(e) => MongoDAO.Log.error(s"observer failed in $name: ${e.getMessage}", e)
      }
    }

    // the snapshot is deleted before the observer is signalled, so it is gone when the observer sees the end
    private def finish(outcome: Either[Throwable, BulkWriteResult]): Unit = {
      if (terminated.compareAndSet(false, true)) {
        cleanUp()
        outcome match {
          case Left(e) =>
            // a write that is still running is cancelled, a batch that was sent already can still land
            cancelInner()
            signal("onError")(observer.onError(e))
          case Right(result) =>
            // like GridFSStreamObservable: a NonFatal exception of onNext is signalled as onError and onComplete does not follow
            val failure =
              try {
                observer.onNext(result)
                None
              }
              catch {
                case NonFatal(e) => Some(e)
              }
            failure match {
              case Some(e) => signal("onError")(observer.onError(e))
              case None    => signal("onComplete")(observer.onComplete())
            }
        }
      }
    }
  }

  def importJsonFile(url: URL): SingleObservable[BulkWriteResult] = {
    if (url.getProtocol == "file") {
      importJsonFile(File(url))
    }
    else {
      val file = FileUtils.getFile(url)
      // the snapshot of pass 1 holds the validated content, so the downloaded copy is not needed after the call (also when pass 1 fails)
      try importJsonFile(file)
      finally file.delete()
    }
  }

  def importJsonFile(uri: URI): SingleObservable[BulkWriteResult] = importJsonFile(uri.toURL)

  override def toString: String = "%s:%s".format(databaseName, name)
}

object MongoDAO {

  private[mongodb] val DefaultImportBatchSize = 1000

  private val Log = Logger(classOf[MongoDAO[?]])

  private object ImportConfig extends ConfigHelper

  // an invalid value (not a number) or a value <= 0 (an import without batches makes no sense) falls back to the default
  private[mongodb] def configuredImportBatchSize: Int = importBatchSizeOf(ImportConfig.conf)

  private[mongodb] def importBatchSizeOf(conf: Config): Int = {
    val size =
      try conf.getInt("dev.mongocamp.mongodb.import.batchSize")
      catch {
        case _: ConfigException => DefaultImportBatchSize
      }
    if (size > 0) size else DefaultImportBatchSize
  }

  // the validated copy of an import file, deleted when the import terminates
  private[mongodb] class ImportSnapshot(val path: Path) {
    private val claimed = new AtomicBoolean(false)

    // true for the one subscription that owns the snapshot from now on
    def claim(): Boolean = claimed.compareAndSet(false, true)

    def delete(): Unit =
      try Files.deleteIfExists(path)
      catch {
        case _: IOException => ()
      }
  }

  // merges the results of the batches of an import: counts are summed, the indices of inserts and upserts are shifted by the offset of their batch
  private[mongodb] class ImportResultMerger {
    private var inserted     = 0
    private var matched      = 0
    private var deleted      = 0
    private var modified     = 0
    private val upserts      = new java.util.ArrayList[BulkWriteUpsert]()
    private val inserts      = new java.util.ArrayList[BulkWriteInsert]()
    private var acknowledged = true

    def add(result: BulkWriteResult, batchOffset: Int): Unit = {
      if (result.wasAcknowledged()) {
        inserted += result.getInsertedCount
        matched += result.getMatchedCount
        deleted += result.getDeletedCount
        modified += result.getModifiedCount
        result.getUpserts.asScala.foreach(
          upsert => upserts.add(new BulkWriteUpsert(upsert.getIndex + batchOffset, upsert.getId))
        )
        result.getInserts.asScala.foreach(
          insert => inserts.add(new BulkWriteInsert(insert.getIndex + batchOffset, insert.getId))
        )
      }
      else {
        acknowledged = false
      }
    }

    def result(): BulkWriteResult = {
      if (acknowledged) com.mongodb.bulk.BulkWriteResult.acknowledged(inserted, matched, deleted, modified, upserts, inserts)
      else com.mongodb.bulk.BulkWriteResult.unacknowledged()
    }
  }

  private val SnapshotCleaner = Cleaner.create()

  private def register(owner: AnyRef, action: Runnable): Unit = {
    SnapshotCleaner.register(owner, action)
    ()
  }

  // an observable that is dropped without a subscription would leave its snapshot in the temp directory: delete it when the observable is garbage
  // collected (the actions must not reference their owner)
  private[mongodb] def registerObservableForCleanup(owner: AnyRef, snapshot: ImportSnapshot): Unit =
    register(
      owner,
      new Runnable {
        override def run(): Unit = if (snapshot.claim()) snapshot.delete()
      }
    )

  // the same for a subscription that is dropped before it terminated
  private[mongodb] def registerSubscriptionForCleanup(owner: AnyRef, snapshot: ImportSnapshot): Unit =
    register(
      owner,
      new Runnable {
        override def run(): Unit = snapshot.delete()
      }
    )
}
