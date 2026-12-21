# Reactive Streams

* The MongoDB Scala driver is built upon [Reactive Streams](https://www.reactive-streams.org/)
* mongocamp wraps around the scala driver => Full support of Reactive Streams
* For blocking results, extension methods (`result()`, `resultList()`, ...) are provided
* Conversion of Observable to Future is available


::: tip ScalaDriverDocs
The MongoDB Scala Driver is an asynchronous and non blocking driver. Using the Observable model asynchronous events become simple, composable operations, freed from the complexity of nested callbacks.

Additional Info for [Reactive Streams JVM](https://github.com/reactive-streams/reactive-streams-jvm/)

Additional Info for [Mongo Scala Reactive Streams](https://www.mongodb.com/docs/languages/scala/scala-driver/current/)
:::

## Blocking Results

Conversion is provided in the DAO instances with four Helper function for Observable[C]:

| Function Name | Function Result | Sample                                         | Sample Result  |
|:--------------|:----------------|:-----------------------------------------------|:---------------|
| result        | C               | BookDAO.count().result()                       | Long           |
| results       | Seq[C]          | PersonDAO.findAggregated(aggregator).results() | Seq[Person]    |
| resultList    | List[C]         | UserDAO.find("name", "User").resultList()      | List[User]     |
| resultOption  | Option[C]       | PersonDAO.find(Map("id" -> 42)).resultOption() | Option[Person] |

All functions have an optional maxWait parameter, either as `Int` seconds or as a
`scala.concurrent.duration.Duration`.

```scala
val listWithCustomMaxWait: List[Person]         = PersonDAO.find().resultList(maxWait = 15)
val listWithCustomDuration: List[Person]        = PersonDAO.find().resultList(Duration(15, TimeUnit.SECONDS))
```

The default maxWait (`10 seconds`) can be overridden without touching any code by setting
`dev.mongocamp.mongodb.operation.maxWait` in your `application.conf` (accepts Typesafe Config
duration syntax, e.g. `maxWait = 20s`). This is relevant for replica sets: a failover election can
take longer than the default 10 seconds, so raise this value (and `MongoConfig`'s
`serverSelectionTimeoutMS`) accordingly, and make sure to catch the resulting
`TimeoutException`/`MongoTimeoutException` around your `.result()`/`.resultList()` calls, since
this library does not retry or swallow them.

When the wait times out (`TimeoutException`) or the waiting thread is interrupted
(`InterruptedException`), the subscription is cancelled, so no more results are requested; work already in flight on the server may still complete. A write that
timed out may still complete on the server. `result()` returns `null` for an empty observable; use
`resultOption()` to get an `Option`.

### Extension methods

Import the mongocamp mongodb base package object to get the extension methods
`result`, `results`, `resultList`, `resultOption` and `asFuture` on every `Observable`
(and other useful implicits, e.g. Map -> Bson).

```scala
import dev.mongocamp.driver.mongodb._
```

The import does not convert an `Observable` automatically into a `Long`, `List` or `Option`; call the extension method explicitly.

```scala
val imagesCount: Long      = ImageFilesDAO.count().result()
val seq: Seq[Person]       = PersonDAO.find().results()
val list: List[Person]     = PersonDAO.find().resultList()
val option: Option[Person] = PersonDAO.find("id", 42).resultOption()
```

### Opt-in implicit conversion

If you want `Observable[T]` converted implicitly to `T`, `List[T]` or `Option[T]`, mix in `MongoImplicits`.
This is not recommended for new code, because blocking calls become invisible.

```scala
class MyService extends dev.mongocamp.driver.MongoImplicits {
  val list: List[Person] = PersonDAO.find()
}
```

## Future Results
Observables can be converted to a Future with `asFuture()`,

```scala
val future: Future[Seq[Person]] = PersonDAO.find().asFuture()
val mapped: Future[Seq[String]] = future.map(personSeq => personSeq.map(p => p.name))

val duration           = Duration(10, TimeUnit.SECONDS)
val names: Seq[String] = Await.result(mapped, duration)
```