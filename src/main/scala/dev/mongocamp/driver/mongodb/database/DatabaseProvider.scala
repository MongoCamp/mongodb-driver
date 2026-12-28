package dev.mongocamp.driver.mongodb.database

import com.github.benmanes.caffeine.cache.Cache
import com.github.benmanes.caffeine.cache.Caffeine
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
import scala.jdk.CollectionConverters._

class DatabaseProvider(val config: MongoConfig) extends Serializable {
  @transient private lazy val providerLogger = Logger(classOf[DatabaseProvider])

  // unique per provider instance, used in relation cache keys: a random UUID, created again after deserialization, so it cannot
  // collide with a provider of another JVM or with the provider it was serialized from
  @transient private[mongodb] lazy val relationId: String = java.util.UUID.randomUUID().toString

  // client, databases and daos are not serializable: they are not written and are rebuilt lazily after deserialization
  @transient private lazy val cachedDatabaseMap = new TrieMap[String, MongoDatabase]()
  // bounded, built lazily so that withDaoCacheSize takes effect before the first dao(), not serialized with the provider
  @transient @volatile private var cachedMongoDAOMap: Cache[String, MongoDAO[Document]] = null
  @transient @volatile private var cachedClient: MongoClient                            = null

  // incremented whenever the client and the caches derived from it are dropped
  @volatile private var clientGenerationCounter: Long = 0L

  private[mongodb] def clientGeneration: Long = clientGenerationCounter

  @volatile private var daoCacheSize: Int = DatabaseProvider.configuredDaoCacheSize

  // seam for tests: replaces the (empty or filled) DAO cache by an empty one with the given bound
  private[mongodb] def withDaoCacheSize(size: Int): DatabaseProvider = synchronized {
    daoCacheSize = size
    cachedMongoDAOMap = DatabaseProvider.newDaoCache(size)
    this
  }

  private def daoCache: Cache[String, MongoDAO[Document]] = {
    val current = cachedMongoDAOMap
    if (current != null) current
    else
      synchronized {
        if (cachedMongoDAOMap == null) cachedMongoDAOMap = DatabaseProvider.newDaoCache(daoCacheSize)
        cachedMongoDAOMap
      }
  }

  // best effort under concurrency: a dao loaded in parallel can stay in the cache, harmless as the dao is a stateless wrapper
  // that renews its collection through the client generation
  private def clearDaoCache(): Unit = {
    val current = cachedMongoDAOMap
    if (current != null) current.invalidateAll()
  }

  @volatile private var defaultDatabaseName: String = config.database

  def DefaultDatabaseName: String = defaultDatabaseName

  def connectionString: String = {
    val hostUrl = config.fullServerAddressList
      .map(
        server => {
          // an IPv6 literal must be written in brackets, otherwise the colons are read as the port separator
          val host = if (server.getHost.contains(":")) s"[${server.getHost}]" else server.getHost
          s"$host:${server.getPort}"
        }
      )
      .mkString(",")
    s"mongodb://${hostUrl}/${config.database}"
  }

  def setDefaultDatabaseName(databaseName: String): Unit = {
    defaultDatabaseName = databaseName
  }

  protected def createClient(): MongoClient = MongoClient(config.clientSettings)

  def client: MongoClient = {
    val existing = cachedClient
    if (existing != null) existing
    else
      synchronized {
        if (cachedClient != null) cachedClient
        else {
          if (closedForever) {
            throw new IllegalStateException("The provider was closed, it does not create a new client")
          }
          cachedDatabaseMap.clear()
          clearDaoCache()
          clientGenerationCounter += 1
          val created = createClient()
          cachedClient = created
          created
        }
      }
  }

  def isClosed: Boolean = cachedClient == null

  // set by closeForever(), also used by the close of a JDBC connection: a statement that races with the close must not create a client that nobody closes
  @volatile private var closedForever = false

  /** Closes the client for good: the next access to `client` (also through DAOs held by the caller) throws an IllegalStateException. Calling it more than once
    * is safe.
    */
  def closeForever(): Unit = synchronized {
    closedForever = true
    closeClient()
  }

