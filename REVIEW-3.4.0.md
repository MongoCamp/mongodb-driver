# Review of 3.4.0 (v3.3.7..develop) and plan for 3.4.1

Method: three parallel code reads (JDBC/SQL; GridFS/observers/sync; Lucene/BSON/DAO/relations/config).
Nothing was compiled or run. Items marked **verified** were checked directly against the code by the
lead reviewer; everything else is a subagent reading and should be reproduced with a test first.

## 3.4.1 candidates, in suggested order

### 1. Relation cache keys collide across providers and DAO types (medium, verified)
`relation/OneToOneRelationship.scala:11`, `OneToManyRelationship.scala:11`: `id` is built from
`dao.databaseName`, `dao.name` and `daoKey`. It has no provider or element type, and the cache is global.
- Two `DatabaseProvider`s (clusters/tenants) with the same db and collection names read each other's rows.
- Two DAOs on one collection with different `A` share entries; the erased `asInstanceOf[List[A]]` fails later with `ClassCastException`.
- Only affects `useCache=true` (default is now `false`).
- Fix: add `System.identityHashCode(dao.provider)` and the DAO's element class to `id`. Test: two providers, same names.

### 2. GridFS downloads time out after 10s (medium, verified)
`gridfs/Base.scala:72-97`: `downloadFileResult`, `downloadStreamResult` and `streamObserverResult` now do
`Await.result(observer.done, maxWait)` with `DefaultMaxWaitDuration` (10s, `reference.conf:15`).
v3.3.7 waited without limit.
- Downloads over 10s throw `TimeoutException`; the caller's output is left truncated.
- Errors now throw instead of returning -1.
- Fix: use a long default for these overloads (sync `maxWait` is 600s, or `Duration.Inf`) and document it.

### 3. JDBC statements work after `Connection.close()` (medium)
`MongoJdbcConnection.scala:79-84` with `DatabaseProvider.scala:49-70`: `close()` now calls `closeClient()`,
which clears the cached client, and `provider.client` lazily creates a new one. Statements only check their own `closed` flag.
- `conn.close(); stmt.executeQuery(...)` succeeds on a fresh client that is never closed (leaked pools/threads).
- Fix: `createStatement`, `prepareStatement` and statement execution call the connection's `checkClosed`.

### 4. JDBC `_id` is dropped from results (medium)
`MongoPreparedStatement.scala:90`, `MongoSqlQueryHolder.scala:258-262, 414-419`: `_id` is kept only if a selected
key or alias is `_id`. `SELECT _id AS id` and `SELECT * ... WHERE _id = ?` now drop it; v3.3.7 kept it whenever the SQL text contained `_id`.
- Fix: also check the selected expression, and decide explicitly whether `SELECT *` keeps `_id`.

### 5. `ResultSet.getString` returns null for a missing field (medium)
`MongoDbResultSet.scala`: the missing-field case gives `null` instead of `""`, so `rs.getString("x").length` can throw an NPE on sparse documents.
`requireColumn` is applied to `getString`, `getBoolean`, `getDouble`, `getObject`, `instantOption` but not `getInt`, `getLong` etc.
- Fix: apply `requireColumn` consistently, check `wasNull`, and document the change.

### 6. Sync with custom `idColumnName` (medium)
`sync/MongoSyncOperation.scala:108`: the write is now `ReplaceOneModel(equal(idColumnName, ...), doc, upsert)` (was `InsertOne`).
If the column is not `_id`, the target `_id` can differ from the source and the replace fails with an immutable `_id` error; the retry fails the same way.
`getObjectId(idColumnName)` also throws for a non-ObjectId column. Default `_id` works.
- Fix: filter on `_id`, or strip `_id` from the replacement document. Add a test with a custom id column.

### 7. `updateDocumentValue` on a null parent (medium)
`bson/BsonConverter.scala:~338`: a parent key holding `BsonNull` now throws `IllegalArgumentException`
(`{address: null}` + `"address.city"`). Before, the sub-document was created. Null holds no data, so treat it like a missing key and throw only for non-null, non-document values.
The throw for non-document parents is not in any commit message or the changelog.

### 8. SQL `LIKE` and string-literal behavior changes (medium)
`MongoSqlQueryHolder.scala:372-384, 887-924, 272-276`:
- A non-literal right-hand side (`col LIKE other_col`, bound expression) now throws `IllegalArgumentException`.
- Patterns are anchored (`^...$`) with options `"is"` (`.` matches newlines).
- `WHERE x = 'null'` is now the string "null" instead of Mongo null (likely a fix).
- Only `''` is decoded as an escape.
- Action: document; decide whether the non-literal case should fall back instead of throwing.

