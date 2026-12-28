# MongoDAO Base

With an object extending MongoDAO class all functions on a specific MongoCollection can be easily used.

Base Functions like

* drop
* count
* indexes (create, drop, list)
* collection status, compact and column names
* JSON file import

are implemented.

[Search Functions](search.md), [CRUD Functions](crud.md), [Find-and-Modify](find-and-modify.md), and [Change Streams](change-streams.md) are available.

## Additional Features

### Synchronous Result

All functions return an `Observable`. Use package import

```scala
import dev.mongocamp.driver.mongodb._
```

and append

* `.result()` for a single result object
* `.resultList()` for a `List` result
* `.resultOption()` for an `Option` result (first element)
* `.results()` for a `Seq` result

These extension methods come from `ObservableIncludes`. An implicit conversion from `Observable` to the plain result is available as opt-in via `MongoImplicits`, see [Reactive Streams](../database/reactive-streams.md).

<<< @/../src/test/scala/dev/mongocamp/driver/mongodb/operation/DaoExamplesSuite.scala#dao-usage{scala}

### Raw Support

Sometimes we need Raw Support (DAO maps to Document).
This is automatically included in the MongoDAO class as the member object `Raw`.
Simply call Raw on your DAO Object.

<<< @/../src/test/scala/dev/mongocamp/driver/mongodb/operation/AggregationSuite.scala#agg_execute

## Base Functions

A DAO resolves its collection from the provider on every call, so it keeps working after `provider.closeClient()`: the next operation transparently uses the new client. `dao.databaseProvider` returns the provider a DAO works on, for example to tell apart DAOs with the same collection name on different servers.

### Drop

Drop Collection.

```scala
def drop(): Observable[Unit]
```

### Count

Count of collection with optional filter and options.

```scala
def count(filter: Bson = Document(), options: CountOptions = CountOptions()): Observable[Long]
```

<<< @/../src/test/scala/dev/mongocamp/driver/mongodb/operation/DaoExamplesSuite.scala#dao-base-count-filter{scala}

### Indexes

```scala
def createIndex(key: Bson, options: IndexOptions = IndexOptions()): SingleObservable[String]

// Simple Index creation
def createIndexForField(fieldName: String, sortAscending: Boolean = true, options: IndexOptions = IndexOptions()): SingleObservable[String]
def createIndexForFieldWithName(fieldName: String, sortAscending: Boolean = true, name: String): SingleObservable[String]
def createUniqueIndexForField(fieldName: String, sortAscending: Boolean = true, name: Option[String] = None): SingleObservable[String]
def createHashedIndexForField(fieldName: String, options: IndexOptions = IndexOptions()): SingleObservable[String]
def createTextIndexForField(fieldName: String, options: IndexOptions = IndexOptions()): SingleObservable[String]
def createExpiringIndexForField(fieldName: String, duration: Duration, sortAscending: Boolean = true, name: Option[String] = None): SingleObservable[String]

def dropIndex(keys: Bson, options: DropIndexOptions = new DropIndexOptions()): SingleObservable[Unit]

// Simple Index delete
def dropIndexForName(name: String, options: DropIndexOptions = new DropIndexOptions()): SingleObservable[Unit]

// Read indexes (indexList, indexForName and hasIndexForField throw on read errors or timeouts)
def listIndexes: ListIndexesObservable[Map[String, Any]]
def indexList(): List[MongoIndex]
def indexForName(name: String): Option[MongoIndex]
def hasIndexForField(fieldName: String): Boolean
```

<<< @/../src/test/scala/dev/mongocamp/driver/mongodb/operation/DaoExamplesSuite.scala#dao-base-index{scala}

### Collection Status and Compact

```scala
def collectionStatus: Observable[CollectionStatus]
def compact: Observable[Option[CompactResult]]
```

<<< @/../src/test/scala/dev/mongocamp/driver/mongodb/operation/DaoExamplesSuite.scala#dao-base-status{scala}

### Topology Type

```scala
def topologyType(): Observable[TopologyType.TopologyType]
```

### Column Names

Detect the field names present in a collection (uses an aggregation pipeline internally):

```scala
def columnNames(sampleSize: Int = 0, maxWait: Duration = DefaultMaxWaitDuration): List[String]
// overload with the wait time in seconds
def columnNames(sampleSize: Int, maxWait: Int): List[String]
```

Pass `sampleSize > 0` to scan only a random sample for better performance on large collections.

<<< @/../src/test/scala/dev/mongocamp/driver/mongodb/operation/DaoExamplesSuite.scala#dao-base-column-names{scala}

### Import JSON

Bulk-import a newline-delimited JSON file (one document per line):

```scala
def importJsonFile(file: better.files.File): SingleObservable[BulkWriteResult]
def importJsonFile(url: java.net.URL): SingleObservable[BulkWriteResult]
def importJsonFile(uri: java.net.URI): SingleObservable[BulkWriteResult]
```

### Decoding Errors

If a document cannot be decoded into the DAO's type, the observable fails with a `MongoCampDecodingException`. The circe `DecodingFailure` is available as the cause. Documents are never silently replaced by `null`.

```scala
try {
  PersonDAO.find().resultList()
}
catch {
  case e: MongoCampDecodingException => println(e.getCause)
}
```
