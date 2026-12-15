# MongoDAO

## Info

MongoDAO is the core of this framework.  The [DAO](https://en.wikipedia.org/wiki/Data_access_object) Pattern simplifies database usage.

The MongoDAO object holds a reference to a [MongoCollection](https://www.mongodb.com/docs/languages/scala/scala-driver/current/) and adds functions for easy collection handling.


## Features

* [MongoDAO Base](base.md) (Drop, Count, Indexes, Collection status, Column names, JSON import, Raw access)
* [MongoDAO CRUD](crud.md) (Insert, Update, Replace, Delete)
* [MongoDAO Search](search.md) (Find, Distinct, Aggregate, Filter and Sort helpers)
* [Find-and-Modify](find-and-modify.md) (atomic find and update, replace or delete)
* [Change Streams](change-streams.md) (observe changes of a collection)
* Raw support and JSON import (see [Base](base.md))

## Usage

A DatabaseProvider is needed.

```scala
val provider = DatabaseProvider.fromPath("dev.mongocamp")
```

### Create DAO

::: warning
Since Version 3.0.0 with Scala 3 support, we use Circe for automatic case class conversion.
In the most cases, you can use the generic auto import. More Information about Circe can be found [here](https://circe.github.io/circe/codecs/auto-derivation.html).
:::

A Type Parameter is used for automatic Document to Class conversion. 

```scala
import dev.mongocamp.driver.mongodb._
object RestaurantDAO extends MongoDAO[Restaurant](provider, "restaurants")
```

### Use DAO

Functions return reactive `Observable`s. Use `.result()`, `.resultList()` or `.resultOption()` to get a blocking result (see [Base](base.md#synchronous-result)).

<<< @/../src/test/scala/dev/mongocamp/driver/mongodb/operation/DaoExamplesSuite.scala#dao-usage{scala}

### Circe codecs

`MongoDAO[A]` needs an implicit `Decoder[A]` (and `ClassTag[A]`) for the case class `A`.
The package import `dev.mongocamp.driver.mongodb._` provides automatic derivation for case classes and codecs for `Document`, `Date`, `DateTime`, `ObjectId`, `Duration`, `Map[String, Any]` and `Any`.

```scala
import dev.mongocamp.driver.mongodb._
```

See also [Known Issues - Json Converter](../known-issues/json-converter.md).

### Raw access

Every DAO has a `Raw` member object that maps to `Document`, see [Base](base.md#raw-support).
