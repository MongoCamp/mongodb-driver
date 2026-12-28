# DatabaseProvider

DatabaseProvider is the central repository for MongoClient, databases, collections and DocumentDAO`s.

DatabaseProvider gives access to

* MongoClient
* MongoDatabase
* MongoCollection

The provider is thread-safe: concurrent access creates exactly one MongoClient. `closeClient()` only closes an existing client; the next access after `closeClient()` builds a new client. `closeForever()` closes the client for good: the next access to `client` throws an `IllegalStateException`.

## DocumentDAO

From an DocumentDAO you can perform DocumentDAO initialization and caching. On this DAO you can perform CRUD operations.

<<< @/../src/test/scala/dev/mongocamp/driver/mongodb/database/DatabaseProviderSuite.scala#document-dao

The DAO cache is bounded (`dev.mongocamp.mongodb.dao.cacheSize`, default 10 000 DAOs; rarely used entries are evicted, Caffeine's size-based policy). An evicted DAO is only a stateless wrapper and is created again on the next `dao(name)`. `cachedCollectionNames()` returns the names that are currently cached.

A DAO keeps its `MongoCollection` and renews it when the client was recreated (for example after `closeClient()`), so a DAO that you hold across `closeClient()` keeps working with the new client.

## Transactions

`withTransaction` executes a block inside a client session with automatic commit and rollback:

```scala
provider.withTransaction { session =>
  PersonDAO.insertOne(alice, session).result()
  PersonDAO.updateOne(filter, update, session).result()
}
```

See [Transactions](transactions.md) for full API details.

## Collection Creation

### Capped Collections

```scala
provider.createCappedCollection("audit_log", maxSizeBytes = 10 * 1024 * 1024).result()
```

### Time-Series Collections

```scala
provider.createTimeSeriesCollection(
  collectionName = "sensor_readings",
  timeField      = "timestamp"
).result()
```

See [Collection Management](collections.md) for full API details.

## ~~Registries~~

::: danger
Registries are no longer supported for automatic case class conversion. For scala 3 support we changed from mongodb driver conversion to circe conversion.
:::