### 9. Backslash in `setString` (unverified)
The reviewer assumed JSqlParser 5.x does not treat `\'` as an escape. If it does, a parameter ending in `\` breaks the literal in `SqlParameterRenderer.stringLiteral`.
- Action: write a test with `setString(1, "\\")` and `"a\\'b"` before deciding anything.

### 10. CHANGELOG and migration notes (required)
`CHANGELOG.md` has no 3.4.0 section. See the breaking-change list below. Also note the dependency changes: Caffeine 3.3.1 (new),
scala-logging 3.9.6 to 4.0.0 (major), mongo-scala-driver 5.13 to 5.17.

## Lower-priority findings

| Area | Where | Issue |
|---|---|---|
| GridFS | `GridFSDAO.scala:27-34` | `protected var bucket` became `def`: subclass assignment no longer compiles, binary break. `with*` setters now accumulate instead of resetting. |
| GridFS | `GridFSStreamObservable.scala:46-50` | Eager observable (used by `insertOne`) can be subscribed once; a second subscription errors, so retry/`repeat` breaks. |
| GridFS | `GridFSStreamObservable.scala:17-26` | `isPublishing` returns to `false` after completion. |
| GridFS | `GridFSStreamObservable.scala:149-150` | `bufferSize = 0` loops forever (existed before 3.4). Validate it. |
| Utils | `utils/FileUtils.scala` | `deleteOnExit` removed; external callers of `getFile` leak temp files. |
| Server | `server/LocalServer.scala:17-22` | Empty temp file now exists at the H2 path before startup. Probably fine, unconfirmed; check `LocalServerSuite`. |
| Observers | `database/ChangeObserver.scala` | Exceptions in the user change callback are not caught (documented). `apply`/`unapply` gained a parameter: binary break. |
| DAO | `MongoDAO.scala:42` | `val collection` became `def`; subclasses overriding it as a `val` are no longer re-resolved after `closeClient()`. |
| Relations | `relation/RelationCache.scala:4` | Default is now `BoundedTtlRelationCache`; casts to `DefaultRelationCache` throw `ClassCastException`. |
| JDBC | `MongoPreparedStatement.scala:258-269` | `setObject` with `java.util.List`/`Array` binds a quoted `toString`; Iterable elements containing `"` throw `SQLException`. |
| JDBC | `MongoDatabaseMetaData.scala` | Null `schemaPattern`/`tableNamePattern` still NPE (now wrapped); patterns used as unescaped regexes (pre-existing). |
| JDBC | `MongoDatabaseMetaData.scala` (`withoutCredentials`) | User-info with `/` or a literal `@` in the password is not stripped from `getURL`. |

## Intentional breaking changes needing migration notes

- Lucene: `-*:*` matches nothing; unsupported query types throw; fields starting with `$`, empty fields or empty segments are rejected (breaks `a.$b` paths).
- `fieldComparisonFilter` uses `$expr` with an operator whitelist and strict field-name validation; `==` is strict BSON equality; `<`/`>` use BSON type order. Old behavior is `fieldComparisonFilterJs` (deprecated).
- `importJsonFile` is all-or-nothing: throws `IllegalArgumentException` on a bad line, `FileNotFoundException` on a missing file.
- `MongoIndex` errors propagate (`indexList`, `hasIndexForField`, `indexForName` can throw).
- `updateDocumentValue` keeps BSON types and throws on a non-document parent.
- Decode errors throw `MongoCampDecodingException`; one bad document fails the whole `find`.
- Relationship `useCache` defaults to `false`; new bounded 5-minute-TTL cache.
- Change observers are cancellable and `ChangeObserver[A]` decodes full documents.
- `withTransaction`: commit failures propagate, abort errors are suppressed.
- `MongoConfig` TLS options (`tls=false` never disables TLS); `toString` no longer prints the password; `MongoDAO.toString` no longer prints the config.
- Sync runs in batches (`batchSize=1000`); writes are upserts, not atomic across batches.
- JDBC: `execute(sql)` throws instead of returning `false`; parse errors throw instead of returning an empty `ResultSet`; `addBatch`/`executeBatch` throw `SQLFeatureNotSupportedException`; `setMaxRows`/`setFetchSize` take effect or throw; `findColumn` throws on an unknown column; text readers check the column label; `SCOPE_CATLOG` kept as an alias.

## Checked and looked sound

Negated match-all (`$nor:[{}]`), FILTER treated like MUST, boost unwrap, `RegexEscape`, the `DatabaseProvider` TrieMap and
double-checked client, the pagination facet/count rewrite, GridFS observable/observer concurrency (wip drain loop, `terminated` CAS, close-once),
`SqlParameterRenderer.bind` quote/comment scanning, JDBC URL credential and authSource handling, `MongoJdbcCloseable` idempotence,
`StoredSyncException` equality.
