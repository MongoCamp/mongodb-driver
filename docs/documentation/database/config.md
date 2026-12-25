# MongoConfig

Database configuration is done with `MongoConfig`.

## Create MongoConfig with application.conf

### With default path

The default path in application.conf is `mongodb`.

```json
mongodb {
  database = "university"
  host = "localhost"
  port = 27017
  applicationName = "mongodb.sample"
  userName = "standard_user"
  password = "change_me"
  pool {
    minSize = 5
    maxSize = 100
  }
}
```

Scala Code Snippet

```scala
val config: MongoConfig = MongoConfig.fromPath()
```

### With custom path

```json
mongodb-prod {
  database = "my_app"
  host = "db.example.com"
  port = 27017
  applicationName = "my-app"
  userName = "app_user"
  password = "change_me"
}
```

Scala Code Snippet

```scala
val customConfig: MongoConfig = MongoConfig.fromPath("mongodb-prod")
```

### Complete example

<<< @/../src/test/resources/application.conf#unit_test_mongo{json}

## Create MongoConfig with custom ClientSettings

```scala
val config = MongoConfig("my_database", customClientSettings = Some(myClientSettings))
```

## MongoConfig Options

MongoConfig holds all the necessary data for creating a MongoClient.

It is used for DatabaseProvider creation.

### application.conf keys

`database` is required. An empty string counts as not set.

`MongoConfig.password` is an `Option[Secret]` (wrap the clear text with `Secret("…")`, read it with `.value`). `Secret` is serializable (`MongoConfig` with a password can be Java-serialized). `MongoConfig.toString` masks the password, and `MongoDAO.toString` does not print the configuration at all.

| Key                          | Description                                                                                                                                                                                                                                         | Default value   |
|:-----------------------------|:----------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------|:----------------|
| database                     | default database to use (required)                                                                                                                                                                                                                  |                 |
| host                         |                                                                                                                                                                                                                                                     | 127.0.0.1       |
| port                         |                                                                                                                                                                                                                                                     | 27017           |
| userName                     | used for authentication, must be set together with `password` (otherwise `IllegalArgumentException`), an empty value counts as not set                                                                                                                                                                                      |                 |
| password                     | used for authentication, must be set together with `userName` (otherwise `IllegalArgumentException`), an empty value counts as not set                                                                                                                                                                                      |                 |
| authDatabase                 | database used for authentication                                                                                                                                                                                                                    | admin           |
| applicationName              |                                                                                                                                                                                                                                                     | mongocampdb-app |
| replicaSetName               | name of the replica set                                                                                                                                                                                                                             |                 |
| serverSelectionTimeoutMS     | how long the driver waits for a suitable server (e.g. a new primary during replica set failover) before giving up. Accepts Typesafe Config duration syntax (`30s`, `"1 minute"`, or a plain number treated as milliseconds)                         | 30000 ms        |
| compressors                  | list of compressors: `snappy`, `zlib`, `zstd` (unknown values are ignored)                                                                                                                                                                          | empty           |
| additionalServerAddresses    | list of additional servers as `"host:port"`                                                                                                                                                                                                         | empty           |
| pool.maxConnectionIdleTime   | maximum idle time of a pooled connection in seconds                                                                                                                                                                                                 | 60              |
| pool.maxSize                 | maximum number of connections                                                                                                                                                                                                                       | 50              |
| pool.minSize                 | minimum number of connections                                                                                                                                                                                                                       | 0               |
| pool.maintenanceInitialDelay | initial delay of the pool maintenance in seconds                                                                                                                                                                                                    | 0               |
| tls                          | enable TLS for the connection. `false` leaves the driver defaults untouched (it never disables TLS), so TLS from a `mongodb+srv` connection string stays on. Ignored when `customClientSettings` is set, because TLS then comes from those settings | false           |
| tlsAllowInvalidHostnames     | WARNING: disables hostname verification of the server certificate, which removes protection against man-in-the-middle attacks. For testing only. Only takes effect together with `tls = true`, otherwise it is ignored                              | false           |

### SQL keys

Read from `application.conf` (defaults in the library's `reference.conf`).

| Key                                      | Description                                                                                                                    | Default value |
|:-----------------------------------------|:-------------------------------------------------------------------------------------------------------------------------------|:--------------|
| dev.mongocamp.mongodb.sql.parseCacheSize | number of parsed SQL statements kept in the parse cache of `MongoSqlQueryHolder` (key: the SQL text), `0` or a negative value turns the cache off, an invalid value falls back to the default; texts over 16 KB are not cached | 256           |
| dev.mongocamp.mongodb.jdbc.schemaSampleSize | number of documents per collection that the JDBC `getColumns` analyses (a random sample), `0` or a negative value analyses every document, an invalid value falls back to the default | 1000          |

### DAO keys

Read from `application.conf` (defaults in the library's `reference.conf`).

| Key                                | Description                                                                                                                                                  | Default value |
|:-----------------------------------|:-------------------------------------------------------------------------------------------------------------------------------------------------------------|:--------------|
| dev.mongocamp.mongodb.dao.cacheSize | maximum number of collection DAOs kept in the DAO cache of a `DatabaseProvider`, rarely used entries are evicted (Caffeine's size-based policy), `0` or a negative value keeps none, an invalid value falls back to the default | 10000         |
| dev.mongocamp.mongodb.transaction.commitRetries | retries of the commit in `withTransaction` after `UnknownTransactionCommitResult` (total attempts = retries + 1), `0` turns the retry off, a negative value counts as `0`, an invalid value falls back to the default | 3             |
| dev.mongocamp.mongodb.transaction.commitMaxWait | maximum wait for one commit attempt in `withTransaction`, a value `<= 0` or an invalid value falls back to the default | 60s           |
| dev.mongocamp.mongodb.import.batchSize | number of documents `importJsonFile` writes with one bulk write, a value `<= 0` or an invalid value falls back to the default | 1000          |
| dev.mongocamp.mongodb.gridfs.ioThreads | maximum number of threads of the shared GridFS I/O pool (default: unlimited). A limit can deadlock coupled streams and callbacks that block on a GridFS result. Read once at start. |
| dev.mongocamp.mongodb.gridfs.uploadMemoryBytes | memory in bytes that the chunks of all running GridFS uploads may use together (default: one eighth of the maximum heap). Read once at start, set it as a JVM system property. |

### Constructor-only parameters

These parameters can only be set when creating `MongoConfig` in code.

| Parameter              | Description                                                                 | Default value      |
|:-----------------------|:----------------------------------------------------------------------------|:-------------------|
| poolOptions            | `MongoPoolOptions`, the code equivalent of the `pool` keys                  | MongoPoolOptions() |
| connectionPoolListener | list of `ConnectionPoolListener`                                            | List.empty         |
| commandListener        | list of `CommandListener`                                                   | List.empty         |
| customClientSettings   | complete `MongoClientSettings`                                              | None               |
| serverAddressList      | list of `ServerAddress`, the code equivalent of `additionalServerAddresses` | List.empty         |

```scala
val config = MongoConfig(
  "my_database",
  connectionPoolListener = List(myConnectionPoolListener),
  commandListener = List(myCommandListener)
)
```
