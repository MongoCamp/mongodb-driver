# LocalServer

mongocamp supports LocalServer by [mongo-java-server](https://github.com/bwaldvogel/mongo-java-server) (since 2.0.1).

Useful for tests and small offline Apps. Dependency to mongo-java-server is marked as provided, you have to import the dependency by yourself.

```scala
// Base dependency
libraryDependencies += "de.bwaldvogel" % "mongo-java-server" % "1.47.0"

// H2 Backend
libraryDependencies += "de.bwaldvogel" % "mongo-java-server-h2-backend" % "1.47.0"
```

## LocalServer Modes

* InMemory
* H2 InMemory
* H2 file based

## Setup

LocalServer is done by ServerConfig. For InMemory tests no special setup is needed.

```scala
val LocalTestServer = LocalServer()
```

### Setup with application config

`LocalServer.fromPath(path)` reads the `ServerConfig` from the application config. The default path is `local.mongodb.server`.

```scala
val configuredServer = LocalServer.fromPath()
val customServer     = LocalServer.fromPath("unit.test.local.mongo.server")
```

<<< @/../src/test/resources/application.conf#local_server{json}

| Key | Default | Description |
|-----|---------|-------------|
| `serverName` | `local-mongodb-server` | Name of the server, available as `LocalServer.name`. |
| `host` | `localhost` | Host the server binds to. |
| `port` | `28018` | Port the server binds to. |
| `backend` | none | Required for `fromPath`. `memory` or `h2` (case-insensitive), any other value results in `memory`. |
| `h2.inMemory` | none | Only read if `backend = h2`. `true` for H2 in-memory, `false` for H2 file based. |
| `h2.path` | none | File path for the H2 file based mode. Without a path a temporary file is used and removed on `shutdown()`; a configured path is never deleted. |

### Programmatic setup

The defaults of `ServerConfig` are host `localhost`, port `28018`, server name `local-mongodb-server` and the in-memory backend.

```scala
import dev.mongocamp.driver.mongodb.server.{H2BackendConfig, LocalServer, ServerBackend, ServerConfig}

val h2FileServer = LocalServer(
  ServerConfig(
    port = 28028,
    backend = ServerBackend.H2,
    h2BackendConfig = Some(H2BackendConfig(inMemory = false))
  )
)
```

## Usage

* `name` returns the configured server name.
* `h2FilePath` returns the path of the H2 file in the H2 file based mode.
* `shutdown()` stops the server.

```scala
println(h2FileServer.name)
h2FileServer.shutdown()
```
