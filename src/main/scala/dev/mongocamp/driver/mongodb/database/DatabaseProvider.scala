package dev.mongocamp.driver.mongodb.database

import com.mongodb.client.model.TimeSeriesGranularity
import com.typesafe.scalalogging.Logger
import dev.mongocamp.driver.mongodb._
import java.util.concurrent.TimeUnit
import org.bson.BsonDocument
import org.mongodb.scala._
import org.mongodb.scala.bson.collection.immutable.Document
import org.mongodb.scala.bson.conversions.Bson
import org.mongodb.scala.gridfs.GridFSBucket
import org.mongodb.scala.model.changestream.FullDocument
import org.mongodb.scala.model.CreateCollectionOptions
import org.mongodb.scala.model.TimeSeriesOptions
import org.reactivestreams.Publisher
import org.reactivestreams.Subscriber
import org.reactivestreams.Subscription
import scala.collection.concurrent.TrieMap
import scala.concurrent.duration._
import scala.concurrent.Await
import scala.concurrent.Promise

class DatabaseProvider(val config: MongoConfig) extends Serializable {
  @transient private lazy val providerLogger = Logger(classOf[DatabaseProvider])

  // unique per provider instance, used in relation cache keys: a random UUID, created again after deserialization, so it cannot
  // collide with a provider of another JVM or with the provider it was serialized from
  @transient private[mongodb] lazy val relationId: String = java.util.UUID.randomUUID().toString

  private val cachedDatabaseMap = new TrieMap[String, MongoDatabase]()
  private val cachedMongoDAOMap = new TrieMap[String, MongoDAO[Document]]()
  @volatile private var cachedClient: Option[MongoClient] = None

  private var defaultDatabaseName: String = config.database

  def DefaultDatabaseName: String = defaultDatabaseName

  def connectionString: String = {
    val hostUrl = config.fullServerAddressList
      .map(
        server => s"${server.getHost}:${server.getPort}"
      )
      .mkString(",")
    s"mongodb://${hostUrl}/${config.database}"
  }

  def setDefaultDatabaseName(databaseName: String): Unit = {
    defaultDatabaseName = databaseName
  }

  protected def createClient(): MongoClient = MongoClient(config.clientSettings)

  def client: MongoClient = {
    cachedClient.getOrElse {
      synchronized {
        cachedClient.getOrElse {
          cachedDatabaseMap.clear()
          cachedMongoDAOMap.clear()
          val created = createClient()
          cachedClient = Some(created)
          created
        }
      }
    }
  }

  def isClosed: Boolean = cachedClient.isEmpty

  def closeClient(): Unit = synchronized {
    cachedClient.foreach(_.close())
    cachedClient = None
    cachedDatabaseMap.clear()
    cachedMongoDAOMap.clear()
  }

  def databases: ListDatabasesObservable[Document] = client.listDatabases()

  def databaseInfos: List[DatabaseInfo] = databases
    .resultList()
    .map(
      doc => DatabaseInfo(doc)
    )
    .sortBy(_.name)

  def databaseNames: List[String] = databaseInfos.map(
    info => info.name
  )

  def dropDatabase(databaseName: String = DefaultDatabaseName): SingleObservable[Unit] = database(databaseName).drop()

  def compactDatabase(databaseName: String, maxWaitPerCollection: Int): List[CompactResult] = {
    compactDatabase(databaseName, Duration(maxWaitPerCollection, TimeUnit.SECONDS))
  }

  def compactDatabase(databaseName: String = DefaultDatabaseName, maxWaitPerCollection: Duration = DefaultMaxWaitDuration): List[CompactResult] = {
    collectionNames(databaseName).flatMap(
      collectionName => {
        try
          dao(s"$databaseName${DatabaseProvider.CollectionSeparator}$collectionName").compact.result(maxWaitPerCollection)
        catch {
          case e: MongoCommandException =>
            providerLogger.debug(s"compact of collection '$collectionName' in database '$databaseName' failed: ${e.getMessage}")
            None
        }
      }
    )
  }

  def compact(maxWaitPerCollection: Int): List[CompactResult] = {
    compact(Duration(maxWaitPerCollection, TimeUnit.SECONDS))
  }

