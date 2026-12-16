# Database

Database connections are configured with a [MongoConfig](config.md).

A `DatabaseProvider` instance holds the `MongoClient`, databases and collections.

The database provider uses the database named in the `MongoConfig` by default.
Access to multiple databases is supported on the same client. For different MongoDB servers you have to use different providers.

For synchronizing data between two MongoDB servers see the [Sync documentation](../sync.md).

## DatabaseProvider
DatabaseProvider is the central repository for the MongoClient, databases and collections.

Every [Mongo DAO](../mongo-dao/index.md) / [GridFs DAO](../gridfs-dao/index.md) instance needs this class.

```scala
val provider: DatabaseProvider = DatabaseProvider(MongoConfig.fromPath())

val database: MongoDatabase = provider.database()

// Infos for all collections in the default database
val collectionInfos: List[CollectionInfo] = provider.collectionInfos()
```

## Index information
Reading index information (`indexList()`, `indexForName()`, `hasIndexForField()`) throws an exception, for example a `TimeoutException`, if the indexes cannot be read.
An empty list or `false` is only returned if the collection really has no matching index. Wrap the call in `Try` if you need a fallback.
