# Getting Started

A library for easy usage of the mongo-scala-driver.

## Dependency Setup
Scala 3 (3.9.x LTS) and Scala 2.13 artifacts are published. See [Scala Compatibility](scala-compatibility.md).
<DependecyGroup/>

## Features:
* Easy Database Config with [provider](database/provider.md) and MongoConfig
* Implement the [DAO](https://en.wikipedia.org/wiki/Data_access_object) Pattern for simple MongoDB usage ([MongoDAO](mongo-dao/index.md))
* [GridFS](https://www.mongodb.com/docs/languages/scala/scala-driver/current/crud/gridfs/) support ([GridFSDAO](gridfs-dao/index.md))
* [Reactive Streams](https://www.mongodb.com/docs/languages/scala/scala-driver/current/get-started/) support ([Usage in mongocamp](database/reactive-streams.md))
* Enhanced [BSON](https://www.mongodb.com/docs/languages/scala/scala-driver/current/data-formats/bson/) conversion support ([Bson](database/bson.md))
* [Relationships](database/relationships.md)
* [SQL and JDBC](sql/index.md) support
* [Lucene](database/lucene.md) query language
* [Collection sync](sync.md) between two MongoDB servers
* [Pagination](collection/pagination.md)
* [Schema analysis](collection/analyse-schema.md)

## Example: Model

Create custom model classes.

<<< @/../src/test/scala/dev/mongocamp/driver/mongodb/model/model.scala#model_student{scala}

## Example: Database
<<< @/../src/test/scala/dev/mongocamp/driver/mongodb/test/UniversityDatabase.scala{scala}

## Licence
[Apache 2](https://github.com/MongoCamp/mongodb-driver/blob/main/LICENSE)