  def compact(maxWaitPerCollection: Duration = DefaultMaxWaitDuration): List[CompactResult] = {
    databaseNames.flatMap(compactDatabase(_, maxWaitPerCollection))
  }

  def database(databaseName: String = DefaultDatabaseName): MongoDatabase = {
    cachedDatabaseMap.getOrElse(databaseName, synchronized(cachedDatabaseMap.getOrElseUpdate(databaseName, client.getDatabase(databaseName))))
  }

  def withTransaction[T](block: ClientSession => T): T = {
    val session = client.startSession().result()
    session.startTransaction()
    try DatabaseProvider.runTransaction(
        block(session),
        awaitVoidPublisher(session.commitTransaction()),
        awaitVoidPublisher(session.abortTransaction())
      )
    finally session.close()
  }

  def createCappedCollection(
    collectionName: String,
    maxSizeBytes: Long,
    maxDocuments: Option[Long] = None,
    databaseName: String = DefaultDatabaseName
  ): SingleObservable[Unit] = {
    val options = CreateCollectionOptions().capped(true).sizeInBytes(maxSizeBytes)
    maxDocuments.foreach(
      max => options.maxDocuments(max)
    )
    database(databaseName).createCollection(collectionName, options)
  }

  def createTimeSeriesCollection(
    collectionName: String,
    timeField: String,
    metaField: Option[String] = None,
    granularity: Option[TimeSeriesGranularity] = None,
    databaseName: String = DefaultDatabaseName
  ): SingleObservable[Unit] = {
    val tsOptions = TimeSeriesOptions(timeField)
    metaField.foreach(
      f => tsOptions.metaField(f)
    )
    granularity.foreach(
      g => tsOptions.granularity(g)
    )
    val options = CreateCollectionOptions().timeSeriesOptions(tsOptions)
    database(databaseName).createCollection(collectionName, options)
  }

  def addChangeObserver(observer: ChangeObserver[Document], databaseName: String = DefaultDatabaseName): ChangeObserver[Document] = {
    database(databaseName).watch().subscribe(observer)
    observer
  }

  def addChangeObserver(observer: ChangeObserver[Document], fullDocument: FullDocument): ChangeObserver[Document] = {
    addChangeObserver(observer, fullDocument, Seq.empty, None, DefaultDatabaseName)
  }

  def addChangeObserver(observer: ChangeObserver[Document], fullDocument: FullDocument, pipeline: Seq[Bson]): ChangeObserver[Document] = {
    addChangeObserver(observer, fullDocument, pipeline, None, DefaultDatabaseName)
  }

  def addChangeObserver(
    observer: ChangeObserver[Document],
    fullDocument: FullDocument,
    pipeline: Seq[Bson],
    resumeAfter: Option[BsonDocument]
  ): ChangeObserver[Document] = {
    addChangeObserver(observer, fullDocument, pipeline, resumeAfter, DefaultDatabaseName)
  }

  def addChangeObserver(
    observer: ChangeObserver[Document],
    fullDocument: FullDocument,
    pipeline: Seq[Bson],
    resumeAfter: Option[BsonDocument],
    databaseName: String
  ): ChangeObserver[Document] = {
    val baseStream  = if (pipeline.nonEmpty) database(databaseName).watch(pipeline) else database(databaseName).watch()
    val withFullDoc = baseStream.fullDocument(fullDocument)
    val finalStream = resumeAfter.fold(withFullDoc)(
      token => withFullDoc.resumeAfter(token)
    )
    finalStream.subscribe(observer)
    observer
  }

  def topologyType(): Observable[TopologyType.TopologyType] = {
    runCommand(Document("hello" -> 1))
      .map {
        result =>
          if (result.get("msg").exists(_.asString().getValue == "isdbgrid")) TopologyType.Sharded
          else if (result.get("setName").isDefined) TopologyType.ReplicaSet
          else TopologyType.Standalone
      }
  }

  def collections(databaseName: String = DefaultDatabaseName): ListCollectionsObservable[Document] = {
    database(databaseName).listCollections()
  }

