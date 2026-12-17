# Migration to 3.4

This page lists every change in 3.4.0 that a caller of 3.3.7 can see, grouped by area. Each item says what changed and what to do. The text describes the final behaviour of 3.4.0.

## Overview

* Most items are error handling: operations that returned an empty result, `-1`, `null` or silently did nothing now throw.
* Three case classes gained fields (`ChangeObserver`, `MongoConfig`, `MongoSyncOperation`). Recompile all dependents, and add wildcards to fixed-arity pattern matches.
* The JDBC driver and the SQL layer are stricter and closer to the JDBC specification (see [SQL and JDBC](#sql-and-jdbc)).
* Relationship caching is opt-in.
* Dependencies changed, see [Dependency changes](#dependency-changes).
* Items that are known and planned for 3.4.1 are listed under [Known limitations](#known-limitations-planned-for-3-4-1).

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
* `importJsonFile` supports http(s) URLs and closes the jar file systems it opens.
* `FileUtils.getFile(url)` no longer registers `deleteOnExit` for the temporary file of non-`file:` URLs. The caller deletes the returned file when done.

### Operations and indexes

* `replaceOne(value)`, `replaceOne(value, options)`, `deleteOne(value)` and `CrudObserver.deleteValue` throw `IllegalArgumentException("Document has no _id")` instead of `NoSuchElementException`. Catch the new exception.
* `indexList()`, `indexForName()`, `hasIndexForField()`, `MongoIndex.convertIndexDocumentsToMongoIndexList` and `MongoIndex.hasIndexForFieldWithName` throw (for example `TimeoutException`) when the indexes cannot be read. They used to return an empty list, `None` or `false`.
* `DatabaseProvider#DocumentDao` uses the provider it is constructed with. `compactDatabase` compacts the collections of the requested database.

### BSON

* `updateDocumentValue` keeps the BSON types (an `Int64` is no longer read back as `Int32`), copies `BsonDocument` and `BsonArray` values and throws `IllegalArgumentException` when a parent key of a nested key exists but is not a document.

### Decoding

* Documents that cannot be decoded fail the observable with `MongoCampDecodingException` instead of emitting `null`. One bad document fails the whole `find`. Code that filtered `null` has to handle the exception.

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

### Sync

* Changed documents are replaced via upsert and overwrite the target document instead of failing with `E11000`. `syncStrategy` is deprecated and has no effect.
* `MongoSyncOperation` has a new trailing parameter `batchSize` (default 1000, must be greater than 0). `apply`, `copy` and `unapply` changed (binary incompatible); fixed-arity matches need a fifth wildcard. Documents are processed in batches, writes are upserts and not atomic across batches. A failed run keeps `_lastSync` on completed batches.
* Id columns of any BSON type and a custom `idColumnName` are supported.
* Exceptions in the sync log are stored as `{message, className}` and can be read back. `getMessage` is `null` (3.3.7: `""`) when no message was stored, and the exception is a `StoredSyncException` (a `MongoSyncException`). Null-check the message. Do not put credentials into exception messages, they are persisted unsanitised.

### GridFS

* `GridFSDAO.bucket` (protected) is a `def` instead of a `var`, resolved from the provider on every use. A subclass that assigns it no longer compiles, and the change is binary incompatible. The DAO keeps working after `closeClient()`, and the `with*` methods of a DAO created for `db:bucket` target that database and bucket.
* The `with*` methods (`withReadConcern`, `withWriteConcern`, `withChunkSizeBytes`, `withReadPreference`) compose: later calls keep the settings of earlier calls instead of replacing them.
* `downloadFileResult` and `downloadStreamResult` throw stream errors (for example an unknown file id) instead of returning `-1`, and a failing `OutputStream` throws as well. Catch the exception instead of checking for `-1`.
* **Waiting:** the overloads without `maxWait` wait without a limit, exactly like 3.3.7 (they do not time out after 10 seconds). The overloads with `maxWait` bound the wait: on timeout they throw `TimeoutException`, cancel the download and close the `OutputStream` or file, which then holds an incomplete download. An interrupted wait also cancels the download and closes the output. Cancelling does not close the output during a running write.
* `streamObserverResult` is `private[mongodb]` (3.3.7: `protected`). Subclasses outside the package use `downloadFileResult`, `downloadStreamResult` or `observer.done`.
* `GridFSStreamObservable`: can be subscribed more than once (the lazy variant opens a fresh stream, the eager variant signals `onError` to the second subscriber), opens its stream lazily, honours `request(n)`, closes the stream exactly once and closes a caller-supplied stream when cancelled early. `isPublishing` is `true` while a subscription is active and `false` again after completion, so it is not a completed flag. `bufferSize` must be greater than 0 (3.3.7 looped forever for `bufferSize <= 0`, now `IllegalArgumentException`). `subscribe` no longer rethrows an exception of the subscriber's `onSubscribe`, it logs it and cancels the subscription.
* `find(..., limit)` honours the limit. The default chunk size is 256 KiB (3.3.7: 301 KiB because of a typo). A non-positive `chunkSizeBytes` throws immediately.

## SQL and JDBC

### SQL (also used by the JDBC driver)

* `LIKE` patterns are anchored: `LIKE 'abc'` no longer matches `xabcx`, use `'%abc%'`. `%` and `_` are wildcards, regex metacharacters are literal, and values with line breaks match.
* `LIKE ... ESCAPE` is honoured (3.3.7 ignored it, so the escape character was matched literally; double it to match it literally). An escape character followed by anything other than `%`, `_` or the escape character, or at the end of the pattern, throws. A single quote is accepted as escape character.
* String literals `'null'` and `'NULL'` are text and no longer BSON `null` (use `IS NULL` or `setNull`). Doubled quotes in a literal are unescaped (`'O''Neil'` becomes `O'Neil`). Lexer errors in the SQL text are reported as `SQLException` through JDBC.
* `table.*` in a select list behaves like `*`.

### Connection and statements

* The URL options and credentials of the JDBC URL are applied (`tls`, `authSource`, `replicaSet`, credentials, `mongodb+srv`). A URL that worked before can now fail, for example with `tls=true` and no TLS server. Remove options you do not want applied.
* `execute` and `executeQuery` throw `SQLException` for null SQL, parse errors and unsupported statements (for example `CREATE VIEW`, also through Liquibase) instead of returning `false` or an empty `ResultSet`.
* After `Connection.close()`: `createStatement()` and `prepareStatement(sql)` throw `SQLException` at creation, executing an existing statement throws `SQLException` (3.3.7: `IllegalStateException`), `getMetaData()` throws, statements and result sets report `isClosed() == true`, and `DatabaseMetaData` methods and `ResultSet.insertRow/updateRow/deleteRow/refreshRow` throw `SQLException`. No new MongoDB client is created after close. `isValid()` returns `false` (3.3.7: threw). `close()` is idempotent.
* `setMaxRows`/`getMaxRows` are supported and bound the result; a negative value for `setMaxRows` or `setFetchSize` throws `SQLException`. `getFetchSize` defaults to 0.
* `setBlob`, `setBinaryStream`, `setAsciiStream`, `setUnicodeStream`, `setRef`, `setRowId`, `setSQLXML`, `setArray`, `addBatch` and `executeBatch` throw `SQLFeatureNotSupportedException` instead of doing nothing. Use `setString` or `setBytes` and execute statements one by one. `setNString`, `setCharacterStream`, `setClob` and similar bind the value as text.
* String parameters are escaped, `?` inside literals is not a placeholder, and `setObject(String)` is quoted. `CallableStatement.getString(index)` returns bound values with their quotes (`O'Neil`). A `?` inside a backtick identifier is no longer a placeholder, so later parameter indexes shift by one.
* `setObject` with a `java.util.Collection` or an array (not `Array[Byte]`) binds a JSON array such as `["a","b"]` instead of the quoted `toString`. Elements with a double quote throw `SQLException`.

### ResultSet

* `SELECT *` and `table.*` keep the `_id` column (3.3.7 dropped it unless the SQL text contained `_id`). Code that relies on the column count or position of `SELECT *` results must be adjusted. For an explicit select list `_id` is kept only when it is selected.
* Every label getter throws `SQLException` for a column that is not part of the result (3.3.7 returned `null`, `0` or `false` for some). `getString` returns `null` instead of `""` for a field that is missing in the current row. `getBigDecimal` and `getBytes` return `null` for a missing value, and `wasNull()` works. `findColumn` throws instead of returning `0`. Check labels, use `wasNull()` where `null` and `0` must be told apart.
* `getCharacterStream`, `getAsciiStream`, `getNString` and `getClob` read the value as text (3.3.7: `null` streams, or `SQLFeatureNotSupportedException`). `getBlob`, `getURL` and `getObject(label, Class)` return `null` for a null value.

### DatabaseMetaData

* The pattern arguments of `getTables`, `getColumns` and `getSchemas` are JDBC search patterns and no longer regular expressions: `%` and `_` are wildcards, backslash escapes them, the whole name must match, regex syntax such as `db.*` or `name$` no longer works. `null` returns everything (3.3.7 threw `NullPointerException` in `getColumns`, `getIndexInfo` and `getSchemas`). `getIndexInfo` and `getPrimaryKeys` compare names for equality; `getPrimaryKeys` lists all matching tables.
* Methods that read from the server throw `SQLException` (original exception as cause) instead of the raw driver exception. `getPrimaryKeys` and `getIndexInfo` throw when the indexes cannot be read.
* `getURL` returns the connection URL (scheme, hosts, database and options) without user name, password and credential bearing options (`authMechanismProperties` and options containing `password`, `secret` or `token`). It no longer returns a rebuilt `mongodb://host:port/db`. It does no network or DNS lookup; for `mongodb+srv` only the options written in the URL are shown. Read credentials from your own configuration.
* `getColumns` returns the standard columns `IS_GENERATEDCOLUMN` and `SCOPE_CATALOG` (misspelled `SCOPE_CATLOG` is kept as an alias).

## Dependency changes

| Dependency | 3.3.7 | 3.4.0 |
|---|---|---|
| Caffeine | not used | 3.3.1 (new, bounded relation cache) |
| scala-logging | 3.9.6 | 4.0.0 (major) |
| mongo-scala-driver | 5.13 | 5.17 |
| Scala | see [Scala Compatibility](/documentation/scala-compatibility) | 2.13.18 and 3.9.0 |

Check that your build does not pin an older scala-logging.

## Known limitations (planned for 3.4.1)

* `setObject` with nested Java collections (for example a `List` of `List`s) binds the nested value as JSON text.
* `SELECT p.*, c.x` over a join and alias handling with `p.*`: `getColumnCount` and the column labels can disagree.
* `GridFSDAO` uploads: after a write error `onNext` does not unsubscribe, so already requested chunks are still read (no hang, only wasted work).
