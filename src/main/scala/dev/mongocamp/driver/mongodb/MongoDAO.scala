package dev.mongocamp.driver.mongodb

import better.files.File
import dev.mongocamp.driver.mongodb.bson.BsonConverter
import dev.mongocamp.driver.mongodb.bson.DocumentHelper
import dev.mongocamp.driver.mongodb.database._
import dev.mongocamp.driver.mongodb.operation.Crud
import dev.mongocamp.driver.mongodb.utils.FileUtils
import io.circe.Decoder
import java.io.FileNotFoundException
import java.net.URI
import java.net.URL
import java.nio.charset.Charset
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
import scala.reflect.ClassTag

abstract class MongoDAO[A](provider: DatabaseProvider, collectionName: String)(implicit ct: ClassTag[A], decoder: Decoder[A]) extends Crud[A] {

  val databaseName: String = provider.guessDatabaseName(collectionName)

  val name: String = provider.guessName(collectionName)

  // used by the relation cache keys, no public API
  private[mongodb] def relationProvider: DatabaseProvider = provider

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
    observer: CancellableChangeObserver[_, A],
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

  private[mongodb] def changeAdapter(observer: CancellableChangeObserver[_, A]): Observer[ChangeStreamDocument[Document]] =
    new Observer[ChangeStreamDocument[Document]] {
      override def onSubscribe(s: Subscription): Unit = observer.onSubscribe(s)
      override def onError(e: Throwable): Unit        = observer.onError(e)
      override def onComplete(): Unit                 = observer.onComplete()
      override def onNext(event: ChangeStreamDocument[Document]): Unit =
        observer.onRawEvent(event, document => documentToObject(document, decoder), ct.runtimeClass == classOf[Document])
    }

  def collectionStatus: Observable[CollectionStatus] = {
    provider
      .runCommand(Map("collStats" -> collectionName))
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
    val pipeline = {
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
      .map(keySet => BsonConverter.fromBson(keySet).asInstanceOf[List[String]])
      .getOrElse(List.empty)
  }

  protected def coll: MongoCollection[Document] = collection

  // internal object for raw document access
  object Raw extends MongoDAO[Document](provider, collectionName)

  /** Imports a file with one JSON document per line. All lines are parsed before anything is written: if a line cannot be parsed, nothing is
    * imported and an [[IllegalArgumentException]] with the line number (cause: the parse exception) is thrown. Blank lines are skipped but still counted in the line number.
    *
    * @throws java.io.FileNotFoundException
    *   if the file does not exist
    */
  def importJsonFile(file: File): SingleObservable[BulkWriteResult] = {
    if (!file.exists) {
      throw new FileNotFoundException(s"File to import does not exist: ${file.pathAsString}")
    }
    val docs   = new ArrayBuffer[Document]()
    val reader = file.newBufferedReader(Charset.forName("UTF-8"))
    try {
      var lineNumber = 0
      Iterator.continually(reader.readLine()).takeWhile(_ != null).foreach {
        line =>
          lineNumber += 1
          if (line.trim.nonEmpty) {
            try docs.+=(DocumentHelper.documentFromJsonString(line).get)
            catch {
              case e: Exception =>
                throw new IllegalArgumentException(s"Cannot parse line $lineNumber of ${file.pathAsString}, nothing was imported: ${e.getMessage}", e)
            }
          }
      }
    }
    finally reader.close()
    if (docs.isEmpty) SingleObservable(
        com.mongodb.bulk.BulkWriteResult.acknowledged(0, 0, 0, 0, java.util.Collections.emptyList(), java.util.Collections.emptyList())
      )
    else Raw.bulkWriteMany(docs.toSeq)
  }

  def importJsonFile(url: URL): SingleObservable[BulkWriteResult] = {
    if (url.getProtocol == "file") {
      importJsonFile(File(url))
    }
    else {
      val file       = FileUtils.getFile(url)
      try importJsonFile(file)
      finally file.delete()
    }
  }

  def importJsonFile(uri: URI): SingleObservable[BulkWriteResult] = importJsonFile(uri.toURL)

  override def toString: String = "%s:%s".format(databaseName, collectionName)
}
