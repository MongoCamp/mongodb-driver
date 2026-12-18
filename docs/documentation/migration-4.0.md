# Migration to 4.0

This page lists every change in 4.0.0 that a caller of 3.3.7 can see, grouped by area. Each item says what changed and what to do. The text describes the final behaviour of 4.0.0.

## Overview

* Most items are error handling: operations that returned an empty result, `-1`, `null` or silently did nothing now throw.
* Three case classes gained fields (`ChangeObserver`, `MongoConfig`, `MongoSyncOperation`). Recompile all dependents, and add wildcards to fixed-arity pattern matches.
* The JDBC driver and the SQL layer are stricter and closer to the JDBC specification (see [SQL and JDBC](#sql-and-jdbc)).
* Relationship caching is opt-in.
* Dependencies changed, see [Dependency changes](#dependency-changes).
* Every item under *Breaking changes by area* (except *Deprecations*, which still work), *Connection and statements*, *ResultSet* and *DatabaseMetaData* can change the behaviour of code that worked on 3.3.7. In the two *SQL* sections, items marked **Breaking** change the result of queries that ran without error on 3.3.7; the unmarked SQL items repair queries that failed or returned wrong results on 3.3.7.

## Breaking changes by area

### Lucene

* A negated match all query (`-*:*`) matches no documents (3.3.7: all documents).
* Unsupported query types (fuzzy `name:x~`, regexp `name:/x/`) throw `IllegalArgumentException` instead of returning a filter that matches everything. Boosted queries filter like the wrapped query. Remove such terms or handle the exception.
* Field names that are empty, contain an empty segment, or contain a segment starting with `$` (`$where`, `a.$expr`, `a..b`) throw `IllegalArgumentException`. Use plain or dotted field names.
* A `FILTER` clause of a hand-built `BooleanQuery` is converted like `MUST`.

### Filters

* `fieldComparisonFilter` is built with `$expr` and an operator whitelist. Operators outside the whitelist and field names that are not plain dotted paths throw `IllegalArgumentException`. `==` and `===` map to `$eq` (strict BSON equality), `<` and `>` follow the BSON type order. Use whitelisted operators and plain field names, or build the filter yourself. The old JavaScript (`$where`) variant is available as `fieldComparisonFilterJs` (deprecated).

### Import and export

* `importJsonFile` is all-or-nothing: a malformed line imports nothing and throws `IllegalArgumentException` with the line number (the parse exception is the cause). A missing file throws `FileNotFoundException`. Clean the file or catch the exception.
* `importJsonFile` returns an observable that can be subscribed only once (a second subscription fails with `IllegalStateException`). Call `importJsonFile` again to retry. The file is validated in the call and copied to a snapshot on disk, the documents are written in batches of `dev.mongocamp.mongodb.import.batchSize` (default 1000) when the observable is subscribed. An error in batch `k` leaves the batches before `k` written (before: one bulk write), the `MongoBulkWriteException` carries the merged result of the batches written so far and error indices relative to the file (document index without blank lines), like the single bulk write before. For other errors in batch `k` the batches before `k` are written, but the number is not part of the exception. `onNext`, `onComplete` and `onError` of the observer of `importJsonFile` are now called on a thread of the shared I/O pool of the library (`mongocamp-gridfs-io-*`), a blocking observer occupies a pool thread. The snapshot is deleted when the observable terminates or is garbage collected. `onNext`, `onComplete` and `onError` run on the pool, except for an empty file (`onNext` and `onComplete` synchronously on the thread that calls `subscribe`), the second subscription (`onError` on the thread that calls `subscribe`) and a rejected execution of the pool (`onError` on the thread of `request`, for a later batch on the callback thread of the driver). A NonFatal exception thrown by `onNext` is now signalled as `onError` (once, no `onComplete`), like in `GridFSStreamObservable` (before it was logged and `onComplete` followed).
* `importJsonFile` supports http(s) URLs and reads `jar:` URLs without opening a jar file system.
* `FileUtils.getFile(url)` no longer registers `deleteOnExit` for the temporary file of non-`file:` URLs. The caller deletes the returned file when done.

### Operations and indexes

* `replaceOne(value)`, `replaceOne(value, options)`, `deleteOne(value)` and `CrudObserver.deleteValue` throw `IllegalArgumentException("Document has no _id")` instead of `NoSuchElementException`. Catch the new exception.
* `indexList()`, `indexForName()`, `hasIndexForField()`, `MongoIndex.convertIndexDocumentsToMongoIndexList` and `MongoIndex.hasIndexForFieldWithName` throw (for example `TimeoutException`) when the indexes cannot be read. They used to return an empty list, `None` or `false`.
* `MongoIndex.fields`, `keys` and `weights` from `indexList()` and from `MongoIndex.convertIndexDocumentsToMongoIndexList(dao.listIndexes)` keep the order of the index key (3.3.7 lost it above four fields). `fields` of a text index lists the other key fields too, at their place in the key (for `{a: 1, t: "text"}`: `a`, `t`; 3.3.7: only `t`). A `Map` that lost its order before it reaches `convertIndexDocumentsToMongoIndexList` cannot be restored; use `indexList()`. `MongoIndex.map` and the maps of `listIndexes` are ordered (`ListMap`); their values are decoded like `BsonConverter.fromBson` (Decimal128 → `BigDecimal`, Binary → `Array[Byte]`, Timestamp → `Date`, regex → pattern string; 3.3.7: the driver types). `hasIndexForField` and `hasIndexForFieldWithName` now also return true for the leading normal field of a text index such as `{a: 1, t: "text"}` (3.3.7: false), because `fields` now lists it.
* `DatabaseProvider#DocumentDao` uses the provider it is constructed with. `compactDatabase` compacts the collections of the requested database.

### BSON

* `updateDocumentValue` keeps the BSON types (an `Int64` is no longer read back as `Int32`), copies `BsonDocument` and `BsonArray` values and throws `IllegalArgumentException` when a parent key of a nested key exists but is neither null nor a document. A null parent behaves like a missing key and is replaced by a new document, as in 3.3.7.

* **Breaking:** documents created from case classes and other objects list their fields in the order the JVM reports the declared fields (declaration order on HotSpot/OpenJDK) instead of the former arbitrary hash order. The fields are the same, but the order is visible in the stored BSON and equality of embedded documents in queries is order sensitive.
* **Breaking:** `AbstractConverterPlugin.customClassList` is read once per plugin instance and the result is cached per class (3.3.7 evaluated it for every value). A plugin whose list changes has to be replaced via `BsonConverter.converterPlugin`.
* **Breaking:** reflected objects are converted directly to a document. A plugin whose `customClassList` contains `scala.collection.Map` (or `Iterable`) no longer receives the member map of a case class in `toBson` (3.3.7 passed the member map through `BsonConverter.toBson` and so through the plugin).

* **Breaking:** reflected objects no longer store static fields of classes that are no Scala `object`, compiler-generated fields, lazy vals and the `$outer` reference of inner classes. 3.3.7 stored the static fields of Java classes, the backing field and `bitmap$0` of a Scala 2.13 lazy val (with the value of the field at conversion time) and the outer instance of an inner class as a nested document; on Scala 3 the conversion of a class with a lazy val failed. The vals of a Scala `object` are still stored (only its lazy val helpers are not). Documents written by 3.3.7 may contain such extra fields.
  * Reading: `MongoDAO`, `Search` and `Crud` decode through `BsonJson.toJson` and the circe `Decoder[A]`. Decoders derived by circe-generic ignore unknown keys, so old documents still decode; only strictly configured decoders (`Configuration.withStrictDecoding` or hand written ones) fail on the extra fields and have to be adjusted.
  * Queries and indexes on the removed fields no longer match new documents. An equality filter on an embedded document built from such an object (`Filter.valueFilter` / `equal(key, BsonConverter.toBson(value))`) no longer matches old documents, because embedded documents are compared exactly.
  * The public `ClassUtil.membersToMap` returns the same filtered fields.
  * A case class without constructor parameters that has only lazy vals was a document (`{x, bitmap$0}`) on Scala 2.13. It has no fields now and is converted to `BsonString(productPrefix)`, its name, like other empty case classes.
  * A field whose name merely contains a `$` (e.g. `` `$date` ``) is still stored; fields whose name contains `bitmap$` or `$lzy` or is `$outer` are not.

### Decoding

* Documents that cannot be decoded fail the observable with `MongoCampDecodingException` instead of emitting `null`. One bad document fails the whole `find`. Code that filtered `null` has to handle the exception.
* **Breaking:** `encodeAnyToJson` (and with it `toJson` of `Any` and `Map[String, Any]` values, `AnyCodec`, `MapStringAnyCodec` and the parameters of `MongoPreparedStatement`) lists the keys of case classes in declaration order and the keys of maps in the iteration order of the map, instead of the former hash order. The JSON content is the same, but the text differs from 3.3.7, so code that compares such JSON strings has to be adjusted. `toJson[A](a)` of a typed case class uses the derived circe encoder and already listed the fields in declaration order in 3.3.7. `toJson(document)` and a `Document` inside such values keep the key order of the document (see the next item).
* **Breaking:** a `Document` that is encoded by `encodeAnyToJson` is a JSON object with the keys in the order of the document. This affects a `Document` as an `Any` or `Map[String, Any]` value (`toJson`, `AnyCodec`, `MapStringAnyCodec`, the parameters of `MongoPreparedStatement`), in case classes inside such values, and a document inside an array inside an array of a `Document`. Up to 3.3.7 these were encoded as `{"underlying": "<BsonDocument.toString>"}` (and the other keys in hash order). `toJson` of a `Document` on the top level and case classes with a derived circe encoder already gave an object in 3.3.7. A document inside nested arrays (a field like `List[List[Inner]]`) is now decoded by typed reads instead of failing with `MongoCampDecodingException`. A `Decimal128` of `NaN`, `Infinity` or `-Infinity` is written as a string (`"NaN"`, `"Infinity"`, `"-Infinity"`) instead of throwing an `ArithmeticException`. Code that parsed the old `underlying` format has to be adjusted.
* Typed reads convert the BSON document directly to JSON (no intermediate `Map`), and date strings for `java.time` codecs are parsed without exceptions for the common formats. The decoded values do not change. For a failed typed read the error message can name a different map key than in 3.3.7, because the fields are visited in document order and no longer in hash order.

### Relations

* Relationship `useCache` defaults to `false`: caching is opt-in. Cache keys include the relationship kind, the provider and the element type.
* The default `RelationCache` is `BoundedTtlRelationCache` (bounded by size, 5 minutes TTL, thread-safe). Code that casts the default cache to `DefaultRelationCache` throws `ClassCastException`. `DefaultRelationCache` is deprecated and still available.

### Change observers

* `ChangeObserver` gained a second case class field (`onErrorCallback`). `apply`, `copy` and `unapply` changed (binary incompatible, recompile). `case ChangeObserver(cb) =>` must become `case ChangeObserver(cb, _) =>`; calls such as `ChangeObserver(cb)` still compile.
* Observers are cancellable (`observer.close()`). An exception thrown by the callback is not caught by the driver. An exception of the error callback does not propagate into the driver.
* `ChangeObserver[A]` on a typed DAO decodes full documents (`ChangeObserver.typed` and `ChangeEvent[A]` give `Option[A]` and the raw event). Events whose full document cannot be decoded are reported to `onErrorCallback` and not delivered to the change callback. Use a `Document` typed observer if you need every raw event.

### Transactions

* A failed commit in `withTransaction` throws the driver exception (for example `MongoException`) instead of `IllegalStateException`. Errors of the abort are suppressed. `runTransaction` rethrows the original exception when abort rethrows the same instance.

### Config and TLS

* `MongoConfig` gained two fields (`tls`, `tlsAllowInvalidHostnames`). `apply`, `copy` and `unapply` changed (binary incompatible, recompile; fixed-arity pattern matches need two more patterns). Named and positional construction stays source compatible. `tls=false` never disables TLS that the connection string requests.
* `MongoConfig.toString` masks the password. `MongoDAO.toString` no longer prints the config.
* The built-in fallback of `syncLogTableName` is `mongo-sync-log` (as in `reference.conf`).

### MongoDAO and DatabaseProvider

* `MongoDAO.collection` is a `def` and resolved lazily, so DAOs survive `closeClient()`. The accessor stays binary compatible, but code that uses `dao.collection` as a stable path (imports, singleton types) loses source compatibility. An overriding `val` is not re-resolved after `closeClient()`.
* `DatabaseProvider` is thread safe (one `MongoClient` under concurrent access) and `closeClient()` no longer opens a connection on an unused provider.

### Schema analysis

* **Breaking:** `SchemaAnalysis.percentageOfAnalysed` is the real fraction of analysed documents (`sample / count`). 3.3.7 used an integer division, so it was `0` for every sampled analysis and `1` only for a full one. Code that tested for `0` to detect a sample must use `sample < count`.
* **Breaking:** a reused `SchemaExplorer` no longer accumulates the fields of earlier analyses, and earlier results no longer change when the instance analyses another collection (3.3.7 shared one field buffer between all `analyzeSchema` and `detectSchema` results of an instance).

### Pagination

* A pagination result with a missing facet metadata or data entry returns an empty page instead of throwing `NoSuchElementException`.

### Sync

* Changed documents are replaced via upsert and overwrite the target document instead of failing with `E11000`. `syncStrategy` is deprecated and has no effect.
* `MongoSyncOperation` has a new trailing parameter `batchSize` (default 1000, must be greater than 0). `apply`, `copy` and `unapply` changed (binary incompatible); fixed-arity matches need a fifth wildcard. Documents are processed in batches, writes are upserts and not atomic across batches. A failed run keeps `_lastSync` and `_lastUpdate` on the batches that were completed before the failure, so a rerun transfers only the rest.
* **Breaking:** with `_id` as id column, `SourceToTarget`, `TargetToSource` and the first `TwoWay` pass (except for documents that exist on both sides with different content, which are read again with `$in`) write the documents as loaded for the comparison. 3.3.7 read every document again per batch, so a document deleted on the left side after the load was not written and not counted in `synced`; now it is written in its loaded version, counted, stays on the other side (deletions are never transferred) and with `TwoWay` comes back in the next run. With the One-Way directions and for documents that are new in the first `TwoWay` pass, a change on the left side after the load is transferred by the next run. A custom `idColumnName` and the second `TwoWay` pass still read every document again.
* Id columns of any BSON type and a custom `idColumnName` are supported. Ids that are numerically equal match across numeric types (`Int32`, `Int64`, `Double`, `Decimal128`, including negative zero, `NaN` and infinity).
* Exceptions in the sync log are stored as `{message, className}` and can be read back. `getMessage` is `null` (3.3.7: `""`) when no message was stored, and the exception is a `StoredSyncException` (a `MongoSyncException`). Null-check the message. Do not put credentials into exception messages, they are persisted unsanitised.

### GridFS

* `GridFSDAO.bucket` (protected) is a `def` instead of a `var`, resolved from the provider on every use. A subclass that assigns it no longer compiles, and the change is binary incompatible. The DAO keeps working after `closeClient()`, and the `with*` methods of a DAO created for `db:bucket` target that database and bucket.
* The `with*` methods (`withReadConcern`, `withWriteConcern`, `withChunkSizeBytes`, `withReadPreference`) compose: later calls keep the settings of earlier calls instead of replacing them.
* `downloadFileResult` and `downloadStreamResult` throw stream errors (for example an unknown file id) instead of returning `-1`, and a failing `OutputStream` throws as well. Catch the exception instead of checking for `-1`.
* **Waiting:** the overloads without `maxWait` wait without a limit, exactly like 3.3.7 (they do not time out after 10 seconds). The overloads with `maxWait` bound the wait: on timeout they throw `TimeoutException`, cancel the download and close the `OutputStream` or file, which then holds an incomplete download. An interrupted wait also cancels the download and closes the output. Cancelling does not close the output during a running write.
* `streamObserverResult` is `private[mongodb]` (3.3.7: `protected`). Subclasses outside the package use `downloadFileResult`, `downloadStreamResult` or `observer.done`.
* `GridFSStreamObservable`: can be subscribed more than once (the lazy variant opens a fresh stream, the eager variant signals `onError` to the second subscriber), opens its stream lazily, honours `request(n)`, closes the stream exactly once and closes a caller-supplied stream when cancelled early. `isPublishing` is `true` while a subscription is active and `false` again after completion, so it is not a completed flag. `bufferSize` must be greater than 0 (3.3.7 looped forever for `bufferSize <= 0`, now `IllegalArgumentException`). `subscribe` no longer rethrows an exception of the subscriber's `onSubscribe`, it logs it and cancels the subscription.
* `GridFSStreamObservable`: the stream is read and `onNext` is called on a thread of the shared I/O pool (`mongocamp-gridfs-io-N`) instead of the thread that calls `request(n)`. `request(n)` returns immediately, and `onNext`, `onComplete` and `onError` run on that pool thread, and none of them starts before `onSubscribe` has returned. `onError` runs elsewhere for the second subscriber of the eager variant (synchronously in `subscribe`) and when the pool rejects the execution (on the thread of `request` or `subscribe`, after `onSubscribe` has returned). NonFatal exceptions thrown by `onNext` are still signalled as `onError`; only a fatal error thrown by `onNext` or `onComplete` (which used to reach the caller of `request`) now goes to the uncaught exception handler of the pool thread, the stream is closed and no `onError` follows. Errors while reading, also fatal ones, are signalled as `onError`. `isPublishing` and the closing of the stream change asynchronously after `request`. Thread locals, MDC and the context class loader are not transferred to the pool thread, which matters for the `InputStream` and a lazy `open()`.
* `downloadFileResult`, `downloadStreamResult` and `download(...)`: the `OutputStream` is written on a thread of the shared I/O pool (`mongocamp-gridfs-io-N`) instead of the driver callback thread, with one chunk in flight (the next chunk is requested after the write has finished). The stream is closed on that thread right after a running write, otherwise on the thread that delivers `onComplete` or `onError` or calls `cancel()`, which never blocks. `onNext` returns before the write (`resultLength` lags behind), and the demand is one chunk instead of `Long.MaxValue`. `done` ends only after the stream is closed. A chunk beyond the requested demand (also `onNext` without a previous `onSubscribe`) ends the download with an `IllegalStateException` (3.3.7 wrote it), and `onNext(null)` and `onError(null)` throw a `NullPointerException` and end the download. A fatal error ends the download (`done`, and so `downloadStreamResult` and `downloadFileResult`, fails first with an `ExecutionException("Boxed Error")`, as for every Scala `Promise`) and is then rethrown: to the uncaught exception handler of the pool thread when it came from a write, otherwise to the caller of the callback (the copy of the chunk in `onNext`, `close` when the download completes). Thread locals, MDC and the context class loader are not transferred to the pool thread.
* `find(..., limit)` honours the limit. The default chunk size is 256 KiB (3.3.7: 301 KiB because of a typo). A non-positive `chunkSizeBytes` throws `IllegalArgumentException` immediately, before an `Observable` is returned; this check applies to `insertOne` (with a stream) and `uploadFile` only.
* After the first failing write the download stops and fails with the write error (3.3.7 hung without completing). An exception of `Subscription.unsubscribe` never escapes `onNext` or `cancel` of the download observer.

### Local server

* `LocalServer` removes its self-generated temporary H2 files on `shutdown()`. Explicitly configured paths are left untouched, and `shutdown()` may be called twice.

### Deprecations

* `ObservableIncludes.debugString` (`ImplicitObservable` and its `GenericObservable` override) is deprecated since 4.0.0 and will be removed in a later version. It still works.

## Performance

The performance work of 4.0.0 is described in the sections of the affected area. This section lists it by commit type and adds what has no other place: the new properties and the shared I/O pool. Items marked **Breaking** change behaviour that code written for 3.3.7 can see.

| Type | Change | Details |
|---|---|---|
| `perf(dao)!` | `importJsonFile` validates the file in the call and writes it in batches when the observable is subscribed | [Import and export](#import-and-export) |
| `perf(dao)` | `MongoCollection` of a DAO is cached and the DAO cache of a `DatabaseProvider` is bounded | `dev.mongocamp.mongodb.dao.cacheSize`, see below |
| `perf(gridfs)!` | uploads read the `InputStream` on a thread of the I/O pool | [GridFS](#gridfs) (`GridFSStreamObservable`) |
| `perf(gridfs)!` | downloads write the `OutputStream` on a thread of the I/O pool, one chunk in flight | [GridFS](#gridfs) (`downloadFileResult`, `downloadStreamResult`, `download`) |
| `perf(sync)!` | completed batches are stamped only on failure, only conflicting documents are read again for `_id` | [Sync](#sync) |
| `perf(json)!` | documents are decoded through a direct BSON to JSON conversion and keep the field order | [Decoding](#decoding), [Json Converter](known-issues/json-converter.md#key-order) |
| `perf(bson)!` | objects and maps are converted to one `BsonDocument`, the reflected fields are cached | [BSON](#bson) |
| `perf(jdbc)!` | `getColumns` analyses a sample of each collection | `dev.mongocamp.mongodb.jdbc.schemaSampleSize`, [DatabaseMetaData](#databasemetadata) |
| `perf(jdbc)` | result set rows are indexed in O(1), read through a `RowSource`, the metadata is built once | [ResultSet](#resultset) |
| `perf(jdbc)` | `_id` is removed and aggregate labels are renamed inside the pipeline | no visible change |
| `perf(sql)` | parsed statements are cached and the SQL is parsed without a byte stream | `dev.mongocamp.mongodb.sql.parseCacheSize`, [Connection and statements](#connection-and-statements) |
| `feat(jdbc)!` | `addBatch` and `executeBatch` send inserts as one `insertMany`; `setFetchSize(n)` streams a result set | [Connection and statements](#connection-and-statements) |
| `fix(jdbc)!` | exact `getLong` and `getBigDecimal` for `Int64` and `Decimal128`, `SELECT *` in document order, JDBC order and types of the `DatabaseMetaData` result sets | [ResultSet](#resultset), [DatabaseMetaData](#databasemetadata) |
| `fix(schema)!` | one field buffer per schema analysis, `percentageOfAnalysed` without integer division | [Schema analysis](#schema-analysis) |
| `fix(bson)!` | lazy vals, compiler-generated fields, synthetic fields, `$outer` and static fields of Java classes are not stored | [BSON](#bson) |
| `fix(json)!` | a `Document` is encoded as a JSON object, documents in nested arrays are converted | [Decoding](#decoding), [Json Converter](known-issues/json-converter.md) |

### New properties

All properties can be set in `application.conf` or as system properties, see [Configuration](database/config.md).

| Property | Default | Purpose |
|---|---|---|
| `dev.mongocamp.mongodb.sql.parseCacheSize` | `256` | parsed SQL statements kept in the parse cache, `0` or less turns it off |
| `dev.mongocamp.mongodb.jdbc.schemaSampleSize` | `1000` | documents per collection that `getColumns` analyses (random sample), `0` or less analyses every document |
| `dev.mongocamp.mongodb.dao.cacheSize` | `10000` | collection DAOs kept in the DAO cache of a `DatabaseProvider`, rarely used entries are evicted, `0` or less keeps none |
| `dev.mongocamp.mongodb.import.batchSize` | `1000` | documents per bulk write of `importJsonFile`, a value `<= 0` falls back to the default |

An evicted DAO is only a stateless wrapper and is created again on the next `dao(name)`. Code that relied on `DatabaseProvider` holding every DAO it ever created has to keep its own reference.

* **Breaking:** `dao(name) eq dao(name)` no longer holds after an eviction or with `dev.mongocamp.mongodb.dao.cacheSize <= 0`, a later call returns a new wrapper. `cachedCollectionNames()` lists only the names that are in the cache now (at most the cache size), not every DAO ever created.

### I/O pool

GridFS uploads (`GridFSStreamObservable`), GridFS downloads (`OutputStream` writes) and the reading and parsing of `importJsonFile` run on threads of one shared pool of the library, named `mongocamp-gridfs-io-N`, and never on a callback thread of the MongoDB driver. A slow stream no longer blocks the driver. Thread locals, MDC and the context class loader of the calling thread are not transferred to these threads, and callbacks (`onNext`, `onComplete`, `onError`, the observer of an import) are signalled on them. Exceptions: the observer of an import of an empty file gets `onNext` and `onComplete` on the thread that calls `subscribe`, and `onError` of a second subscription or of a rejected execution runs on the calling thread (`subscribe` or `request`), like in `GridFSStreamObservable`.

## SQL and JDBC

### SQL (also used by the JDBC driver)

* **Breaking:** `LIKE` patterns are anchored: `LIKE 'abc'` no longer matches `xabcx`, use `'%abc%'`. `%` and `_` are wildcards, regex metacharacters are literal, and values with line breaks match.
* **Breaking:** `LIKE ... ESCAPE` is honoured (3.3.7 ignored it, so the escape character was matched literally; double it to match it literally). An escape character followed by anything other than `%`, `_` or the escape character, or at the end of the pattern, throws. A single quote is accepted as escape character. An `ESCAPE` that is not a single character string literal throws (`IllegalArgumentException` from `MongoSqlQueryHolder`, `SQLException` through JDBC).
* **Breaking:** string literals `'null'` and `'NULL'` are text and no longer BSON `null` (use `IS NULL` or `setNull`). Doubled quotes in a literal are unescaped (`'O''Neil'` becomes `O'Neil`).
* Lexer errors in the SQL text are reported as `SQLException` (also by `MongoSqlQueryHolder`, instead of the parser's `TokenMgrException`).

### SQL: column names, select lists and joins

The column rule itself (which table an unqualified or qualified name belongs to, nested fields, comma joins, value comparison) is described under [Column names](sql/index.md#column-names) and is not repeated here. What changed against 3.3.7:

* **Breaking:** one column rule applies in the select list, `ON`, `WHERE`, `GROUP BY`, aggregate arguments, `HAVING` and `ORDER BY`. A table name used as qualifier after the table got an alias (`FROM people p ... people.age`, `JOIN orders o ... orders.total`) is rejected in every clause (`unknown table or alias`; the ignored `ORDER BY` of a single-row aggregate query is the exception; in `ON` the name of a joined table gives the generic join error). 3.3.7 returned `NULL` or no rows. Use the alias.
* **Breaking:** on an unaliased table a dotted name whose first part is the table name is read as a column of that table (`FROM people ... people.x` reads `x`); 3.3.7 read the nested field `people.x`. Use another path or an alias.
* Unqualified columns on an aliased table or in a join now work in `WHERE`, `ORDER BY`, `GROUP BY`, aggregate arguments and `HAVING` (3.3.7: no rows, no ordering, one `NULL` group or a sum of 0). `WHERE people.age` on an unaliased table works. An unaliased base table of a join is addressed by its table name in `ON`, `WHERE` and the select list (3.3.7: no rows or `NullPointerException`).
* **Breaking:** `table.*` expands to the fields of that table only (`_id` included), also in a join. 3.3.7 had no `.*` handling: the row contained none of the table's fields and the column `p.*` was `NULL`. An unknown qualifier (`x.*`) throws.
* **Breaking:** `*` expands every table of the `FROM` clause in order, a later table wins when names clash, and the nested alias documents (`p`, `o`) are no longer columns.
* **Breaking:** aliases next to `*` or `table.*` are applied (3.3.7 ignored them next to a bare `*`). The select list is evaluated in order, a later item wins, and an alias that collides with an expanded field replaces it (one column, at the position of the star). Expressions, and dotted columns without alias, next to `*` are rejected.
* **Breaking:** a qualified column is labelled with the plain column name: `SELECT p.name` returns the column `name` (3.3.7: label `p.name` with value `NULL`). Nested paths such as `address.city` keep the path as label. Read the columns by the new labels.
* **Breaking:** two columns with the same label (`SELECT p.name, o.name`) are rejected with "ambiguous column, use an alias". `p.name, name` and `p.name, p.name` are one column (single table; in a join `name` is the merged-row column and the pair is ambiguous).
* `GROUP BY p.age` and `GROUP BY people.age` work and are labelled `age` (3.3.7: server error 16412). `GROUP BY p.age, o.age` keeps both keys, `GROUP BY address.city` and `sum(p.age)` work, and `GROUP BY _id` works.
* Comma joins find their conditions with the column rule: operands in either order, several comma joins, conditions combined with `AND` only. The row contains the joined fields. Unqualified column comparisons no longer throw `NullPointerException`.
* `DISTINCT` is a group by the selected columns and works with aliases and joins (3.3.7: `NULL` values or server error 40235). `DISTINCT` with `GROUP BY` and aggregates groups by every `GROUP BY` column, also unselected ones, and returns equal output rows once, as in standard SQL (3.3.7 returned wrong aggregate values when a `GROUP BY` column was not selected).
* `ORDER BY` and `HAVING` name a select alias first. **Breaking:** `SELECT name AS age ... ORDER BY age` sorts by `name` (3.3.7 sorted by the source column `age`); qualify the column to sort by the source. `ORDER BY` keeps the order of five and more keys. **Breaking:** `SELECT DISTINCT ... ORDER BY` a column that is not selected throws "ORDER BY with DISTINCT needs a selected column" (3.3.7 returned the rows unsorted).
* Aggregates are detected by the function name: `sum(discount)` no longer returns the row count, and `max` and `min` without `GROUP BY` return the real maximum and minimum (3.3.7: the last or first document).
* **Breaking:** `DISTINCT` inside an aggregate is honoured: `count(DISTINCT x)` counts the distinct values, `sum(DISTINCT x)` and `avg(DISTINCT x)` use each distinct value once (3.3.7 ignored `DISTINCT`). `NULL` is no value, so `count(DISTINCT x)` does not count it. Limit: the distinct values of one group are collected in one document (`$addToSet`), so very many distinct values per group can hit the 16 MB document limit or the `$group` memory limit.
* **Breaking:** `count(x)` counts the rows where `x` is not `NULL` or missing, as in standard SQL (3.3.7: every row). `count(*)` and `count(1)` count every row.
* **Breaking:** an aggregate argument must be a column: `sum(age * 2)` or `sum(1)` is rejected (`needs a column as argument`; 3.3.7 summed a non-existent field to 0).
* An aggregate that appears only in `HAVING` or `ORDER BY` (`GROUP BY age HAVING count(*) > 1`) is computed (3.3.7: no rows or unsorted), and aggregates in `HAVING` and `ORDER BY` match the select list case-insensitively (`ORDER BY SUM(age)`). Only aggregate functions are allowed there: another function such as `ORDER BY lower(name)` with `GROUP BY` is rejected with an `IllegalArgumentException` (`MongoSqlQueryHolder`; through JDBC a `SQLException` whose cause is that `IllegalArgumentException`), as is any other expression in `ORDER BY` or `HAVING` that is no group key, aggregate or alias (`ORDER BY sum(age) + 1`, `CASE ...`). **Breaking:** a plain column that is neither a group key nor an alias is rejected the same way (`GROUP BY age ORDER BY name`, `GROUP BY age HAVING name = 'x'`, `SELECT count(*) FROM people HAVING name = 'x'`; 3.3.7 returned the rows unsorted or no rows). An aggregate query without `GROUP BY` and `DISTINCT` returns at most one row, so its whole `ORDER BY` is ignored as in 3.3.7, whatever it contains (`SELECT count(*) FROM people ORDER BY id`, `ORDER BY 1`, `ORDER BY lower(name)`); its `HAVING` is still validated. `HAVING` without `GROUP BY` is evaluated on the single group: the group is dropped when the condition fails, and over an empty input the empty aggregate (`count` 0, every other aggregate `NULL`) is the group, so `HAVING count(*) = 0` returns one row there. `HAVING` is a MongoDB `$match` like `WHERE`, so it follows MongoDB comparison semantics for `NULL`, not SQL three-valued logic: over an empty input `HAVING max(age) <> 5` and `HAVING NOT (sum(age) > 1)` keep the row (SQL drops it, as the comparison with `NULL` is unknown). Also, `sum` over rows that are all `NULL` is 0, but over an empty input it is `NULL`.
* **Breaking:** with `GROUP BY`, `DISTINCT` or an aggregate function every selected column must be a `GROUP BY` column or inside an aggregate function, as in standard SQL. `SELECT name, max(age) FROM people` is rejected (3.3.7 returned the value of the first document), `*` cannot be combined with `GROUP BY`, `DISTINCT` or aggregates, and a literal or other non-function expression next to an aggregate or `GROUP BY` (`SELECT 1, count(*)`, 3.3.7: `NULL`) is rejected too.
* An aggregate label with a dot (`sum(p.age)` without alias) is one flat key of the row, also on MongoDB 4.4.

### Connection and statements

* The URL options and credentials of the JDBC URL are applied (`tls`, `authSource`, `replicaSet`, credentials, `mongodb+srv`). A URL that worked before can now fail, for example with `tls=true` and no TLS server. Remove options you do not want applied.
* `execute` and `executeQuery` throw `SQLException` for null SQL, parse errors and unsupported statements (for example `CREATE VIEW`, also through Liquibase) instead of returning `false` or an empty `ResultSet`.
* After `Connection.close()`: `createStatement()` and `prepareStatement(sql)` throw `SQLException` at creation, executing an existing statement throws `SQLException` (3.3.7: `IllegalStateException`), `getMetaData()` throws, statements and result sets report `isClosed() == true`, and `DatabaseMetaData` methods and `ResultSet.insertRow/updateRow/deleteRow/refreshRow` throw `SQLException`. No new MongoDB client is created after close. `isValid()` returns `false` (3.3.7: threw). `close()` is idempotent.
* An explicit `setQueryTimeout(seconds)` is applied on the server as `maxTimeMS` to every operation of the statement and to the row operations of its result set, so the server stops a query that runs too long (3.3.7 only stopped waiting on the client, the server kept running the query). Without a `setQueryTimeout` call nothing changes: no server limit and a client wait of 10 seconds, as in 3.3.7. A timeout throws `SQLTimeoutException` (a subclass of `SQLException`; 3.3.7: plain `SQLException`). `setQueryTimeout(0)` means no limit (3.3.7: every query failed immediately), a negative value throws `SQLException` (3.3.7: every query failed).
* `setMaxRows`/`getMaxRows` are supported and bound the result; a negative value for `setMaxRows` or `setFetchSize` throws `SQLException`. `getFetchSize` defaults to 0.
* `setBlob`, `setBinaryStream`, `setAsciiStream`, `setUnicodeStream`, `setRef`, `setRowId`, `setSQLXML` and `setArray` throw `SQLFeatureNotSupportedException` instead of doing nothing. Use `setString` or `setBytes`. `setNString`, `setCharacterStream`, `setClob` and similar bind the value as text. `execute(sql)` stores its result, so `getResultSet` returns it.
* String parameters are escaped, `?` inside literals is not a placeholder, and `setObject(String)` is quoted. `setObject` quotes every value without a dedicated rendering (for example `StringBuilder`, `Character`, enums, custom objects); numbers, booleans, dates, byte arrays and collections keep their own rendering. `CallableStatement.getString(index)` returns bound values with their quotes (`O'Neil`). A `?` inside a backtick identifier is no longer a placeholder, so later parameter indexes shift by one.
* **Security fix:** `setObject` with an `Iterable` or collection that contains a double quote in a string element or key throws `SQLException` instead of putting the value into the SQL text (the quote could end a quoted identifier and let the rest of the value be parsed as SQL).
* **Breaking:** `setObject` with a `java.util.Collection` or an array (not `Array[Byte]`) binds a JSON array such as `["a","b"]`. 3.3.7 bound the unquoted `toString` of a top-level Java collection, map or array, and the quoted `toString` of a Java value nested inside an `Iterable`. Code that relied on the `toString` text must pass a `String`.
* **Breaking:** maps (Java and Scala, also mutable) bind as a JSON object. 3.3.7 bound a `java.util.Map` as its `toString` and a Scala `Map` as an array of key/value pairs. Collections, maps and arrays (also primitive arrays) nested at any depth render like the equivalent nested Scala `Seq` or `Map`. A value that contains itself, a value nested deeper than 100 levels and a map with two keys that render to the same text throw `SQLException` (3.3.7: a value that contains itself could end in a StackOverflowError; maps with keys that render to the same text and values nested deeper than 100 levels were rendered).
* **New:** `addBatch` and `executeBatch` are supported (3.3.7 ignored `addBatch` and `executeBatch` returned `null`; earlier 4.0 development builds threw `SQLFeatureNotSupportedException`; now the batch really runs, which is a behaviour change against 3.3.7). Consecutive inserts into one collection are sent as one `insertMany`; failures give a `BatchUpdateException`. See [Batches](sql/jdbc-driver.md#batches).
* `MongoSqlQueryHolder.stringToStatement(sql, charset)` and `MongoSqlQueryHolder.apply(sql, charset)` are deprecated since 4.0.0 and ignore the `charset`: the text is parsed as it is (3.3.7 re-encoded it with the charset). Use `stringToStatement(sql)` and `apply(sql)`. `stringToStatement` always parses and returns a fresh statement.
* **New:** parsed SQL statements are cached by their text (`dev.mongocamp.mongodb.sql.parseCacheSize`, default 256, 0 = off). See [Parse cache](sql/jdbc-driver.md#parse-cache).
* JDBC connections keep the `applicationName` property and the library pool defaults, and a URL `authSource` applies to credentials given as properties.
* **Breaking:** `setFetchSize(n)` with `n > 0` reads a `SELECT` lazily with a server cursor (batch size `n`) instead of loading the result completely (3.3.7 ignored the fetch size); `setFetchSize(0)` keeps the complete, materialised result. With streaming the metadata of `SELECT *` is built from the first batch, an error after the first batch is thrown by `ResultSet.next()` (as `SQLException`, a timeout as `SQLTimeoutException`), and a result set that is not read to the end keeps the cursor open until it, its statement or its connection is closed (a new query of the statement closes the previous streaming result set, also a query that does not parse). Without `setQueryTimeout` each wait for a batch is the default client wait of 10 seconds; a timeout ends the result set. Garbage collection of an unclosed result set does not release the cursor, only the server's idle cursor timeout does. `ResultSet.getFetchSize()` returns the fetch size for a streaming result set (materialised: `1`). See [Fetch size and streaming](sql/jdbc-driver.md#fetch-size-and-streaming).

### ResultSet

* The columns of `SELECT *` (and the fields that `*` or `t.*` expand to) are listed in the order of the fields in the documents, the first row first, followed by fields that appear only in later rows. 3.3.7 listed them in the hash order of a set, so the order looked random for more than four fields and `getColumnLabel(i)` / `getObject(i)` returned other columns.
* `SELECT *` keeps the `_id` column (3.3.7 dropped it unless the SQL text contained `_id`); `table.*` includes `_id` (see the select list rules above). Code that relies on the column count or position of `SELECT *` results must be adjusted. For an explicit select list `_id` is kept only when it is selected.
* Every label getter throws `SQLException` for a column that is not part of the result (3.3.7 returned `null`, `0` or `false` for some). `getString` returns `null` instead of `""` for a field that is missing in the current row. `getBigDecimal` and `getBytes` return `null` for a missing value, and `wasNull()` works. `findColumn` throws instead of returning `0`. Check labels, use `wasNull()` where `null` and `0` must be told apart.
* **Breaking:** `getLong`, `getInt` and `getBigDecimal` no longer convert through `double`. Int64 values above 2^53 and Decimal128 values are read exactly (3.3.7 rounded `9007199254740993` to `9007199254740992` and `Long.MaxValue` to `9223372036854775808` in `getBigDecimal`). `getInt(columnIndex)` saturates at `Int.MinValue`/`Int.MaxValue` like `getInt(columnLabel)` (3.3.7 wrapped, `3000000000` became `-1294967296`). Decimal128 values outside the `long` range saturate in `getLong`, as before. Numeric strings are read as `long` first (`"9007199254740993"` is exact), then as `double` (`"1e3"` is 1000); other strings still read as `0`. `getBigDecimal` reads numeric strings exactly with their scale (3.3.7: through `double`, `"0.1"` became `0.1000000000000000055511151231257827`). `getBigDecimal` of NaN or Infinity throws `SQLException` (3.3.7: `NumberFormatException`); Decimal128 NaN, Infinity and negative zero read like a double in `getDouble`, `getLong` and `getInt` (3.3.7: `ArithmeticException`).
* `getCharacterStream`, `getAsciiStream`, `getNString` and `getClob` read the value as text (3.3.7: `null` streams, or `SQLFeatureNotSupportedException`). `getBlob`, `getURL` and `getObject(label, Class)` return `null` for a null value.

* **Breaking:** an aggregate without `GROUP BY` over no rows returns one row with `count` 0 and the other aggregates `NULL` (3.3.7: `count` `NULL`); with `GROUP BY` or `DISTINCT` it returns no row (3.3.7: one row of `NULL` values). `getMetaData` of an empty result lists the columns of the select list (3.3.7: `SQLException` "No data in ResultSet"); with `*` it still needs a row.
* `ResultSetMetaData.getColumnCount` equals the number of labels, so values by index and by label agree and missing fields are `NULL`. 3.3.7 returned the number of distinct keys over all rows (for example 2 for `SELECT p.name FROM people p`). Every index has a label, name and type, `getColumnType` of a column that is absent in all rows is `NULL` (3.3.7: `NoSuchElementException`), and an index out of range throws `SQLException` (3.3.7: `IndexOutOfBoundsException`).
* Unqualified columns next to `*` or in a select list with an aliased or joined `FROM` clause are read from the merged row (3.3.7: `NULL`). A value resolved for a nested path label is not part of `getDocument` and is not written by `insertRow`, `updateRow` and `deleteRow`. These three methods throw `SQLException` when no row is positioned (3.3.7 passed `null` to the driver).

### DatabaseMetaData

* The pattern arguments of `getTables`, `getColumns` and `getSchemas` are JDBC search patterns and no longer regular expressions: `%` and `_` are wildcards, backslash escapes them (a backslash before any other character, or at the end, is a literal backslash), the whole name must match, regex syntax such as `db.*` or `name$` no longer works. `null` returns everything (3.3.7 threw `NullPointerException` in `getColumns`, `getIndexInfo` and `getSchemas`). `getIndexInfo` and `getPrimaryKeys` compare names for equality; `getPrimaryKeys` lists all matching tables.
* Methods that read from the server throw `SQLException` (original exception as cause) instead of the raw driver exception. `getIndexInfo` throws when the indexes of a collection cannot be read.
* `getURL` returns the connection URL (scheme, hosts, database and options) without user name, password and credential bearing options (`authMechanismProperties` and options containing `password`, `secret` or `token`). 3.3.7 returned a rebuilt `mongodb://host:port/db`. It does no network or DNS lookup; for `mongodb+srv` only the options written in the URL are shown. Read credentials from your own configuration.
* **Breaking:** `getDatabaseMajorVersion` and `getDatabaseMinorVersion` return the version of the MongoDB server (from `buildInfo`, for example 8 and 2), consistent with `getDatabaseProductVersion`. 3.3.7 returned the version of this library; use `getDriverMajorVersion` and `getDriverMinorVersion` for it.
* `getColumns` returns the standard columns `IS_GENERATEDCOLUMN` and `SCOPE_CATALOG` (misspelled `SCOPE_CATLOG` is kept as an alias).
* The result sets of `getColumns`, `getPrimaryKeys`, `getTypeInfo` and `getIndexInfo` list their columns in the order of the JDBC specification (the legacy `SCOPE_CATLOG` of `getColumns` comes last). 3.3.7 built the rows from Scala maps, so the column order was the hash order and `getColumnLabel(i)` / `getObject(i)` returned other columns than the JDBC javadoc names. Code that reads by label is not affected, code that reads by index must be adjusted.
* **Breaking:** `getTypeInfo` returns `PRECISION` as an integer (3.3.7: the strings `"800"` and `"16777216"`), and `ORDINAL_POSITION` of `getColumns` and `getIndexInfo` starts at 1 as the JDBC javadoc requires (3.3.7: 0). Code that read `getString("PRECISION")` still works; code that added 1 to `ORDINAL_POSITION` must no longer do so. For `getColumns` the position starts at 1 per table and is the position of the field in the table, independent of the pattern (3.3.7: one counter over all tables, counting only the fields that matched the pattern).
* **Breaking:** the result sets of `getPrimaryKeys` and `getIndexInfo` follow the JDBC types: `getIndexInfo` returns `NON_UNIQUE` as a boolean (3.3.7: "YES"/"NO"; `getString("NON_UNIQUE")` now returns "true"/"false" instead of "YES"/"NO"), `CARDINALITY` and `PAGES` as long (3.3.7: the string "0") and `TYPE` as `tableIndexOther`, `tableIndexHashed` for hashed indexes (3.3.7: 0, `tableIndexStatistic`), `getPrimaryKeys` numbers `KEY_SEQ` from 1 (3.3.7: 0). `getTables`, `getSchemas` and `getCatalogs` already matched the javadoc types; `getColumns`, `getTypeInfo` and `getIndexInfo` `ORDINAL_POSITION` / `PRECISION` are listed above. `short` columns (for example `KEY_SEQ`) are stored as int, read them with `getShort` or `getInt`.
* **Breaking:** `getPrimaryKeys` reports exactly one row per table, the `_id` (`COLUMN_NAME` `_id`, `KEY_SEQ` 1, `PK_NAME` `_id_`), because that is the primary key of a MongoDB collection. 3.3.7 listed one row per unique index with only its first field; other unique indexes are listed by `getIndexInfo`. Views, time-series collections and `system.*` collections have no primary key row, they have no `_id_` index.
* **Breaking:** `getIndexInfo` follows the javadoc: `unique = true` returns only unique indexes (3.3.7: all), `ASC_OR_DESC` is `A` for 1, `D` for -1 and `null` for text, hashed and geospatial indexes (3.3.7: always `A`), `INDEX_QUALIFIER` is the catalog (same value as `TABLE_CAT`, 3.3.7: the database name), `FILTER_CONDITION` is `null` or the `partialFilterExpression` as JSON (3.3.7: empty string), `TYPE` is `tableIndexHashed` for hashed indexes and `tableIndexOther` otherwise, and the rows are sorted by `NON_UNIQUE`, `TYPE`, `INDEX_NAME`, `ORDINAL_POSITION`. The columns of a compound index are listed in the order of the index key for any number of fields (the order was lost above four fields); a text index lists its other key fields too, at their place in the key (3.3.7: only the text fields). `FILTER_CONDITION` keeps the key order of the filter. Views and `system.*` collections are skipped, so `table = null` works on a database with views.
* **Breaking:** `getTableTypes` returns two rows, `TABLE` and `VIEW` (3.3.7: `COLLECTION`), the values of `TABLE_TYPE` in `getTables`. `getTables` reports views as `VIEW` (`REMARKS` and `TYPE_NAME` of a view are `VIEW`, 3.3.7: `COLLECTION`) and collections, including time-series collections, as `TABLE` (3.3.7: every namespace as `TABLE`). It honours its `types` argument: `null` or an empty array returns all, `TABLE` or the legacy `COLLECTION` selects the tables, `VIEW` the views (case-insensitive); 3.3.7 ignored the argument.
* **Breaking:** `getTables` and `getColumns` no longer list `system.*` namespaces (`system.views`, `system.buckets.*`, `system.profile`, ...); 3.3.7 listed them as tables. `getColumns` still lists the columns of views.
* **Breaking:** `getColumns` derives the columns from a random sample of 1000 documents per collection (property `dev.mongocamp.mongodb.jdbc.schemaSampleSize`, `0` analyses every document as 3.3.7 did). Rarely used fields of larger collections may be missing; set the property to `0` to keep the old behaviour. For collections larger than the sample, the set of columns, `DATA_TYPE` / `TYPE_NAME` (the alphabetically first type found in the sample) and `ORDINAL_POSITION` may differ from call to call; `0` makes them deterministic.
* **Breaking:** `getColumns` over several tables no longer adds the columns of earlier tables to the later ones (3.3.7 returned the columns of the first table again for the second).
* Every `DatabaseMetaData` method that returns a `ResultSet` returns one, never `null` (3.3.7: `getColumnPrivileges`, `getTablePrivileges`, `getBestRowIdentifier`, `getVersionColumns`, `getImportedKeys`, `getExportedKeys` and `getCrossReference` returned `null`). Result sets without rows, also searches that match nothing, carry the columns of the javadoc, so `getMetaData()` works (3.3.7 threw "No data in ResultSet").

## Dependency changes

| Dependency | 3.3.7 | 4.0.0 |
|---|---|---|
| Caffeine | not used | 3.3.1 (new, bounded relation cache and DAO cache) |
| scala-logging | 3.9.6 | 4.0.0 (major) |
| lucene-queryparser | 10.5.2 | 10.6.1 |
| config (Typesafe) | 1.4.9 | 1.4.10 |
| joda-time | 2.15.0 | 2.15.2 |
| zstd-jni (provided) | 1.5.7-24 | 1.6.0-2 |
| mongo-scala-driver | 5.13 | 5.17 |
| Scala | 2.13.18 and 3.9.0 | unchanged, see [Scala Compatibility](/documentation/scala-compatibility) |

Check that your build does not pin an older scala-logging.
