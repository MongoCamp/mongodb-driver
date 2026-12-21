# Search Functions

## Info
[MongoDAO](index.md) Search Functions

## Setup imports
```scala
// Filter helper functions
import dev.mongocamp.driver.mongodb.Filter._
// sort helper functions
import dev.mongocamp.driver.mongodb.Sort._
// implicits like Document from Map, result helpers ...
import dev.mongocamp.driver.mongodb._
```

## find

```scala
def find(filter: Bson = Document(), sort: Bson = Document(), projection: Bson = Document(), limit: Int = 0, skip: Int = 0): Observable[A]
```

<<< @/../src/test/scala/dev/mongocamp/driver/mongodb/operation/DaoExamplesSuite.scala#search-find{scala}

### find by field

```scala
def find(name: String, value: Any): Observable[A]
```

<<< @/../src/test/scala/dev/mongocamp/driver/mongodb/operation/DaoExamplesSuite.scala#dao-usage{scala}

## findById

```scala
def findById(oid: ObjectId): Observable[A]
```

<<< @/../src/test/scala/dev/mongocamp/driver/mongodb/operation/DaoExamplesSuite.scala#search-find-by-id{scala}

## distinct and distinctResult

```scala
def distinct[S](fieldName: String, filter: Bson = Document()): DistinctObservable[BsonValue]
def distinctResult[S](fieldName: String, filter: Bson = Document()): Seq[S]
```

<<< @/../src/test/scala/dev/mongocamp/driver/mongodb/operation/DaoExamplesSuite.scala#search-distinct{scala}

## findAggregated

```scala
def findAggregated(pipeline: Seq[Bson], allowDiskUse: Boolean = false): Observable[A]
```

<<< @/../src/test/scala/dev/mongocamp/driver/mongodb/operation/DaoExamplesSuite.scala#search-aggregated{scala}

::: tip
Every result of `findAggregated` is decoded to `A`. For reshaped results use `PersonDAO.Raw.findAggregated(...)`, which returns `Document`. More on pipelines in [Aggregation](../collection/aggregation.md).
:::

## Filter helpers

`Filter` offers `valueFilter`, `nullFilter`, `notNullFilter`, `dateInRangeFilter` and `fieldComparisonFilter`. `valueFilter(key, null)` and `valueFilter(key, None)` filter on `key = null`, which also matches documents without `key`; lists and sets become `$in`.

`fieldComparisonFilter(first, second, operator)` compares two fields of the same document and builds a `$expr` filter, for example `{"$expr": {"$gt": ["$first", "$second"]}}`. Field names are dotted paths of letters, digits and underscores that start with a letter or underscore, without empty segments. Numeric segments such as `a.0` do not index into arrays inside `$expr`. Allowed operators are `==`, `===`, `!=`, `!==`, `<`, `<=`, `>`, `>=` and the words `eq`, `ne`, `lt`, `lte`, `gt`, `gte`; `==` and `===` use strict BSON equality (`$eq`). Anything else throws an `IllegalArgumentException`. `$expr` compares by BSON type order: a missing field sorts below numbers, so `a < b` also matches documents without `a`, and comparisons between different types differ from JavaScript. The former JavaScript `$where` variant is deprecated as `fieldComparisonFilterJs`; it validates field names the same way and accepts only the eight symbol operators (`==`, `===`, `!=`, `!==`, `<`, `<=`, `>`, `>=`), not the word forms.

<<< @/../src/test/scala/dev/mongocamp/driver/mongodb/operation/DaoExamplesSuite.scala#search-filter-helpers{scala}

## Sort helper

`Sort.sortByKey(key: String, sortAscending: Boolean = true)` builds a sort document, see the `find` example above.

## Transaction overloads

`find(session: ClientSession, ...)` overloads take a `ClientSession` and run the query inside a transaction, see [Transactions](../database/transactions.md).

```scala
def find(session: ClientSession, filter: Bson, sort: Bson, projection: Bson, limit: Int, skip: Int): Observable[A]
def find(session: ClientSession, filter: Bson): Observable[A]
def find(session: ClientSession): Observable[A]
```