  /** Closes the client and drops the cached databases and DAOs. This is not final: the next access builds a new client (DAOs and GridFS DAOs held across the
    * call keep working). A provider that must stay closed is closed by `closeForever()`.
    */
  def closeClient(): Unit = synchronized {
    val current = cachedClient
    if (current != null) current.close()
    cachedClient = null
    cachedDatabaseMap.clear()
    clearDaoCache()
    clientGenerationCounter += 1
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

  /** Runs the block in a transaction on a new session and commits it.
    *
    * With `dev.mongocamp.mongodb.transaction.transientRetries` greater than 0 the whole block is run again on a new session when it (or the commit) fails with
    * the error label `TransientTransactionError`. The block then has to be safe to run more than once. The default is 0 (no retry).
    */
  def withTransaction[T](block: ClientSession => T): T =
    DatabaseProvider.retryTransient(DatabaseProvider.configuredTransientRetries) {
      val session = client.startSession().result()
      try {
        session.startTransaction()
        DatabaseProvider.runTransaction(
          block(session),
          awaitVoidPublisher(session.commitTransaction(), DatabaseProvider.configuredCommitMaxWait),
          awaitVoidPublisher(session.abortTransaction()),
          DatabaseProvider.configuredCommitRetries
        )
      }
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
    daoCache.get(collectionName, name => DocumentDao(this, name))
  }

  def cachedDatabaseNames(): List[String] = cachedDatabaseMap.keys.toList

  def cachedCollectionNames(): List[String] = {
    val cache = daoCache
    // applies pending evictions, so the bound is kept
    cache.cleanUp()
    cache.asMap().keySet().asScala.toList
  }

  case class DocumentDao(provider: DatabaseProvider, collectionName: String) extends MongoDAO[Document](provider, collectionName)

  private def awaitVoidPublisher[T](publisher: Publisher[T], maxWait: Duration = DefaultMaxWaitDuration): Unit = {
    val promise = Promise[Unit]()
    publisher.subscribe(new Subscriber[T] {
      override def onSubscribe(s: Subscription): Unit = s.request(Long.MaxValue)
      override def onNext(t: T): Unit                 = {}
      override def onError(t: Throwable): Unit        = promise.failure(t)
      override def onComplete(): Unit                 = promise.success(())
    })
    Await.result(promise.future, maxWait)
  }

}

object DatabaseProvider {
  val ObjectIdKey         = "_id"
  val CollectionSeparator = ":"

  private[mongodb] val DefaultDaoCacheSize = 10000

  private val DaoCacheConfigPath = "dev.mongocamp.mongodb.dao"

  private object DaoCacheConfig extends ConfigHelper

  // an invalid value (not a number) falls back to the default
  private[database] def configuredDaoCacheSize: Int =
    try DaoCacheConfig.intConfig(DaoCacheConfigPath, "cacheSize", DefaultDaoCacheSize)
    catch {
      case _: com.typesafe.config.ConfigException => DefaultDaoCacheSize
    }

  private[mongodb] val DefaultCommitRetries = 3
  private[mongodb] val DefaultCommitMaxWait = 60.seconds

  private val TransactionConfigPath = "dev.mongocamp.mongodb.transaction"

  private object TransactionConfig extends ConfigHelper

  private[database] def configuredCommitRetries: Int =
    try math.max(TransactionConfig.intConfig(TransactionConfigPath, "commitRetries", DefaultCommitRetries), 0)
    catch {
      case _: com.typesafe.config.ConfigException => DefaultCommitRetries
    }

  private[mongodb] val TransientTransactionErrorLabel = "TransientTransactionError"

  // maximum number of repeated runs of the whole transaction block after a TransientTransactionError, 0 (default) = no retry
  private[mongodb] def configuredTransientRetries: Int =
    try math.max(TransactionConfig.intConfig(TransactionConfigPath, "transientRetries", 0), 0)
    catch {
      case _: com.typesafe.config.ConfigException => 0
    }

  /** Runs `attempt` and repeats it (at most `maxRetries` times) when it fails with a `MongoException` labelled `TransientTransactionError`. */
  private[mongodb] def retryTransient[T](maxRetries: Int)(attempt: => T): T = {
    var retriesLeft       = maxRetries
    var result: Option[T] = None
    while (result.isEmpty) {
      try result = Some(attempt)
      catch {
        case ex: com.mongodb.MongoException if retriesLeft > 0 && ex.hasErrorLabel(TransientTransactionErrorLabel) =>
          retriesLeft -= 1
      }
    }
    result.get
  }

  private[database] def configuredCommitMaxWait: FiniteDuration =
    try {
      val wait = TransactionConfig.durationConfig(TransactionConfigPath, "commitMaxWait", DefaultCommitMaxWait)
      if (wait <= Duration.Zero) DefaultCommitMaxWait else wait
    }
    catch {
      case _: com.typesafe.config.ConfigException => DefaultCommitMaxWait
    }

  private[database] def newDaoCache(size: Int): Cache[String, MongoDAO[Document]] =
    Caffeine.newBuilder().maximumSize(math.max(size, 0).toLong).build[String, MongoDAO[Document]]()

  private[mongodb] def runTransaction[T](block: => T, commit: => Unit, abort: => Unit, commitRetries: Int = DefaultCommitRetries): T = {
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
    // only the commit is retried (the block ran once); abort is not called when the retries are used up,
    // the commit error is rethrown as before
    var attempt = 0
    var done    = false
    while (!done) {
      try {
        commit
        done = true
      }
      catch {
        // MaxTimeMSExpired is not retried (MongoDB commit-retry guidance)
        case ex: com.mongodb.MongoException
            if !ex.isInstanceOf[com.mongodb.MongoExecutionTimeoutException] &&
              ex.hasErrorLabel(com.mongodb.MongoException.UNKNOWN_TRANSACTION_COMMIT_RESULT_LABEL) && attempt < commitRetries =>
          attempt += 1
      }
    }
    result
  }

  def apply(config: MongoConfig): DatabaseProvider = {
    new DatabaseProvider(config)
  }

  def fromPath(configPath: String = MongoConfig.DefaultConfigPathPrefix): DatabaseProvider = {
    apply(MongoConfig.fromPath(configPath))
  }

}
