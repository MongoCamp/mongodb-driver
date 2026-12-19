# Mongocamp MongoDB Driver

[![CI](https://github.com/MongoCamp/mongodb-driver/actions/workflows/main_test_release.yml/badge.svg)](https://github.com/MongoCamp/mongodb-driver/actions/workflows/main_test_release.yml)
![Maven Central (Scala 2.13)](https://img.shields.io/maven-central/v/dev.mongocamp/mongodb-driver_2.13)
![Maven Central (Scala 3)](https://img.shields.io/maven-central/v/dev.mongocamp/mongodb-driver_3)

A library for easy usage of the mongo-scala-driver (5.x). Full MongoDB Functionality in Scala with a few lines of code.

## MongoDB Support
We support all MongoDB Server versions that are currently supported by MongoDB, see the [MongoDB Software Lifecycle Schedules](https://www.mongodb.com/legal/support-policy/lifecycles):

| MongoDB | Released       | End of Life        |
|---------|----------------|--------------------|
| 9.0     | September 2026 | October 31, 2031   |
| 8.3     | May 2026       | October 31, 2029   |
| 8.0     | October 2024   | October 31, 2029   |
| 7.0     | August 2023    | August 31, 2027    |

The CI runs the full test suite against each of these versions and additionally against the major version before the oldest supported one, currently MongoDB 6.0 (end of life July 31, 2025). Versions older than 6.0 (5.0 and earlier) are not supported and not tested.

## Features

* Easy Database setup with Config file
* Compressor Support
* Database Commands, Changes Stream, ...
* DAO Pattern for collection
* DAO Pattern for GridFS
* GridFS: Upload from InputStream, Download to OutputStream
* Conversions for Document, Bson (e.g. `Map` to `Bson`)
* Reactive Streams Support
* Json loading from File, Conversion to plain Json
* Local Server Support [mongo-java-server](https://github.com/bwaldvogel/mongo-java-server)
* Collection Sync (`MongoSyncer`)
* SQL queries and JDBC driver
* Lucene query language
* Pagination
* Relationships between collections
* JSON schema analysis
* Circe-based case class conversion
* ...

## Documentation

Documentation can be found [here](https://mongodb-driver.mongocamp.dev/).

Upgrading from 3.3.x? Read the [Migration Guide for 4.0](https://mongodb-driver.mongocamp.dev/documentation/migration-4.0.html).

## Version

Scala 3 artifacts are built against the current Scala 3 LTS (3.9.x), Scala 2.13 is cross-published.
Projects on Scala 3.9 or newer can use the Scala 3 artifacts.
See [Scala Compatibility](https://mongodb-driver.mongocamp.dev/documentation/scala-compatibility.html) for the Scala versions of each release.

## Licence

[Apache 2 License](https://github.com/MongoCamp/mongodb-driver/blob/main/LICENSE).

## Usage

Add following lines to your build.sbt (replace x.x with the actual Version). `%%` selects the `_2.13` or `_3` artifact matching your Scala version.

```scala
libraryDependencies += "dev.mongocamp" %% "mongodb-driver" % "3.x.x"
```

Define MongoDB Connection and [DAO](https://en.wikipedia.org/wiki/Data_access_object) objects for automatic case class conversion.
The Circe-based codecs for case classes are derived automatically with `import dev.mongocamp.driver.mongodb._`.

```scala
import dev.mongocamp.driver.mongodb._
import dev.mongocamp.driver.mongodb.database.DatabaseProvider
import java.util.Date
import org.mongodb.scala.bson.ObjectId

object RestaurantDemoDatabase {
  case class Address(street: String, building: String, zipcode: String, coord: List[Double])
  case class Grade(date: Date, grade: String, score: Int)
  case class Restaurant(restaurant_id: String, name: String, borough: String, cuisine: String, grades: List[Grade], address: Address, _id: ObjectId = new ObjectId())

  // reads the configuration from the path "mongodb" of your application.conf
  val provider: DatabaseProvider = DatabaseProvider.fromPath()

  object RestaurantDAO extends MongoDAO[Restaurant](provider, "restaurants")
}
```

The provider is configured in your `application.conf` (path `mongodb`):

```hocon
mongodb {
  host = "localhost"
  port = 27017
  database = "restaurants"
}
```

All examples in this section share one package (`dev.mongocamp.driver.mongodb.demo`): the later snippets use `RestaurantDemoDatabase` from the first one.

Import the database object and execute some find and CRUD functions on the DAO object. The DAO methods return Observables, the helpers `result()`, `resultList()` and `resultOption()` wait for the result ...

```scala
import dev.mongocamp.driver.mongodb._

trait RestaurantDemoDatabaseFunctions {
  import RestaurantDemoDatabase._

  def findRestaurantByName(name: String): Option[Restaurant] = RestaurantDAO.find("name", name).resultOption()

  def restaurantsSize: Long = RestaurantDAO.count().result()

  def findAllRestaurants(filterValues: Map[String, Any] = Map()): List[Restaurant] = RestaurantDAO.find(filterValues).resultList()
}
```

Opt-in: if you want the former implicit blocking conversion of Observables, mix in `dev.mongocamp.driver.MongoImplicits`.

Use the mongodb functions in your app ...

```scala
object RestaurantDemoApp extends App with RestaurantDemoDatabaseFunctions {

  // find specific restaurant by name as Option Result
  val restaurant = findRestaurantByName("Dj Reynolds Pub And Restaurant")

  println(restaurant)

  // use count function
  println(restaurantsSize)

  // find restaurants by filter
  private val filter = Map("address.zipcode" -> "10075", "cuisine" -> "Italian")
  val restaurants = findAllRestaurants(filter)

  restaurants.sortBy(r => r.name).foreach(r => println(r.name))
}
```

Write some tests ([munit](https://scalameta.org/munit/)) ...

```scala
import dev.mongocamp.driver.mongodb.demo.RestaurantDemoDatabase._

class RestaurantDemoSuite extends munit.FunSuite with RestaurantDemoDatabaseFunctions {

  test("find restaurant by name") {
    val restaurant = findRestaurantByName("Dj Reynolds Pub And Restaurant")
    assert(restaurant.isDefined)
    assertEquals(restaurant.get.borough, "Manhattan")
  }
}
```

## Run Tests
```shell
docker rm -f mongodb;
docker run -d --publish 27017:27017 --name mongodb  mongocamp/mongodb:latest;
sbt +testFull
```

The tests run against `localhost:27017` by default. Environment variables override this (leave a variable unset instead of setting it to an empty value):

| Variable | Default | Meaning |
|---|---|---|
| `MONGODB_TEST_HOST` | `localhost` | host of the MongoDB server under test |
| `MONGODB_TEST_PORT` | `27017` | port of the MongoDB server under test (a number from 1 to 65535) |
| `MONGODB_VERSION` | unset | expected server version (`6.0`, `8.3` or `8.0.4`); if set, the tests assert that the JDBC server version getters report it, otherwise they compare with the server's `buildInfo`. The CI matrix sets it. |

```shell
MONGODB_TEST_PORT=27018 MONGODB_VERSION=6.0 sbt --server --batch -Dsbt.server.autostart=false '+testFull'
```

## Supporters

JetBrains is supporting this open source project with:

[![Intellij IDEA](http://www.jetbrains.com/img/logos/logo_intellij_idea.png)](http://www.jetbrains.com/idea/)