  def collectionInfos(databaseName: String = DefaultDatabaseName): List[CollectionInfo] = {
    collections(databaseName)
      .resultList()
      .map(
        doc => CollectionInfo(doc)
      )
      .sortBy(_.name)
  }

  def collectionNames(databaseName: String = DefaultDatabaseName): List[String] = {
    collectionInfos(databaseName).map(
      info => info.name
    )
  }

  def runCommand(document: Document, databaseName: String = DefaultDatabaseName): SingleObservable[Document] = {
    database(databaseName).runCommand(document)
  }

  def collectionStatus(collectionName: String, databaseName: String = DefaultDatabaseName): Observable[CollectionStatus] = {
    runCommand(Map("collStats" -> collectionName), databaseName).map(
      document => CollectionStatus(document)
    )
  }

  def collection(collectionName: String): MongoCollection[Document] =
    if (collectionName.contains(DatabaseProvider.CollectionSeparator)) {
      val newDatabaseName: String   = guessDatabaseName(collectionName)
      val newCollectionName: String = guessName(collectionName)
      database(newDatabaseName).getCollection(newCollectionName)
    }
    else {
      database().getCollection(collectionName)
    }

  def guessDatabaseName(maybeSeparatedName: String): String = {
    if (maybeSeparatedName.contains(DatabaseProvider.CollectionSeparator)) {
      maybeSeparatedName.substring(0, maybeSeparatedName.indexOf(DatabaseProvider.CollectionSeparator))
    }
    else {
      DefaultDatabaseName
    }
  }

  def guessName(maybeSeparatedName: String): String = {
    if (maybeSeparatedName.contains(DatabaseProvider.CollectionSeparator)) {
      maybeSeparatedName.substring(maybeSeparatedName.indexOf(DatabaseProvider.CollectionSeparator) + 1)
    }
    else {
      maybeSeparatedName
    }
  }

  def bucket(bucketName: String): GridFSBucket = {
    if (bucketName.contains(DatabaseProvider.CollectionSeparator)) {
      val newDatabaseName = guessDatabaseName(bucketName)
      val newBucketName   = guessName(bucketName)
      GridFSBucket(database(newDatabaseName), newBucketName)
    }
    else {
      GridFSBucket(database(), bucketName)
    }
  }

  def dao(collectionName: String): MongoDAO[Document] = {
    cachedMongoDAOMap.getOrElse(collectionName, synchronized(cachedMongoDAOMap.getOrElseUpdate(collectionName, DocumentDao(this, collectionName))))
  }

  def cachedDatabaseNames(): List[String] = cachedDatabaseMap.keys.toList

  def cachedCollectionNames(): List[String] = cachedMongoDAOMap.keys.toList

  case class DocumentDao(provider: DatabaseProvider, collectionName: String) extends MongoDAO[Document](provider, collectionName)

  private def awaitVoidPublisher[T](publisher: Publisher[T]): Unit = {
    val promise = Promise[Unit]()
    publisher.subscribe(new Subscriber[T] {
      override def onSubscribe(s: Subscription): Unit = s.request(Long.MaxValue)
      override def onNext(t: T): Unit                 = {}
      override def onError(t: Throwable): Unit        = promise.failure(t)
      override def onComplete(): Unit                 = promise.success(())
    })
    Await.result(promise.future, DefaultMaxWaitDuration)
  }

}

object DatabaseProvider {
  val ObjectIdKey         = "_id"
  val CollectionSeparator = ":"

  private[mongodb] def runTransaction[T](block: => T, commit: => Unit, abort: => Unit): T = {
    val result =
      try block
      catch {
        case ex: Exception =>
          try abort
          catch {
            case abortError: Exception if abortError ne ex => ex.addSuppressed(abortError)
            case _: Exception                              => ()
          }
          throw ex
      }
    commit
    result
  }

  def apply(config: MongoConfig): DatabaseProvider = {
    new DatabaseProvider(config)
  }

  def fromPath(configPath: String = MongoConfig.DefaultConfigPathPrefix): DatabaseProvider = {
    apply(MongoConfig.fromPath(configPath))
  }

}
