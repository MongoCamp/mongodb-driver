## [v4.0.4] - 2026-12-28
### :sparkles: New Features
- [`5f6399d`](https://github.com/MongoCamp/mongodb-driver/commit/5f6399db277855de4dec69da945b37f8143071ff) - **database**: make closeForever of the DatabaseProvider public *(commit by [@QuadStingray](https://github.com/QuadStingray))*
- [`9fc2cb7`](https://github.com/MongoCamp/mongodb-driver/commit/9fc2cb70b491a58a5196cc4a541c7b90e3631f6e) - **pagination**: paginate with a known total count *(commit by [@QuadStingray](https://github.com/QuadStingray))*
- [`0a0f020`](https://github.com/MongoCamp/mongodb-driver/commit/0a0f0207b0fdfc4a890ea72373603b21b96b84e8) - **json**: add toObjectOrThrow and deprecate toObject *(commit by [@QuadStingray](https://github.com/QuadStingray))*
- [`8b2d1cc`](https://github.com/MongoCamp/mongodb-driver/commit/8b2d1cc500c98e8ff1990540e32f972c4e85397d) - **dao**: public read access to the databaseProvider of a DAO *(commit by [@QuadStingray](https://github.com/QuadStingray))*

### :wrench: Chores
- [`3a93a99`](https://github.com/MongoCamp/mongodb-driver/commit/3a93a993206af46c52fac0d19402b861a49fd1a3) - set version to 4.0.4 *(commit by [@QuadStingray](https://github.com/QuadStingray))*


## [v4.0.3] - 2026-12-25
### :bug: Bug Fixes
- [`974135a`](https://github.com/MongoCamp/mongodb-driver/commit/974135a3e3480caa5fe59b41a593eb8ba528aa1f) - **docs**: the changelog no longer breaks the build of the documentation *(commit by [@claude](https://github.com/claude))*

### :zap: Performance Improvements
- [`41e6835`](https://github.com/MongoCamp/mongodb-driver/commit/41e68351d1060484cc55e10511e2e563e8324ea1) - **gridfs**: download with known file information without a query of the files collection *(commit by [@claude](https://github.com/claude))*
- [`26f96b0`](https://github.com/MongoCamp/mongodb-driver/commit/26f96b01774112a85bf6c4e0e95da0bf0acb6096) - **gridfs**: uploadFile reads and reserves whole steps *(commit by [@claude](https://github.com/claude))*
- [`caf49ac`](https://github.com/MongoCamp/mongodb-driver/commit/caf49ac5a8ea9522eb2030516df3b197e042a9c2) - **gridfs**: default chunk size 255 KiB instead of 256 KiB *(commit by [@claude](https://github.com/claude))*

### :wrench: Chores
- [`268ade0`](https://github.com/MongoCamp/mongodb-driver/commit/268ade058b01c93faf53ca1a97d0a59c04d0eb0c) - set version to 4.0.3 *(commit by [@claude](https://github.com/claude))*
- [`2dcf581`](https://github.com/MongoCamp/mongodb-driver/commit/2dcf581512f8eedbdc22fdaea7ab571db6827743) - merge main into the branch, keep the version 4.0.3 *(commit by [@claude](https://github.com/claude))*
- [`b3086ee`](https://github.com/MongoCamp/mongodb-driver/commit/b3086ee35e2375573f7e8f35d074414020ae9e69) - set version to 4.0.3.snapshot *(commit by [@claude](https://github.com/claude))*
- [`bb22c05`](https://github.com/MongoCamp/mongodb-driver/commit/bb22c05f9cec09782a34cc8204f80bc484dd4d89) - set version to 4.0.3 *(commit by [@claude](https://github.com/claude))*


## [v4.0.2] - 2026-12-25
### :sparkles: New Features
- [`e7765ca`](https://github.com/MongoCamp/mongodb-driver/commit/e7765ca4b991b2e4a33c6d0d61a9f4a9075b1389) - **gridfs**: transfer files in small steps, short names in the JSON schema *(commit by [@claude](https://github.com/claude))*

### :bug: Bug Fixes
- [`47a7adc`](https://github.com/MongoCamp/mongodb-driver/commit/47a7adc2d87bcbdf2e99e4065b78511c7a4f0384) - **gridfs**: limit the bytes per response for downloads of files with large chunks *(commit by [@claude](https://github.com/claude))*

### :wrench: Chores
- [`bc315aa`](https://github.com/MongoCamp/mongodb-driver/commit/bc315aaf7140279b20183df4ff735d5b94e47e9d) - set version to 4.0.2 *(commit by [@claude](https://github.com/claude))*


## [v4.0.1] - 2026-12-23
### :sparkles: New Features
- [`884d5ea`](https://github.com/MongoCamp/mongodb-driver/commit/884d5ea48d574bc19b28d32ad646b0d3d9dc8dba) - **lucene**: options for the conversion of a query to a filter *(commit by [@QuadStingray](https://github.com/QuadStingray))*

### :wrench: Chores
- [`6987a94`](https://github.com/MongoCamp/mongodb-driver/commit/6987a9461b71119bd3515ad6d870e4f6ab9deb91) - merge main into feature/lucene-query-options *(commit by [@QuadStingray](https://github.com/QuadStingray))*
- [`66f7fd1`](https://github.com/MongoCamp/mongodb-driver/commit/66f7fd149ff4f2b3494089c216e40f80fa6341e3) - set version to 4.0.1 *(commit by [@QuadStingray](https://github.com/QuadStingray))*


## [v4.0.0] - 2026-12-23
### :boom: BREAKING CHANGES
- due to [`17545cd`](https://github.com/MongoCamp/mongodb-driver/commit/17545cd87b1292a8aca81465f40d908f47794eac) - propagate commit failure from withTransaction and suppress abort errors *(commit by [@QuadStingray](https://github.com/QuadStingray))*:

  a failed commit in withTransaction now throws the driver exception (e.g. MongoException) instead of IllegalStateException; callers catching IllegalStateException must catch MongoException.

- due to [`dbf5c62`](https://github.com/MongoCamp/mongodb-driver/commit/dbf5c6214fb9f2a763dda6977500bd5a975365f8) - throw MongoCampDecodingException instead of emitting null on decode errors *(commit by [@QuadStingray](https://github.com/QuadStingray))*:

  undecodable documents now fail the observable with MongoCampDecodingException instead of emitting null; callers that filtered nulls must handle the exception.

- due to [`89a1910`](https://github.com/MongoCamp/mongodb-driver/commit/89a19102bc7c1caf4e1e1084dca3e571205efe8e) - escape string parameters and ignore placeholders inside literals *(commit by [@QuadStingray](https://github.com/QuadStingray))*:

  SQL string literals 'null'/'NULL' are now kept as text instead of BSON null (use IS NULL / setNull), and doubled quotes are unescaped.

- due to [`cf344a0`](https://github.com/MongoCamp/mongodb-driver/commit/cf344a097714d7320434ebfa1f38670095b1fda0) - honour connection string options when connecting *(commit by [@QuadStingray](https://github.com/QuadStingray))*:

  JDBC URL options and credentials that were ignored are now applied, so URLs that worked before can now fail (e.g. tls=true without a TLS server); remove options you do not want applied.

- due to [`53765b3`](https://github.com/MongoCamp/mongodb-driver/commit/53765b3defd7d6e2b089136a8b45d8cbe95cc4c6) - anchor and escape LIKE patterns, support underscore wildcard *(commit by [@QuadStingray](https://github.com/QuadStingray))*:

  LIKE patterns are anchored (LIKE 'abc' no longer matches 'xabcx'; use '%abc%'), `_` is a single-char wildcard, regex metacharacters are literal.

- due to [`c100bff`](https://github.com/MongoCamp/mongodb-driver/commit/c100bffd700f31ed6eb8aa327204ef289013dd4e) - replace changed documents via upsert and honour configured maxWait *(commit by [@QuadStingray](https://github.com/QuadStingray))*:

  sync now overwrites changed target documents (upsert) instead of failing on duplicates; `syncStrategy` is deprecated and has no effect.

- due to [`f675ba0`](https://github.com/MongoCamp/mongodb-driver/commit/f675ba08e87381860c180212b221c0f26bb33326) - throw SQLException from execute/executeQuery and detect _id by selected fields *(commit by [@QuadStingray](https://github.com/QuadStingray))*:

  execute/executeQuery throw SQLException for null SQL, parse errors and unsupported statements (e.g. CREATE VIEW, also via Liquibase) instead of returning false/an empty ResultSet. MongoPreparedStatement.executeQuery keeps the `_id` column only when the query actually selects it (before, any `_id` text in the SQL, e.g. in WHERE or `user_id`, kept it).

- due to [`7034153`](https://github.com/MongoCamp/mongodb-driver/commit/703415397722ef231c9e0c3fb571ef92e049ceb5) - support setMaxRows/getMaxRows to bound result size *(commit by [@QuadStingray](https://github.com/QuadStingray))*:

  setMaxRows and setFetchSize throw SQLException for a negative value (it used to be ignored). Pass 0 or a positive number.

- due to [`8c715be`](https://github.com/MongoCamp/mongodb-driver/commit/8c715beb7b7bfed05d4dee2dacf95de99315996b) - resolve MongoDAO collection lazily so DAOs survive closeClient *(commit by [@QuadStingray](https://github.com/QuadStingray))*:

  MongoDAO.collection is now a def. Callers stay binary compatible (the accessor collection() exists before and after); code that uses dao.collection as a stable path (imports, singleton types) is no longer source compatible.

- due to [`f733667`](https://github.com/MongoCamp/mongodb-driver/commit/f733667f8d61df10184bdd63fadcd19015507edc) - bounded thread-safe relation cache and useCache defaulting to false *(commit by [@QuadStingray](https://github.com/QuadStingray))*:

  relationship caching is opt-in (useCache defaults to false); DefaultRelationCache is deprecated in favour of BoundedTtlRelationCache.

- due to [`e0e2a69`](https://github.com/MongoCamp/mongodb-driver/commit/e0e2a694becf934e6ae8fa2fdf7cafbbc1207a14) - wait for download completion with Promise and timeout instead of busy loop *(commit by [@QuadStingray](https://github.com/QuadStingray))*:

  (1) Stream errors (e.g. unknown file id) no longer return the sentinel -1; downloadFileResult/downloadStreamResult now throw the error, and a failing OutputStream throws as well. Catch the exception instead of checking for -1. (2) The existing signatures now wait at most the configured maxWait (default 10 s) and throw TimeoutException; pass a larger maxWait via the new overloads for long downloads. (3) streamObserverResult was narrowed from protected to private[mongodb]; subclasses outside the package must use downloadFileResult/downloadStreamResult or observer.done instead.

- due to [`d175a1a`](https://github.com/MongoCamp/mongodb-driver/commit/d175a1a1f7abcae5c9a6dcfbe1c8a6ee3f2f24c5) - make change observers cancellable and add error callback *(commit by [@QuadStingray](https://github.com/QuadStingray))*:

  ChangeObserver gained a second case class field (onErrorCallback), so its constructor, copy and unapply changed. Binary compatibility is lost (recompile dependents) and pattern matches like `case ChangeObserver(cb) =>` must become `case ChangeObserver(cb, _) =>`. Calls such as ChangeObserver(cb) still compile unchanged.

- due to [`a7c44ad`](https://github.com/MongoCamp/mongodb-driver/commit/a7c44add078c83028da32aceee14aefd8c773a89) - deliver decoded documents to plain change observers and share cancellation base *(commit by [@QuadStingray](https://github.com/QuadStingray))*:

  events whose full document cannot be decoded into A are no longer delivered to the change callback but reported to onErrorCallback. Use a Document-typed observer/DAO when every raw event is needed.

- due to [`f618d12`](https://github.com/MongoCamp/mongodb-driver/commit/f618d1248daa6ad455ad8cd0bea4f1ecb7a96518) - configure TLS via MongoConfig *(commit by [@QuadStingray](https://github.com/QuadStingray))*:

  two fields were appended to the MongoConfig case class, so  
  MongoConfig.apply/copy/unapply and the constructor change signature  
  (binary-incompatible; fixed-arity pattern matches on MongoConfig(...) no  
  longer compile). Named/positional MongoConfig(...) calls stay source  
  compatible. Recompile dependents and add the two extra patterns (or use  
  named accessors) when matching.

- due to [`27ad148`](https://github.com/MongoCamp/mongodb-driver/commit/27ad148c3babba562928294f8d3b7ce47b5481c3) - build fieldComparisonFilter with $expr and operator whitelist *(commit by [@QuadStingray](https://github.com/QuadStingray))*:

  fieldComparisonFilter throws IllegalArgumentException for operators outside the whitelist and for field names that are not plain dotted paths (previously arbitrary JavaScript was accepted). == and === now map to $eq (strict BSON comparison) instead of JavaScript type-coercing ==, so results can differ for mixed types. Migrate by using whitelisted operators and plain field names, or by building a filter yourself. Also, $expr < and > compare by BSON type order: a missing field sorts below numbers, so a < b matches documents without a, and comparisons between different types differ from JavaScript.

- due to [`7da0d7f`](https://github.com/MongoCamp/mongodb-driver/commit/7da0d7f0cc8dcabf2cfab9fb5be7ba5e87eaabe5) - process documents in batches to avoid oversized $in filters *(commit by [@QuadStingray](https://github.com/QuadStingray))*:

  MongoSyncOperation has a new trailing case class parameter batchSize. This changes the signatures of apply, copy and unapply (binary incompatible) and breaks pattern matches with fixed arity such as case MongoSyncOperation(a, b, c, d). Recompile against the new version and add a fifth wildcard to such patterns; construction with named or default arguments keeps working. batchSize <= 0 is rejected with IllegalArgumentException.

- due to [`a8b8d64`](https://github.com/MongoCamp/mongodb-driver/commit/a8b8d649e8558eb544399097af04f187d3c15cd7) - keep BSON types in updateDocumentValue and make converterPlugin volatile *(commit by [@QuadStingray](https://github.com/QuadStingray))*:

  updateDocumentValue keeps original BSON types (e.g. Int64 is no longer read back as Int32) and throws IllegalArgumentException when a parent key of a nested key exists but is not a document, instead of silently replacing it.

- due to [`50fe926`](https://github.com/MongoCamp/mongodb-driver/commit/50fe9269a49f8525cd9c1bd6eac4787a82c21428) - propagate errors when reading indexes instead of returning an empty list *(commit by [@QuadStingray](https://github.com/QuadStingray))*:

  MongoIndex.convertIndexDocumentsToMongoIndexList, MongoIndex.hasIndexForFieldWithName, and the DAO methods indexList(), indexForName() and hasIndexForField() now throw (e.g. TimeoutException) when the indexes cannot be read, instead of returning an empty list/None/false. The JDBC methods DatabaseMetaData.getPrimaryKeys and getIndexInfo now throw SQLException (with the original exception as cause) in that case instead of returning empty results. Wrap the call in Try if the old fallback is wanted.

- due to [`df4dad4`](https://github.com/MongoCamp/mongodb-driver/commit/df4dad4381655a673fc91c6f2d33e331b259448b) - handle empty collections in columnNames and make JSON import all-or-nothing *(commit by [@QuadStingray](https://github.com/QuadStingray))*:

  importJsonFile used to import the valid lines of a file with malformed lines. It now imports nothing and throws an IllegalArgumentException with the line number (cause: the parse exception). A nonexistent file now throws a FileNotFoundException instead of an IllegalArgumentException from the empty bulk write. Migrate by cleaning the file or by catching the exception.

- due to [`6c817f0`](https://github.com/MongoCamp/mongodb-driver/commit/6c817f057f9dfec707c4bb7b2d8719dbe42e2845) - remove duplicated bulk write, id and limit logic *(commit by [@QuadStingray](https://github.com/QuadStingray))*:

  replaceOne(value), replaceOne(value, options), deleteOne(value) and CrudObserver.deleteValue throw IllegalArgumentException instead of NoSuchElementException for a value without _id. Callers that catch NoSuchElementException must catch IllegalArgumentException instead.

- due to [`b572fd9`](https://github.com/MongoCamp/mongodb-driver/commit/b572fd9d668d6001da6af8e54dd4d24e19b85ba6) - close jar file systems, support http import URLs and avoid deleteOnExit leak *(commit by [@QuadStingray](https://github.com/QuadStingray))*:

  FileUtils.getFile(url) no longer deletes the temp file it returns for non-file: URLs on JVM exit. Callers must delete the returned file themselves when done.

- due to [`486420e`](https://github.com/MongoCamp/mongodb-driver/commit/486420ecef3623f7ba1c7a64bbba1a78a324d7c1) - reject field names starting with $ and catch only non-fatal errors *(commit by [@QuadStingray](https://github.com/QuadStingray))*:

  Field names that are empty or contain an empty segment or a segment starting with '$' (e.g. $where, a.$expr, a..b) now throw IllegalArgumentException. Use plain or dotted field names.

- due to [`d0a1705`](https://github.com/MongoCamp/mongodb-driver/commit/d0a17055d6952f20d4901c7874253c7a1c43082a) - getString throws SQLException for an unknown column *(commit by [@QuadStingray](https://github.com/QuadStingray))*:

  ResultSet.getString(columnLabel) throws SQLException for an unknown column and returns null instead of "" for a field missing in the current row. Check for null instead of the empty string and use existing column names.

- due to [`0dcc44a`](https://github.com/MongoCamp/mongodb-driver/commit/0dcc44ab05e3b48a381306149017cfa4d9d7d29e) - no silent no-ops in MongoPreparedStatement setters and batch *(commit by [@QuadStingray](https://github.com/QuadStingray))*:

  setBlob, setBinaryStream, setAsciiStream, setUnicodeStream, setRef, setRowId, setSQLXML, setArray, addBatch and executeBatch throw SQLFeatureNotSupportedException instead of returning silently. Use setString or setBytes and execute statements one by one.

- due to [`d7618d3`](https://github.com/MongoCamp/mongodb-driver/commit/d7618d387c8ffea079398d93b24c97a2d90f038d) - honour the ESCAPE clause of LIKE *(commit by [@QuadStingray](https://github.com/QuadStingray))*:

  LIKE ... ESCAPE now treats the escape character as such; queries that relied on it being ignored (matching the escape character literally) return different rows. Double the escape character to match it literally.

- due to [`083b51c`](https://github.com/MongoCamp/mongodb-driver/commit/083b51ccd030a46134cc8eed5fbe2458c6b7244a) - keep quotes in bound parameter values and skip backtick identifiers *(commit by [@QuadStingray](https://github.com/QuadStingray))*:

  CallableStatement.getString(index) returns bound values with their quotes (O'Neil instead of ONeil), and a ? inside a backtick quoted identifier is no longer a placeholder, so the parameter indexes after it shift by one. Adjust code that relied on the old string or numbered a parameter for such a ?.

- due to [`3d2b6f1`](https://github.com/MongoCamp/mongodb-driver/commit/3d2b6f1ae20b52557440a38267165c697588e7f4) - wrap DatabaseMetaData server failures in SQLException *(commit by [@QuadStingray](https://github.com/QuadStingray))*:

  DatabaseMetaData.getTables, getColumns, getSchemas, getPrimaryKeys and getIndexInfo throw SQLException instead of the underlying MongoDB driver exception. Catch SQLException (the cause holds the original exception).

- due to [`da2e305`](https://github.com/MongoCamp/mongodb-driver/commit/da2e30567ceb4d6cec8301f78757e36b1310e177) - DatabaseMetaData.getURL returns the connection URL without credentials *(commit by [@QuadStingray](https://github.com/QuadStingray))*:

  DatabaseMetaData.getURL returns the original URL including its options (for example mongodb+srv://host/db?appName=x) instead of a rebuilt mongodb://host:port/db, but without user info (user name and password) and without credential bearing options (authMechanismProperties and options whose name contains password, secret or token). Do not parse the old format and read such values from your own configuration.

- due to [`9d51f01`](https://github.com/MongoCamp/mongodb-driver/commit/9d51f01740c66897a34239a27d0bc3a8f8a7a2e4) - label based ResultSet getters throw for an unknown column *(commit by [@QuadStingray](https://github.com/QuadStingray))*:

  ResultSet.getBoolean/getByte/getShort/getInt/getLong/getFloat/getDouble/getBigDecimal/getBytes/getObject/getTimestamp/getDate/getTime(columnLabel) throw SQLException for a column that is not part of the result instead of returning 0, false or null. Use existing column names.

- due to [`0e0fd2f`](https://github.com/MongoCamp/mongodb-driver/commit/0e0fd2f64e4713450e28315299ca420733ded300) - reject invalid LIKE ESCAPE sequences and accept a quote as escape *(commit by [@QuadStingray](https://github.com/QuadStingray))*:

  LIKE ... ESCAPE throws for an escape character that is followed by anything other than %, _ or the escape character, or that ends the pattern. Double the escape character to match it literally.

- due to [`44dcc8d`](https://github.com/MongoCamp/mongodb-driver/commit/44dcc8df43e4fe6158af004bfc8486df2f67d609) - with* methods keep the settings of earlier calls *(commit by [@QuadStingray](https://github.com/QuadStingray))*:

  Calling several GridFSDAO.with* methods now combines their settings instead of keeping only the last one.

- due to [`b8b9158`](https://github.com/MongoCamp/mongodb-driver/commit/b8b9158331af9ce09b3c17ebc057bd992135d748) - resolve the bucket from the provider on every use *(commit by [@QuadStingray](https://github.com/QuadStingray))*:

  The protected member GridFSDAO.bucket is now a def instead of a var, subclasses can no longer assign it.

- due to [`151d83a`](https://github.com/MongoCamp/mongodb-driver/commit/151d83aa361ed279bac6a507afed8c5fad499d3e) - cancel a download that ran into the timeout *(commit by [@QuadStingray](https://github.com/QuadStingray))*:

  After a TimeoutException from downloadFileResult or downloadStreamResult the OutputStream or file is closed and no longer receives data, it holds an incomplete download.

- due to [`3e01b24`](https://github.com/MongoCamp/mongodb-driver/commit/3e01b248fa6c9d07caf1f80d82af342708ca0d33) - cancel a download without racing a running write *(commit by [@QuadStingray](https://github.com/QuadStingray))*:

  An interrupted downloadFileResult/downloadStreamResult cancels the download and closes the OutputStream or file, which then holds an incomplete download.

- due to [`45e4084`](https://github.com/MongoCamp/mongodb-driver/commit/45e40843bdbdd99a65a594e3a832a1cfda242002) - GridFSDAO and GridFSStreamObservable cleanups *(commit by [@QuadStingray](https://github.com/QuadStingray))*:

  GridFSStreamObservable.subscribe no longer rethrows an exception thrown by the subscriber's onSubscribe, it logs the exception and cancels the subscription. Callers that wrapped subscribe in try/catch no longer see the failure.

- due to [`f3851ee`](https://github.com/MongoCamp/mongodb-driver/commit/f3851ee49b5534b44f4ea2c19fe1691772b45a25) - keep the stored class name when reading exceptions from the sync log *(commit by [@QuadStingray](https://github.com/QuadStingray))*:

  getMessage of an exception read from the sync log is null instead of "" when no message was stored, and the exception is a StoredSyncException (a MongoSyncException) instead of a plain Exception for the Exception decoder. Null-check the message.

- due to [`c79b77d`](https://github.com/MongoCamp/mongodb-driver/commit/c79b77dab8e729befdd34c501a92737d103a2e73) - reject unsupported query types and convert boosted queries *(commit by [@QuadStingray](https://github.com/QuadStingray))*:

  LuceneQueryConverter.toDocument throws IllegalArgumentException for unsupported query types (e.g. fuzzy name:x~ and regexp name:/x/) instead of returning a filter that matches all documents. Boosted queries now filter like the wrapped query. Remove such terms from the query or handle the exception.

- due to [`dcc6bac`](https://github.com/MongoCamp/mongodb-driver/commit/dcc6bac72608afbed7b5debc1f4e6a2914d155e8) - a negated match all query matches nothing *(commit by [@QuadStingray](https://github.com/QuadStingray))*:

  Lucene queries with a negated match all clause (-*:*) no longer match all documents but none.

- due to [`a9fa352`](https://github.com/MongoCamp/mongodb-driver/commit/a9fa352131b947421d66d82a2406c0c1c5550503) - ResultSet.findColumn throws SQLException for an unknown column *(commit by [@QuadStingray](https://github.com/QuadStingray))*:

  ResultSet.findColumn no longer returns 0 for an unknown column label, it throws a SQLException. Callers that tested for 0 must catch the SQLException instead.

- due to [`beb61ec`](https://github.com/MongoCamp/mongodb-driver/commit/beb61ec1b939e18ded45568ca64e03286590795e) - text readers of ResultSet check the column label and read the value *(commit by [@QuadStingray](https://github.com/QuadStingray))*:

  ResultSet.getCharacterStream and getAsciiStream no longer return null but a stream with the value (null only for a null value) and throw a SQLException for an unknown label; getNString and getClob no longer throw SQLFeatureNotSupportedException. Callers that relied on the null or the exception must adapt.

- due to [`d899056`](https://github.com/MongoCamp/mongodb-driver/commit/d899056861c27185a980137cfdf0674037499dfc) - reject statements after Connection.close() *(commit by [@QuadStingray](https://github.com/QuadStingray))*:

  createStatement() and prepareStatement(sql) on a closed connection throw SQLException at creation (3.3.7 failed only at execution), and executing a statement of a closed connection throws SQLException instead of the IllegalStateException of the closed MongoDB client.

- due to [`40b7cfe`](https://github.com/MongoCamp/mongodb-driver/commit/40b7cfe157c966e2f4df0d6cb62d6340f6585d6a) - close metadata, result sets and statements together with the connection *(commit by [@QuadStingray](https://github.com/QuadStingray))*:

  getMetaData() on a closed connection throws SQLException instead of returning metadata; Statement.isClosed() and ResultSet.isClosed() return true once the connection is closed; DatabaseMetaData methods and ResultSet.insertRow/updateRow/deleteRow/refreshRow of a closed connection throw SQLException instead of the IllegalStateException of the closed MongoDB client (3.3.7).

- due to [`7db9af9`](https://github.com/MongoCamp/mongodb-driver/commit/7db9af93ef62e7d133a7ae42eecc2a02c84ba43b) - isValid returns false on a closed connection *(commit by [@QuadStingray](https://github.com/QuadStingray))*:

  Connection.isValid() on a closed connection returns false instead of throwing SQLException (3.3.7 threw), as the JDBC specification requires.

- due to [`724d067`](https://github.com/MongoCamp/mongodb-driver/commit/724d06731545993f8f4bd6786829cdf4fe4f4e41) - keep _id in results for SELECT * and table.* *(commit by [@QuadStingray](https://github.com/QuadStingray))*:

  SELECT * results now contain the _id column (3.3.7 dropped it unless the SQL text contained _id). Code that relies on the column count or position of SELECT * results must be adjusted.

- due to [`30a72c4`](https://github.com/MongoCamp/mongodb-driver/commit/30a72c479460eba8228222635c3b927ce9028088) - check the column label in all ResultSet getters *(commit by [@QuadStingray](https://github.com/QuadStingray))*:

  a label that is not a column of the result now throws a SQLException from every label getter (3.3.7 returned null, 0 or false for some); getBigDecimal returns null instead of 0 for a missing value, and wasNull() can return true. Check the labels and use wasNull() where null and 0 must be told apart.

- due to [`d01d856`](https://github.com/MongoCamp/mongodb-driver/commit/d01d85637ac4ef9940f73f78dee72e81dbdc5910) - bind java.util.Collection and arrays like Scala Iterables in setObject *(commit by [@QuadStingray](https://github.com/QuadStingray))*:

  setObject with a top-level java.util.Collection or an array (not Array[Byte]) binds a JSON array such as ["a","b"] instead of the unquoted toString of 3.3.7 (for example [a, b] or [Ljava.lang.String;@1b2c), and rejects string elements with a double quote with a SQLException. Code that relied on the toString text must pass a String.

- due to [`1bc8ef7`](https://github.com/MongoCamp/mongodb-driver/commit/1bc8ef73cfc3dc72efa7a41d205f5097cd57ca69) - treat DatabaseMetaData patterns as JDBC SQL patterns and accept null *(commit by [@QuadStingray](https://github.com/QuadStingray))*:

  the pattern arguments of DatabaseMetaData were regular expressions in 3.3.7 (unanchored, with only % replaced); they are JDBC search patterns now, so regex syntax such as "mongocamp-unit-test$" or "db.*" no longer matches, and a partial name no longer matches without %. getIndexInfo and getPrimaryKeys compare names for equality instead of by regex.

- due to [`9d1540d`](https://github.com/MongoCamp/mongodb-driver/commit/9d1540db015bf1b7d1d8de2f0a405e637893dca3) - render nested Java collections, maps and arrays in setObject like Scala values *(commit by [@QuadStingray](https://github.com/QuadStingray))*:

  setObject renders Java collections, maps and arrays nested inside a Scala Iterable like the equivalent Scala values instead of their quoted toString (3.3.7), and binds a top-level java.util.Map as JSON instead of its unquoted toString (3.3.7; maps are JSON objects, see the setObject map change). Code that relied on the toString text must pass a String.

- due to [`34679cf`](https://github.com/MongoCamp/mongodb-driver/commit/34679cfc4ec45f3cbdebdb72e0fb5c23a1e8a47e) - bind maps in setObject as JSON objects and reject cyclic, too deep or ambiguous values *(commit by [@QuadStingray](https://github.com/QuadStingray))*:

  setObject binds maps (Java and Scala, also mutable) as JSON objects: 3.3.7 bound a Scala Map as an array of {"_1","_2"} pairs and a java.util.Map as its unquoted toString. A value that contains itself, a value nested deeper than 100 levels and a map (Java or Scala) whose keys render to the same text (Map(1 -> "a", "1" -> "b")) throw SQLException. Code that relied on the pair array or the toString text must pass a List of tuples or a String.

- due to [`8eca958`](https://github.com/MongoCamp/mongodb-driver/commit/8eca958c68c804691a0d0b21d7468d99f30acf26) - expand table.* to its own fields, apply aliases next to * and match column count and labels *(commit by [@QuadStingray](https://github.com/QuadStingray))*:

  SELECT t.* returns the fields of table t, _id included, also in a join (3.3.7 had no .* handling: the row contained none of the table's fields and the column p.* was NULL); an unknown qualifier (x.*) throws SQLException. Aliases next to a bare * are applied (3.3.7 ignored them). A qualified column is labelled with the plain column name: SELECT p.name returns the column name (3.3.7: label p.name with value NULL). ResultSetMetaData.getColumnCount equals the number of labels (3.3.7: the number of distinct keys over all rows, for example 2 for SELECT p.name FROM people p), every index has a label, name and type, an index out of range throws SQLException (3.3.7: IndexOutOfBoundsException) and getColumnType of a column absent in all rows is NULL (3.3.7: NoSuchElementException). Read the columns by the new labels.

- due to [`2cfae09`](https://github.com/MongoCamp/mongodb-driver/commit/2cfae09cadbe3d1a7b3dd3d1ea9835ff28b47137) - build select lists with * in select order, reject ambiguous labels and read qualified and nested columns *(commit by [@QuadStingray](https://github.com/QuadStingray))*:

  SELECT * expands every table of the FROM clause in order, a later table wins when names clash, and the nested alias documents of an aliased join (p, o) are no longer columns (3.3.7 kept them). The select list is evaluated in order, a later item wins, and an alias that collides with an expanded field replaces it (one column at the position of the star). Two columns with the same label (SELECT p.name, o.name) throw SQLException "ambiguous column, use an alias" (3.3.7 returned one value); p.name, name and p.name, p.name are one column. Expressions and dotted columns without alias next to * are rejected with SQLException (MongoSqlQueryHolder: IllegalArgumentException).

- due to [`68191c0`](https://github.com/MongoCamp/mongodb-driver/commit/68191c0537b6cabfa291f6b3c7bf7ca1e7d44e07) - read unqualified columns from the merged row, reject the table name after an alias and keep nested label values out of written rows *(commit by [@QuadStingray](https://github.com/QuadStingray))*:

  a table name used as qualifier in the select list after the table got an alias (SELECT people.name FROM people p) throws SQLException "unknown table or alias" (MongoSqlQueryHolder: IllegalArgumentException); 3.3.7 returned NULL. Use the alias.

- due to [`80131f2`](https://github.com/MongoCamp/mongodb-driver/commit/80131f2ee712fdd78b501c54e7769687b07c4b7e) - resolve column names with one rule in every clause *(commit by [@QuadStingray](https://github.com/QuadStingray))*:

  a table name used as qualifier after the table got an alias (FROM people p ... people.age, JOIN orders o ... orders.total) is rejected with "unknown table or alias" in the select list, WHERE, GROUP BY, HAVING and ORDER BY, also for joined tables (3.3.7 returned NULL or no rows; in ON the generic join error of 3.3.7 stays). Use the alias. On an unaliased table a dotted name whose first part is the table name is read as a column of that table (FROM people ... people.x reads x; 3.3.7 read the nested field people.x); use another path or an alias.

- due to [`dcb19ab`](https://github.com/MongoCamp/mongodb-driver/commit/dcb19ab47eaa358d6a36d1062f7c1edf0c182a39) - resolve DISTINCT, comma joins and aggregates with the column rule, ORDER BY and HAVING by select alias *(commit by [@QuadStingray](https://github.com/QuadStingray))*:

  with GROUP BY, DISTINCT or an aggregate function every selected column must be a GROUP BY column or inside an aggregate function, as in standard SQL: SELECT name, max(age) FROM people is rejected (3.3.7 returned the value of the first document), * cannot be combined with GROUP BY, DISTINCT or aggregates, and a literal or other non-function expression next to an aggregate or GROUP BY (SELECT 1, count(*)) is rejected too (3.3.7 returned NULL for it). ORDER BY a name that is a select alias sorts by the aliased item: SELECT name AS age ... ORDER BY age sorts by name (3.3.7 sorted by the source column age); qualify the column to sort by the source. A table name after its alias in a comma join condition is rejected like in the other clauses.

- due to [`e640155`](https://github.com/MongoCamp/mongodb-driver/commit/e640155db2fdc41c3a9379a88c5d350a907c24cf) - honour DISTINCT in aggregates and compute aggregates of HAVING and ORDER BY *(commit by [@QuadStingray](https://github.com/QuadStingray))*:

  count(DISTINCT x), sum(DISTINCT x) and avg(DISTINCT x)  
  return the values over the distinct non-NULL values, and count(x) no longer  
  counts rows where x is NULL or missing. An aggregate with a non-column  
  argument throws IllegalArgumentException.

- due to [`a4340e7`](https://github.com/MongoCamp/mongodb-driver/commit/a4340e708581360c00b7f731cef8bf30ec09a4c2) - return no row for an empty grouped result and count 0 for an empty aggregate *(commit by [@QuadStingray](https://github.com/QuadStingray))*:

  an empty GROUP BY or DISTINCT result with an aggregate has  
  no row (3.3.7: one row of NULL values), and count over no rows is 0 instead  
  of NULL.

- due to [`dd7e8ab`](https://github.com/MongoCamp/mongodb-driver/commit/dd7e8ab77abd9cccdaf00bfdd5cb34deb1d8e1ed) - report the MongoDB server version from getDatabaseMajorVersion and getDatabaseMinorVersion *(commit by [@QuadStingray](https://github.com/QuadStingray))*:

  getDatabaseMajorVersion and getDatabaseMinorVersion return  
  the server version (for example 8 and 2) instead of the library version,  
  and contact the server.

- due to [`43a7b1f`](https://github.com/MongoCamp/mongodb-driver/commit/43a7b1ff7371153f0df51a6cd0d380da4277db44) - return no row for HAVING without GROUP BY and reject non-aggregate functions after grouping *(commit by [@QuadStingray](https://github.com/QuadStingray))*:

  SELECT count(*) FROM t HAVING count(*) > n returns no row when the condition is false (3.3.7: one row with NULL). A non-aggregate function throws an IllegalArgumentException in ORDER BY of a query with GROUP BY or DISTINCT (3.3.7: silently unsorted) and in HAVING of every query with GROUP BY, DISTINCT or aggregate functions. The ORDER BY of an aggregate query without GROUP BY and DISTINCT is ignored as in 3.3.7.

- due to [`a015090`](https://github.com/MongoCamp/mongodb-driver/commit/a015090cd73068114cd542ad44e9faea86ba79c8) - reject unresolvable ORDER BY and HAVING expressions in grouped queries, evaluate HAVING over an empty aggregate *(commit by [@QuadStingray](https://github.com/QuadStingray))*:

  ORDER BY and HAVING expressions such as `ORDER BY sum(age) + 1` or `ORDER BY CASE ...` in a grouped query are rejected  
  (IllegalArgumentException from MongoSqlQueryHolder, SQLException through JDBC); 3.3.7 returned the rows unsorted.

- due to [`789ea62`](https://github.com/MongoCamp/mongodb-driver/commit/789ea6292abe28002a32bdee0ccf10cb8cb112c9) - reject plain columns that are no group key in ORDER BY and HAVING of grouped queries *(commit by [@QuadStingray](https://github.com/QuadStingray))*:

  with GROUP BY, a plain column in ORDER BY that is neither a GROUP BY key nor a select alias throws an  
  IllegalArgumentException (JDBC: SQLException with that cause), e.g. GROUP BY age ORDER BY name; 3.3.7 returned the rows  
  unsorted. In HAVING such a column is rejected in every query with GROUP BY, DISTINCT or aggregate functions  
  (GROUP BY age HAVING name = 'x', SELECT count(*) FROM people HAVING name = 'x'); 3.3.7 matched a missing field and  
  usually returned no rows. The ORDER BY of an aggregate query without GROUP BY and DISTINCT (at most one row) is ignored as  
  in 3.3.7, whatever it contains (SELECT count(*) FROM people ORDER BY id, ORDER BY 1, ORDER BY lower(name)): the ORDER BY  
  rejections of plain columns, expressions and non-aggregate functions apply only with GROUP BY or DISTINCT; HAVING is  
  validated in every case.

- due to [`57e3021`](https://github.com/MongoCamp/mongodb-driver/commit/57e3021279c63564e485bb6d50a092a6a16d1399) - list the columns of SELECT * in document order *(commit by [@QuadStingray](https://github.com/QuadStingray))*:

  the column order of SELECT * and of * / t.* expansions in JDBC result sets is the field order  
  of the documents (first appearance across the rows). 3.3.7 used the hash order of a set for more than four  
  fields, so code that read columns by index may see other columns.

- due to [`a844b92`](https://github.com/MongoCamp/mongodb-driver/commit/a844b92537b32324146d8671bf6178d5e535adbe) - list the columns of the DatabaseMetaData result sets in JDBC order *(commit by [@QuadStingray](https://github.com/QuadStingray))*:

  the column order of getColumns, getPrimaryKeys, getTypeInfo and getIndexInfo changes (3.3.7 used hash order). Code that reads by index must be adjusted.

- due to [`85fbbeb`](https://github.com/MongoCamp/mongodb-driver/commit/85fbbeb02d2f6e313387b4d2e4afa3d8b07a9df3) - return an integer PRECISION from getTypeInfo and number ORDINAL_POSITION from 1 *(commit by [@QuadStingray](https://github.com/QuadStingray))*:

  getTypeInfo returns PRECISION as an integer (3.3.7: string)  
  and ORDINAL_POSITION of getColumns and getIndexInfo starts at 1 (3.3.7: 0).

- due to [`096a051`](https://github.com/MongoCamp/mongodb-driver/commit/096a05192554d437bf14eb57f7c11fd1cabfbd3c) - return the JDBC types from getIndexInfo and number KEY_SEQ of getPrimaryKeys from 1 *(commit by [@QuadStingray](https://github.com/QuadStingray))*:

  getIndexInfo returns NON_UNIQUE as boolean, CARDINALITY and  
  PAGES as long and TYPE as tableIndexOther (3.3.7: "YES"/"NO", "0", 0);  
  getPrimaryKeys returns KEY_SEQ starting at 1 (3.3.7: 0).

- due to [`fd68cc6`](https://github.com/MongoCamp/mongodb-driver/commit/fd68cc601d45159b0463741c2b194835ef948e14) - make the DatabaseMetaData index, key, table and column results follow the JDBC javadoc *(commit by [@QuadStingray](https://github.com/QuadStingray))*:

  compared with 3.3.7 (in addition to the earlier changes of this release):  
  - getColumns: ORDINAL_POSITION starts at 1 per table and is the position of the field in the table, independent of the column pattern (3.3.7: one counter over all tables, only matching fields counted).  
  - getPrimaryKeys: exactly one row per table, COLUMN_NAME "_id", KEY_SEQ 1, PK_NAME "_id_" (3.3.7: one row per unique index with its first field).  
  - getIndexInfo: unique=true returns only unique indexes (3.3.7: all); ASC_OR_DESC is A, D or null for text, hashed and geospatial indexes (3.3.7: always A); INDEX_QUALIFIER is the catalog (3.3.7: the database name); FILTER_CONDITION is null or the partialFilterExpression as JSON (3.3.7: empty string); TYPE is tableIndexHashed for hashed indexes (3.3.7: tableIndexOther); rows are sorted by NON_UNIQUE, TYPE, INDEX_NAME, ORDINAL_POSITION; the columns of a compound index keep the index key order for more than four fields.  
  - getIndexInfo: getString("NON_UNIQUE") returns "true"/"false" instead of "YES"/"NO".  
  - getTableTypes returns TABLE and VIEW (3.3.7: COLLECTION); views are reported with TABLE_TYPE, REMARKS and TYPE_NAME VIEW; getTables honours types: null or empty returns all, TABLE or COLLECTION selects collections and VIEW selects views, case-insensitive (3.3.7: ignored).  
  - system.* namespaces are no longer listed by getTables, getColumns and getIndexInfo; views, time-series collections and system.* namespaces have no getPrimaryKeys row.  
  - getColumnPrivileges, getTablePrivileges, getBestRowIdentifier, getVersionColumns, getImportedKeys, getExportedKeys and getCrossReference return an empty ResultSet (3.3.7: null); all empty results carry their javadoc columns, so getMetaData() works (3.3.7: SQLException "No data in ResultSet").

- due to [`5d1dfa2`](https://github.com/MongoCamp/mongodb-driver/commit/5d1dfa251cbce54a919cd625ffc32a65a39707d5) - read Int64 and Decimal128 columns exactly in getLong and getBigDecimal *(commit by [@QuadStingray](https://github.com/QuadStingray))*:

  getLong, getInt and getBigDecimal no longer round through double: values above 2^53 are exact, getInt(columnIndex) saturates like getInt(columnLabel) instead of wrapping. getBigDecimal reads numeric strings exactly with their scale and throws SQLException for NaN and Infinity; Decimal128 NaN, Infinity and negative zero read like a double in getDouble, getLong and getInt.

- due to [`bc12197`](https://github.com/MongoCamp/mongodb-driver/commit/bc121977e99dfc7e48de1bfb63ddacba9f4dd5d3) - stream result sets when a fetch size is set *(commit by [@QuadStingray](https://github.com/QuadStingray))*:

  setFetchSize(n > 0) now reads the result lazily with a server cursor (batch size n) instead of loading it completely; the metadata of SELECT * is built from the first batch, later errors surface from next(), an unclosed result set keeps the cursor open until the statement or connection is closed, and ResultSet.getFetchSize returns the fetch size.

- due to [`92f271f`](https://github.com/MongoCamp/mongodb-driver/commit/92f271f51ff1558c6b6b84ef9cb306d2dbf434a6) - support addBatch and executeBatch, inserts are sent as one insertMany *(commit by [@QuadStingray](https://github.com/QuadStingray))*:

  addBatch and executeBatch execute the batch. In 3.3.7 addBatch was ignored and executeBatch returned null; this replaces the earlier statement of this release that both throw SQLFeatureNotSupportedException.

- due to [`fa7085a`](https://github.com/MongoCamp/mongodb-driver/commit/fa7085a9ee1c360f22845f9ea883c5c96f0fdb03) - give every schema analysis its own field buffer *(commit by [@QuadStingray](https://github.com/QuadStingray))*:

  a reused SchemaExplorer returns only the fields of the analysed collection and no longer changes earlier results; getColumns over several tables no longer adds the columns of earlier tables to later ones. 3.3.7 accumulated the fields of all analyses of an instance.

- due to [`e45886c`](https://github.com/MongoCamp/mongodb-driver/commit/e45886c5b27399362b471bce99f095a268cce057) - compute percentageOfAnalysed without integer division *(commit by [@QuadStingray](https://github.com/QuadStingray))*:

  SchemaAnalysis.percentageOfAnalysed is the real fraction of analysed documents (sample / count); for sampled analyses it was always 0.

- due to [`7bab781`](https://github.com/MongoCamp/mongodb-driver/commit/7bab781fc0cee78968e67f8fa6ccd37f253c769c) - getColumns analyses a sample of each collection *(commit by [@QuadStingray](https://github.com/QuadStingray))*:

  getColumns derives the columns from a random sample of 1000 documents per collection (property dev.mongocamp.mongodb.jdbc.schemaSampleSize, 0 analyses every document as before); rarely used fields of larger collections may be missing, and for collections larger than the sample the columns, their types and ORDINAL_POSITION may differ from call to call.

- due to [`febb2e7`](https://github.com/MongoCamp/mongodb-driver/commit/febb2e78f9acac831e08e74c845428c2b5d5aaae) - convert objects and maps to one BsonDocument and cache the reflected fields *(commit by [@QuadStingray](https://github.com/QuadStingray))*:

  documents created from case classes and other objects list their fields in the order the JVM reports the declared fields (declaration order on HotSpot/OpenJDK) instead of the former arbitrary hash order. customClassList is read once per plugin instance and the result is cached per class; a plugin whose list changes must be replaced via BsonConverter.converterPlugin. A plugin whose customClassList contains scala.collection.Map no longer receives reflected objects as member maps.

- due to [`a1092fe`](https://github.com/MongoCamp/mongodb-driver/commit/a1092fe2ec367bf9cf482e51b02d13199e1eef89) - decode documents through a direct BSON to JSON conversion and keep field order *(commit by [@QuadStingray](https://github.com/QuadStingray))*:

  encodeAnyToJson (and with it toJson of Any and Map[String, Any] values, AnyCodec, MapStringAnyCodec and the parameters of MongoPreparedStatement) lists the keys of case classes in declaration order and the keys of maps in the iteration order of the map instead of the former hash order. The JSON content is the same, but code that compares such JSON strings has to be adjusted. toJson[A](a) of a typed case class already used declaration order in 3.3.7, and toJson(document) still has no defined key order. For a failed typed read the error message can name a different map key than before.

- due to [`211012a`](https://github.com/MongoCamp/mongodb-driver/commit/211012adeae98879f3e6d24b00bcafaafe9a5ec9) - stamp completed batches only on failure and re-read only conflicting documents for _id *(commit by [@QuadStingray](https://github.com/QuadStingray))*:

  With _id as id column, MongoSyncOperation writes documents as loaded instead of reading each one again per batch (SourceToTarget, TargetToSource, and in the first TwoWay pass documents that exist only on the left side). A document deleted on the left side after the load is now still written to the other side and counted in MongoSyncResult.synced (3.3.7 skipped it); it stays there, and with TwoWay the next run copies it back. A document changed on the left side after the load is transferred by the next run. A custom idColumnName and the second TwoWay pass still read every document again.

- due to [`1a2e098`](https://github.com/MongoCamp/mongodb-driver/commit/1a2e0982df9cf91b107f330314e14d9e29054fc1) - read upload streams on a dedicated I/O thread *(commit by [@QuadStingray](https://github.com/QuadStingray))*:

  GridFSStreamObservable now reads the InputStream and signals the subscriber on a thread of a shared I/O pool (mongocamp-gridfs-io-N) instead of the thread that calls request(n). request(n) only records the demand and returns. onNext, onComplete and onError no longer run on the calling thread, none of them starts before onSubscribe has returned, and isPublishing and the closing of the stream change asynchronously after request. onError still runs on the calling thread for the second subscriber of the eager variant (synchronously in subscribe) and for a rejected execution (on the thread of request or subscribe, after onSubscribe has returned). A fatal error thrown by onNext or onComplete no longer reaches the caller of request but the uncaught exception handler of the pool thread (the stream is closed, no onError follows). Thread locals, MDC and the context class loader are not transferred to the pool thread.

- due to [`6652ca6`](https://github.com/MongoCamp/mongodb-driver/commit/6652ca61635a9323b8a281727a9af9a019cdfcac) - write downloads on a dedicated I/O thread with one chunk in flight *(commit by [@QuadStingray](https://github.com/QuadStingray))*:

  the OutputStream of downloadFileResult, downloadStreamResult and download(...) is written on a thread of the shared I/O pool instead of the driver callback thread, with one chunk in flight instead of Long.MaxValue demand; onNext returns before the write, resultLength lags behind, done ends only after the stream is closed; a chunk beyond the requested demand (also onNext without onSubscribe) fails the download with IllegalStateException, onNext(null)/onError(null) throw NullPointerException; a fatal error fails done boxed in an ExecutionException and is rethrown to the uncaught exception handler of the pool thread (write) or to the caller of the callback (copy in onNext, close in onComplete).

- due to [`9a87c42`](https://github.com/MongoCamp/mongodb-driver/commit/9a87c42fdab159c4c885c52e4a78c37f4bf95074) - cache the MongoCollection of a DAO and bound the DAO cache *(commit by [@QuadStingray](https://github.com/QuadStingray))*:

  the DAO cache of DatabaseProvider is bounded: dao(name) eq dao(name) no longer holds after an eviction or with dev.mongocamp.mongodb.dao.cacheSize <= 0, and cachedCollectionNames() returns only the names currently cached instead of every DAO ever created.

- due to [`1800618`](https://github.com/MongoCamp/mongodb-driver/commit/18006183838a267681eed22ec0939edb2f84e844) - import JSON files in validated batches *(commit by [@QuadStingray](https://github.com/QuadStingray))*:

  the observable returned by importJsonFile can be subscribed  
  only once (a second subscription fails with IllegalStateException); call  
  importJsonFile again to retry. An error in batch k leaves the batches before  
  k written (before: one non-atomic bulkWrite). The observer is signalled on a  
  thread of the shared I/O pool of the library.  
  Release-Note: importJsonFile validates the file up front and writes it in  
  configurable batches (dev.mongocamp.mongodb.import.batchSize); the returned  
  observable is single-use, see the migration guide.

- due to [`b7e2f3a`](https://github.com/MongoCamp/mongodb-driver/commit/b7e2f3a082d682b60fe815dc754b2ce680e20216) - skip lazy vals and compiler-generated fields when converting objects *(commit by [@QuadStingray](https://github.com/QuadStingray))*:

  documents created from objects with lazy vals, Java static  
  fields or inner classes have a different field set. 3.3.7 stored the 2.13 lazy  
  val backing field and bitmap$0, Java static fields and the outer instance. A  
  case class with only lazy vals now converts to its name. Equality filters on  
  embedded documents built from such objects no longer match old documents, and  
  ClassUtil.membersToMap returns the filtered fields.  
  Release-Note: Converting objects with lazy vals no longer fails on Scala 3 and  
  no longer stores lazy val helpers, Java static fields or the outer reference.

- due to [`1f5fe4f`](https://github.com/MongoCamp/mongodb-driver/commit/1f5fe4fe9e1ae5dee29596d342ac08c54a5a89a3) - encode a Document as a JSON object and convert documents in nested arrays *(commit by [@QuadStingray](https://github.com/QuadStingray))*:

  a Document encoded by encodeAnyToJson (as an Any or  
  Map[String, Any] value, in case classes inside such values, or inside an array  
  of an array of a document) is a JSON object in document key order instead of  
  {"underlying": "..."}. Code that parsed the old format has to be adjusted. A  
  Decimal128 NaN or infinity is a JSON string in typed reads and toJson.  
  Release-Note: Documents inside nested arrays and Document values are converted  
  to JSON objects, so typed reads of List[List[Inner]] work.

- due to [`289574e`](https://github.com/MongoCamp/mongodb-driver/commit/289574ec8354a9e11cc24bb1b753aea2c74be16c) - encode raw BSON values and java collections as JSON instead of their toString *(commit by [@QuadStingray](https://github.com/QuadStingray))*:

  encodeAnyToJson (and with it toJson of Any and Map[String, Any], AnyCodec, MapStringAnyCodec and the org.bson.Document codec and format) writes raw BSON values, Decimal128, java.util.Map, java.util.Collection and arrays as JSON objects, arrays, numbers, strings, booleans or null; up to 3.3.7 they were the toString text, and the mutable Document was {"underlying": "<toString>"}. The org.bson.Document codec writes the plain values instead of {"value": {"value": ...}} and keeps the key order. Keys of a java.util.Map that are equal after String.valueOf are merged (the last one wins); a self-containing java container throws an IllegalArgumentException.

- due to [`d5ffe63`](https://github.com/MongoCamp/mongodb-driver/commit/d5ffe63cb3f51ef40c9807334f4730e007173cec) - bind a Document parameter as a JSON object *(commit by [@QuadStingray](https://github.com/QuadStingray))*:

  MongoPreparedStatement.setObject with an org.mongodb.scala.Document (immutable or mutable) renders the document as a JSON object, exactly like the equivalent Map (ObjectId and dates inside become strings, keys in document order). Up to 3.3.7 it was rendered as an array of {"_1":..,"_2":..} pairs.

- due to [`09ca1e2`](https://github.com/MongoCamp/mongodb-driver/commit/09ca1e236d0407d6ffb3ec048522cfcf3c4ba8bf) - bind object and array parameters as embedded documents and arrays *(commit by [@QuadStingray](https://github.com/QuadStingray))*:

  a List, Set or array parameter of a prepared statement is stored and compared as a BSON array (3.3.7 stored the text of the array literal as a string, e.g. "[1, 2, 3]"); a Map, java.util.Map or Document parameter is stored as an embedded document and compared with exact equality ($eq, the key order counts), where 3.3.7 failed. setObject throws a SQLException for a key that starts with $ or contains a dot at any level (also inside an Option or a case class). Values are converted through JSON: ObjectId and dates become strings, binary data becomes an array of numbers, integral numbers become Int32 or Int64 by size, decimals Double or Decimal128; use the DAO for exact BSON types. A double quote inside such a value is stored unchanged. A Number that is not Byte, Short, Integer, Long, Float, Double, BigDecimal, BigInteger, BigInt, AtomicInteger, AtomicLong or Decimal128 (e.g. LongAdder or an own Number class) is bound as a quoted string instead of its raw toString. The named placeholder :mongocamp_p<n> is reserved.

- due to [`e730f5b`](https://github.com/MongoCamp/mongodb-driver/commit/e730f5b31c74e79ff3c92adf3e2e83f09020f293) - keep the sign of negative numbers *(commit by [@QuadStingray](https://github.com/QuadStingray))*:

  a negative number in SQL keeps its sign: WHERE i = -1, SET i = -7, VALUES (-5) and setInt(1, -5), setDouble, setBigDecimal and setObject with a negative number store and compare the negative value. Up to 3.3.7 they used the positive value (-5 became 5).

- due to [`89ffef3`](https://github.com/MongoCamp/mongodb-driver/commit/89ffef36ac8504637ed5612cb95e4b17f5fa7073) - keep the column order of an INSERT in the stored document *(commit by [@QuadStingray](https://github.com/QuadStingray))*:

  an INSERT stores the fields in the order of the column list (_id always first). 3.3.7 stored the same values in hash order. The order is visible in the stored BSON, in the JSON output, in the column indexes of SELECT * through JDBC and where the whole document is compared as a value.

- due to [`017c61e`](https://github.com/MongoCamp/mongodb-driver/commit/017c61e9135ef2fb746604b6797aad487af5bc44) - validate INSERT and UPDATE values and concatenate literals and columns *(commit by [@QuadStingray](https://github.com/QuadStingray))*:

  || and CONCAT(...) in a stored value are evaluated. 3.3.7 stored the document {"$concat": [...]}. Document, array, date and unbound parameters, CONCAT() without argument and a sign before a non-number are rejected; INSERT rejects columns. An UPDATE that concatenates a column needs MongoDB 4.2; a missing or null field makes the result null, an array or document field fails on the server.

- due to [`9b5b0d7`](https://github.com/MongoCamp/mongodb-driver/commit/9b5b0d7d0b47c1ddeac3cbd4686aaf5efd875a81) - evaluate CONCAT of literals in WHERE *(commit by [@QuadStingray](https://github.com/QuadStingray))*:

  WHERE name = 'a' || 'b' now matches ab (UPDATE and DELETE now change documents that 3.3.7 left untouched). A column, an unbound ?, a document or array parameter, a date or time value, a sign in front of anything but a number, a concatenation that evaluates to NULL and a concatenation on the left side of a comparison are rejected with an SQLException instead of silently matching nothing. Scalar JDBC parameters (setString, setInt, ...) are literals and keep working.

- due to [`c833fe6`](https://github.com/MongoCamp/mongodb-driver/commit/c833fe6012996a8c9f8b952e93202e2b88212e7d) - write nested fields in UPDATE SET *(commit by [@QuadStingray](https://github.com/QuadStingray))*:

  UPDATE ... SET address.city = 'x' writes the nested field address.city and keeps the other fields of address; 3.3.7 dropped address like a table qualifier and wrote the top-level field city. SET "label" writes label (3.3.7 kept the quotes in the field name). A table name used after the table got an alias (UPDATE t a SET t.x = 1) is rejected like in SELECT. SET address = {...}, address.city = 'x' and SET address.$x = 1 throw an SQLException. Code that relied on the old behaviour has to write SET city.

- due to [`de31218`](https://github.com/MongoCamp/mongodb-driver/commit/de312183f39123e216d35875c954abe865befb53) - resolve the table qualifier in the WHERE of UPDATE and DELETE *(commit by [@QuadStingray](https://github.com/QuadStingray))*:

  UPDATE t SET a = 1 WHERE t.a = 0 and DELETE FROM t g WHERE g.a = 0 filter on the field a; 3.3.7 filtered on the field t.a (g.a) and matched nothing. WHERE "address"."city" filters on address.city (3.3.7 kept the quotes). On a table named like the first part of a nested path (DELETE FROM address WHERE address.city = 'x') the first part is dropped: 3.3.7 filtered on address.city, 4.0 on city; write a.address.city with an alias or address.address.city. A table name after an alias, a part starting with $ or an empty part are rejected. UPDATE/DELETE with JOIN, USING, several tables, FROM, LIMIT or ORDER BY are rejected (3.3.7 ignored these parts). In SELECT, "people".name and "people".* resolve the quoted qualifier (3.3.7: null or an exception), WHERE "status" filters on status and JOIN "t2" reads the collection t2.

- due to [`a703219`](https://github.com/MongoCamp/mongodb-driver/commit/a70321956ade1a9f1dd5771ef57471def2112165) - resolve the columns of INSERT as field paths *(commit by [@QuadStingray](https://github.com/QuadStingray))*:

  INSERT INTO t (address.city) now stores the nested field  
  address.city, 3.3.7 stored the top-level field city. Quotes are removed:  
  ("label") stored the field "label" with the quotes in 3.3.7 and stores label  
  now. A schema prefix (db.t.col) is a nested path, 3.3.7 stored the top-level  
  col. On a table named like the first part the path needs the part twice  
  (INSERT INTO address (address.address.city)). Overlapping columns, the table  
  name after an alias and parts starting with $ are rejected with an  
  SQLException (3.3.7 stored the top-level $b for a.$b).

- due to [`ab5d496`](https://github.com/MongoCamp/mongodb-driver/commit/ab5d49611feb02f55c6919de0a383df3b61dc3ee) - unescape doubled quotes in quoted names, collections and labels *(commit by [@QuadStingray](https://github.com/QuadStingray))*:

  3.3.7 took a quoted name as the parser delivers it.  
  INSERT INTO t ("x""y") VALUES (1) and UPDATE t SET "x""y" = 1 stored a  
  field named "x""y" including the surrounding quotes and the doubled  
  quote; they now store the field x"y. INSERT INTO "x""y" wrote to the  
  collection xy (3.3.7 removed every quote from the table name); it now  
  writes to the collection x"y. SELECT "name" FROM t a and GROUP BY  
  "x""y" returned the key "name" or "x""y" with the quotes, and AS "n"  
  returned the label "n" with the quotes; the keys are now name, x"y and  
  n. WHERE name = "abc" now matches abc (3.3.7 compared with "abc"  
  including the quotes), and double-quoted values in INSERT VALUES and  
  UPDATE SET are stored as text without quotes (3.3.7 stored the quotes);  
  a double-quoted value stays text ("123" is the text 123).  
  SELECT people.name FROM db.people and SELECT db.people.name FROM db.people read the column name (3.3.7 read the nested field  
  people.name). An AS label that starts with $ is rejected. A doubled  
  quote in a JOIN table is unescaped like in FROM; $lookup only reads  
  collections of the same database. Documents, collections and result  
  handling that depend on the old names must be migrated.

- due to [`8b7f1d5`](https://github.com/MongoCamp/mongodb-driver/commit/8b7f1d556f2f002454e6f99a96f6de8d591361cd) - support functions and arithmetic in the select list *(commit by [@QuadStingray](https://github.com/QuadStingray))*:

  in the select list arithmetic, || and unary minus returned  
  rows without that column (age * 1.5 became a nested path) and TRIM returned  
  no value; they are values now. Arithmetic over aggregates (count(*) + 0,  
  max(age) - min(age)) returned all rows without the column, now one row.  
  age + 1 ... GROUP BY age has the value. ORDER BY on an alias of arithmetic or  
  on arithmetic and functions sorts (3.3.7 did not sort). Newly rejected:  
  DISTINCT with computed items, a computed item using a column outside GROUP BY,  
  GROUP BY on a function, GROUP BY positions and literals (3.3.7 silently  
  returned one group), other unsupported select items (CAST, CASE, window  
  functions) and an aggregate in ORDER BY without grouping (3.3.7: unsorted).  
  Functions and expressions on the left of WHERE in SELECT, UPDATE and DELETE  
  are rejected (3.3.7 matched no rows or all rows, e.g. lower(name) IS NULL,  
  <>, NOT; UPDATE and DELETE with lower(name) IS NULL changed or deleted every  
  document). hasFunctionCallInSelect is now also true for non-aggregate  
  functions (select lower(name)); code that used it for an empty-result  
  fallback row must switch to hasAggregateInSelect.

- due to [`b78af03`](https://github.com/MongoCamp/mongodb-driver/commit/b78af03b0c0711f3b8ce1641a140a23565fbdaac) - reject literals on the left side of WHERE, check field paths and keep names exact *(commit by [@QuadStingray](https://github.com/QuadStingray))*:

  compared with 3.3.7, `WHERE ? IS NULL` (a bound parameter or literal on the left side) compared a field named like the text and deleted or updated documents wrongly; it is now rejected. Every non-column left side of WHERE (NULL, dates, variables, arrays, rows, subselects) is rejected; they matched all or no documents in 3.3.7. `DELETE FROM db.g WHERE db.g.x = 1` and `UPDATE ... WHERE db.g.x = 1` filtered on the nested path `db.g.x` in 3.3.7 and now on `x`; INSERT and UPDATE SET with `db.t.col` write `col` as in 3.3.7. Field names with `$` or empty parts in SELECT kept their quotes as a field name in 3.3.7 and are rejected now. `VALUES ("x.y")` stored only the part after the dot, now `x.y`. `ORDER BY 1` was ignored and is rejected now, also in single-row aggregate queries (`SELECT count(*) FROM t ORDER BY 1`). A schema-qualified JOIN table (`JOIN db.orders`) is rejected; 3.3.7 silently looked up a collection named `db.orders` in the current database.

- due to [`3543b0c`](https://github.com/MongoCamp/mongodb-driver/commit/3543b0c17a35a0f5ca4710cf03cd7972a7865f19) - fold comparisons of two literals in WHERE into a constant condition *(commit by [@QuadStingray](https://github.com/QuadStingray))*:

  a comparison of two literals is a constant condition. `SELECT/UPDATE/DELETE ... WHERE 1 = 1` (and every other true literal comparison) matches every document; 3.3.7 compared a field named `1` and matched none, so `DELETE ... WHERE 1 = 1` now deletes the whole collection. `WHERE 2 <> 2` matched every document in 3.3.7 and now matches none.

- due to [`3bf2090`](https://github.com/MongoCamp/mongodb-driver/commit/3bf20903c44f0d8c321c133a366dc22895ca3220) - treat column case in duplicate labels and reject signed numbers in ORDER BY *(commit by [@QuadStingray](https://github.com/QuadStingray))*:

  SELECT Age AS x, age AS x and SELECT Age, age are rejected as ambiguous, and ORDER BY -1 is rejected like ORDER BY 1.

- due to [`d5a16b4`](https://github.com/MongoCamp/mongodb-driver/commit/d5a16b465aec25a4ce37510da38ee6bb62e289f8) - convert Decimal128 and other BSON type values instead of reflecting their fields *(commit by [@QuadStingray](https://github.com/QuadStingray))*:

  a Decimal128 value is now stored as a decimal (3.3.7 stored a document with high and low). Binary, BSONTimestamp, MinKey, MaxKey, Symbol, Code and CodeWithScope are stored as their BSON types instead of a document of their fields.

- due to [`c8bd98c`](https://github.com/MongoCamp/mongodb-driver/commit/c8bd98ce89d29bd9232acbd0b3cc094e002b8c95) - test against the MongoDB versions supported by MongoDB plus the one before, drop 4.4 *(commit by [@QuadStingray](https://github.com/QuadStingray))*:

  MongoDB 4.4 is no longer supported or tested; 4.0.0 is tested against MongoDB 6.0, 7.0, 8.0, 8.3 and 9.0.

- due to [`3586241`](https://github.com/MongoCamp/mongodb-driver/commit/3586241723ef2b0f5d51a01d348b9d927465a6ba) - exclude the bounds in NOT BETWEEN and negate compound conditions with $nor *(commit by [@QuadStingray](https://github.com/QuadStingray))*:

  NOT BETWEEN excludes its bounds (3.3.7 matched them).

- due to [`0744621`](https://github.com/MongoCamp/mongodb-driver/commit/074462196f55686d2f8ac1eeecf627f66189755b) - bind parameters safely, store NaN and the infinities as BSON doubles *(commit by [@QuadStingray](https://github.com/QuadStingray))*:

  NaN, Infinity and -Infinity bound as parameters are stored as BSON doubles instead of the strings "NaN"/"Infinity"; -Infinity keeps its sign.

- due to [`dde4a46`](https://github.com/MongoCamp/mongodb-driver/commit/dde4a468d00ce7937e5fe04378357d1da6340de0) - return false from execute for updates and compare statements by identity *(commit by [@QuadStingray](https://github.com/QuadStingray))*:

  execute returns false for INSERT, UPDATE and DELETE (3.3.7: true). MongoPreparedStatement is a plain class instead of a case class. Statements are compared by identity; copy, unapply and the Product methods are gone, apply(connection) is kept.

- due to [`a84f4b6`](https://github.com/MongoCamp/mongodb-driver/commit/a84f4b68b66aa31bb0bc47e91f99fd3ed72d0a1d) - bind BigDecimal and BigInteger parameters as Decimal128 *(commit by [@QuadStingray](https://github.com/QuadStingray))*:

  BigDecimal and BigInteger parameters are stored as Decimal128 (3.3.7 stored setBigDecimal as double and setObject(BigDecimal) as int64/double).

- due to [`2107b34`](https://github.com/MongoCamp/mongodb-driver/commit/2107b34420fd7c25bb9ec7fde65be150dd605ff5) - resolve the database name like the collection *(commit by [@QuadStingray](https://github.com/QuadStingray))*:

  MongoDAO.databaseName follows setDefaultDatabaseName for unqualified collection names (3.3.7 fixed it at construction).

- due to [`795d0c8`](https://github.com/MongoCamp/mongodb-driver/commit/795d0c8774f7000e62827213de103054e0fbdd98) - release the rows when a result set or its statement closes *(commit by [@QuadStingray](https://github.com/QuadStingray))*:

  closing a Statement closes its open ResultSet.

- due to [`9ee34a3`](https://github.com/MongoCamp/mongodb-driver/commit/9ee34a323a22052864a0dbc7ea3d3db64a652299) - validate client info and convert primitive and document types in getObject *(commit by [@QuadStingray](https://github.com/QuadStingray))*:

  setClientInfo(Properties) replaces all client info, ApplicationName is limited to 128 bytes and getObject(String) of a document returns JSON.

- due to [`035f69e`](https://github.com/MongoCamp/mongodb-driver/commit/035f69ef1759c9ba057cb4cab78d4d3b0fcbed09) - bind Decimal128 parameters as Decimal128 and return rows from SHOW and EXECUTE *(commit by [@QuadStingray](https://github.com/QuadStingray))*:

  setObject(org.bson.types.Decimal128) is stored as Decimal128 instead of a double.

- due to [`1628f3f`](https://github.com/MongoCamp/mongodb-driver/commit/1628f3facb46312d8baeed5055b5083d4acebc23) - release metadata and rows on close and close the previous result set on re-execute *(commit by [@QuadStingray](https://github.com/QuadStingray))*:

  re-executing a statement closes its previous result set.

- due to [`cdde573`](https://github.com/MongoCamp/mongodb-driver/commit/cdde5734a9b54147f2c999412671a5107ecc973b) - collapse wildcard runs and limit wildcard terms *(commit by [@QuadStingray](https://github.com/QuadStingray))*:

  wildcard terms with more than 10 * or longer than 1000 characters are rejected.

- due to [`e9f01b4`](https://github.com/MongoCamp/mongodb-driver/commit/e9f01b4c841085391dc4512f3b49fbf3e1bf2f9e) - stamp only the transferred documents *(commit by [@QuadStingray](https://github.com/QuadStingray))*:

  after a sync only the transferred documents get the sync stamp; 3.3.7 stamped every document of both collections.

- due to [`d4cd5bc`](https://github.com/MongoCamp/mongodb-driver/commit/d4cd5bc2a3f9c01a38520e7f7639b87d3e5ec3a3) - flatten AND and OR chains and turn deep nesting into an error *(commit by [@QuadStingray](https://github.com/QuadStingray))*:

  WHERE conditions nested deeper than 100 levels are rejected.

- due to [`96520db`](https://github.com/MongoCamp/mongodb-driver/commit/96520dbf3967bf4bbeb593623db82deb8be173a6) - reject SQL nested deeper than 200 parentheses before parsing *(commit by [@QuadStingray](https://github.com/QuadStingray))*:

  SQL with more than 200 nested parentheses is rejected.

- due to [`1a45664`](https://github.com/MongoCamp/mongodb-driver/commit/1a4566416e6e27ba85df4b81a56e13f39f67c56a) - let a non-default application name win over custom client settings *(commit by [@QuadStingray](https://github.com/QuadStingray))*:

  with customClientSettings a non-default applicationName wins over the name in the custom settings, and custom settings without a name get the default name (3.3.7 passed them unchanged).

- due to [`42cac29`](https://github.com/MongoCamp/mongodb-driver/commit/42cac29855c019c4fb5afae4446805737c44d614) - validate client info first, close safely and reject unsupported getMoreResults modes *(commit by [@QuadStingray](https://github.com/QuadStingray))*:

  getMoreResults(KEEP_CURRENT_RESULT) throws SQLFeatureNotSupportedException, and setClientInfo(Properties) without ApplicationName resets it to the default name.

- due to [`7137772`](https://github.com/MongoCamp/mongodb-driver/commit/713777284aedbbac86791d967167757633a55263) - store byte arrays as BSON binary and accept null in setBytes and setURL *(commit by [@QuadStingray](https://github.com/QuadStingray))*:

  setBytes and setObject(byte[]) store BSON binary (3.3.7 stored a string / an array of numbers).

- due to [`358220a`](https://github.com/MongoCamp/mongodb-driver/commit/358220a57deda47acd00dd452374a4f0ad26a645) - build prefix LIKE regexes without a trailing wildcard and limit LIKE wildcards *(commit by [@QuadStingray](https://github.com/QuadStingray))*:

  LIKE patterns with more than 10 wildcards are rejected.

- due to [`2ed29ca`](https://github.com/MongoCamp/mongodb-driver/commit/2ed29ca26f3856614b44d6f91308d4a0115d0407) - keep the password in a masked Secret *(commit by [@QuadStingray](https://github.com/QuadStingray))*:

  MongoConfig.password is an Option[Secret]; wrap the clear text with Secret("…") and read it with .value.

- due to [`26429b6`](https://github.com/MongoCamp/mongodb-driver/commit/26429b614b51e291e5a11caf8c341b28de242952) - compare GridFS stream observers by identity and close streams on the I/O thread *(commit by [@QuadStingray](https://github.com/QuadStingray))*:

  GridFSStreamObservable and GridFSStreamObserver are plain classes with identity equals; copy and unapply are removed.

- due to [`369516c`](https://github.com/MongoCamp/mongodb-driver/commit/369516cab07e9116b41c451e3fcb534b0cdfd047) - limit the GridFS I/O threads and set their class loader *(commit by [@QuadStingray](https://github.com/QuadStingray))*:

  GridFS I/O threads use the class loader of the library as context class loader (3.3.7: the one of the creating thread).

- due to [`44d1ce5`](https://github.com/MongoCamp/mongodb-driver/commit/44d1ce5b926ab0b408d258ce6cf28a1051b8550f) - cancel every subscription of a change observer and report decode errors separately *(commit by [@QuadStingray](https://github.com/QuadStingray))*:

  ChangeObserver is a plain class (copy and unapply removed); decode errors go to the new onDecodeError callback instead of the error callback.

- due to [`8b48002`](https://github.com/MongoCamp/mongodb-driver/commit/8b480021ebb5e26eeb15983d2472ae386d893c2f) - count only percent wildcards, anchor LIKE with \z and accept whole decimal LIMIT *(commit by [@QuadStingray](https://github.com/QuadStingray))*:

  LIKE regexes end with \z, a value with a trailing line break no longer matches.

- due to [`9768c43`](https://github.com/MongoCamp/mongodb-driver/commit/9768c43db5eb3459236414a906625fc159f83ad9) - keep the MongoSyncer operations thread safe and terminated atomic *(commit by [@QuadStingray](https://github.com/QuadStingray))*:

  MongoSyncer.terminated is read-only (3.3.7: a public var).

- due to [`82de6a8`](https://github.com/MongoCamp/mongodb-driver/commit/82de6a88a908f56e9dd9e582ea2710f482f8d4bd) - anchor wildcard regexes with \z *(commit by [@QuadStingray](https://github.com/QuadStingray))*:

  anchored wildcard regexes end with \z, a value with a trailing line break no longer matches.

- due to [`731b70f`](https://github.com/MongoCamp/mongodb-driver/commit/731b70f44b59cf6942f448cc6d2000705900162f) - format asPlainJson dates thread safe with milliseconds *(commit by [@QuadStingray](https://github.com/QuadStingray))*:

  asPlainJson writes dates as yyyy-MM-ddTHH:mm:ss.SSSZ

- due to [`6adb7c3`](https://github.com/MongoCamp/mongodb-driver/commit/6adb7c3f61957d2d9b7e323a817a7821fdb2a929) - read collection sizes as Long *(commit by [@QuadStingray](https://github.com/QuadStingray))*:

  CollectionStatus.count, avgObjSize and totalIndexSize changed from Int to Long, indexSizes from Map[String, Int] to Map[String, Long].

- due to [`5b4af75`](https://github.com/MongoCamp/mongodb-driver/commit/5b4af75a441f0eeceb1e6d6ca4d31fc383241973) - read missing or non numeric values as 0 *(commit by [@QuadStingray](https://github.com/QuadStingray))*:

  getLongValue, getIntValue and getDoubleValue return 0 for a non numeric string instead of throwing NumberFormatException; DatabaseInfo reads missing sizeOnDisk and empty as 0.0 and false.

- due to [`901a63c`](https://github.com/MongoCamp/mongodb-driver/commit/901a63c121fd6fc7ef68c7939ccbd358457aaddf) - log decode and resource errors readable and name the type in toDocument *(commit by [@QuadStingray](https://github.com/QuadStingray))*:

  Converter.toDocument throws an IllegalArgumentException instead of a BsonInvalidOperationException for a value that is not a document.

- due to [`c2d3646`](https://github.com/MongoCamp/mongodb-driver/commit/c2d364615f0aa66c09beed6eb5f6e7343f480d31) - iterate foreach over one cursor without count queries *(commit by [@QuadStingray](https://github.com/QuadStingray))*:

  foreach streams one cursor, rows < 1 (also the configured value) throws instead of loading everything; the trait MongoPagination gained the abstract members maxWait and cursor(rows)

- due to [`690c041`](https://github.com/MongoCamp/mongodb-driver/commit/690c0417be925edc02f6ae2213d732ebccf73fff) - correct class names, resource patterns and protocols of the native image config *(commit by [@QuadStingray](https://github.com/QuadStingray))*:

  the native image config enables only the https URL protocol (builds that load http URLs add --enable-url-protocols=http), and resources are included by their real suffix only, so resources that matched the old patterns only by accident (for example paths ending in "a" such as data or schema) are no longer bundled.

- due to [`0dfdeb5`](https://github.com/MongoCamp/mongodb-driver/commit/0dfdeb58f08ac42bbf994337b4e82a1ccf53fe6a) - deprecate blocking implicit conversions and OutcomeDivisor, convert compositeProjection keys with $convert *(commit by [@QuadStingray](https://github.com/QuadStingray))*:

  compositeProjection converts keys to a string with $convert: ObjectId and Boolean values are converted instead of failing the aggregation, doubles keep their full precision, strings over 99999 bytes are no longer cut, and values that cannot be converted (BinData, arrays, documents, regex, MinKey, Timestamp) give an empty string like a missing field.

- due to [`07f5ff3`](https://github.com/MongoCamp/mongodb-driver/commit/07f5ff359ff5083a1d7ef5766ea5b385a4ff54c7) - do not split search terms up to 1000 characters *(commit by [@QuadStingray](https://github.com/QuadStingray))*:

  the default MongoCampTokenizer max token length is now 1000 instead of 255, so unquoted terms up to 1000 characters are no longer split into several terms.

- due to [`1c5b079`](https://github.com/MongoCamp/mongodb-driver/commit/1c5b079dc54731f9a30eaee0fca6d2f428f08d65) - valueFilter with null matches null instead of every document *(commit by [@QuadStingray](https://github.com/QuadStingray))*:

  Filter.valueFilter(key, null) now filters on key = null; before it matched all documents

- due to [`b374ce3`](https://github.com/MongoCamp/mongodb-driver/commit/b374ce37576c7165d7d08bca3f3b7fdf7a7fa168) - store BigInt beyond Long as Decimal128 *(commit by [@QuadStingray](https://github.com/QuadStingray))*:

  BigInt/BigInteger outside the Long range are stored as Decimal128 (read back as BigDecimal) or rejected; before they were silently truncated

- due to [`dd4f82a`](https://github.com/MongoCamp/mongodb-driver/commit/dd4f82a595e1ae830744f0ccdde73578461aec18) - invalid date and ObjectId strings fail decoding instead of throwing *(commit by [@QuadStingray](https://github.com/QuadStingray))*:

  the circe codecs of Date, DateTime and ObjectId return a DecodingFailure for an invalid string instead of throwing IllegalArgumentException, and JsonConverter.toObject returns null (logged) for such a value instead of throwing.

- due to [`6984be6`](https://github.com/MongoCamp/mongodb-driver/commit/6984be6a314b280b8f7fe20cc86ce60d77a8116e) - read BsonTimestamp seconds as seconds *(commit by [@QuadStingray](https://github.com/QuadStingray))*:

  BsonTimestamp converts to the correct Date (seconds * 1000); before the seconds were read as milliseconds

- due to [`b8fd8fb`](https://github.com/MongoCamp/mongodb-driver/commit/b8fd8fbdb6f01a47f3f3e0389df6c8571d00c24c) - include superclass fields and detect cycles in the reflection fallback *(commit by [@QuadStingray](https://github.com/QuadStingray))*:

  the reflection fallback also stores fields of superclasses (up to the first JDK class), throws IllegalArgumentException for a cyclic reference over two or more objects (a field that points directly to its own object is still skipped) and for classes whose fields are not accessible by reflection.

- due to [`567657a`](https://github.com/MongoCamp/mongodb-driver/commit/567657afea85c7050723df65469864c6711c8b3e) - map boolean clauses by occur, independent of their order *(commit by [@QuadStingray](https://github.com/QuadStingray))*:

  exclusions after other terms are enforced, negated groups follow De Morgan, optional clauses next to required ones no longer restrict the result, and a hand-built BooleanQuery with minimumShouldMatch greater than 1 now throws IllegalArgumentException (it was silently ignored).

- due to [`c59e7cd`](https://github.com/MongoCamp/mongodb-driver/commit/c59e7cd25d42e9c9b9ca7138659aa113942ba317) - honour minimumShouldMatch 1 next to required clauses and document purely negative groups *(commit by [@QuadStingray](https://github.com/QuadStingray))*:

  a BooleanQuery with minimumShouldMatch 1 makes its optional clauses required also next to required clauses (+a b c with 1 is a AND (b OR c)), so results of such queries change. A group with only - or NOT clauses means all documents except the matches, also when nested.

- due to [`28a1777`](https://github.com/MongoCamp/mongodb-driver/commit/28a17779585134df33083d7fd1c7c0874e67db57) - commit wait uses transaction.commitMaxWait, MaxTimeMSExpired is not retried *(commit by [@QuadStingray](https://github.com/QuadStingray))*:

  the commit of withTransaction no longer waits operation.maxWait (default 10s). It now uses transaction.commitMaxWait (default 60s) and no longer follows operation.maxWait. Set dev.mongocamp.mongodb.transaction.commitMaxWait to restore a custom wait.

- due to [`981f46d`](https://github.com/MongoCamp/mongodb-driver/commit/981f46defdd6042bcf0cc514c78d89f9e8cac560) - updateRow sets only changed columns and rejects non-updatable rows *(commit by [@QuadStingray](https://github.com/QuadStingray))*:

  ResultSet updates on joined, grouped, aggregated, distinct or aliased-_id results throw SQLException; updateRow no longer replaces the whole document

- due to [`7d8c59d`](https://github.com/MongoCamp/mongodb-driver/commit/7d8c59d81d194a6b40ceebaf8a47665f7b73267a) - store blob and binary stream updates as binary *(commit by [@QuadStingray](https://github.com/QuadStingray))*:

  updateBlob/updateBinaryStream store BsonBinary instead of a UTF-8 string

- due to [`8edab4a`](https://github.com/MongoCamp/mongodb-driver/commit/8edab4a09e42212eb8305a06ee362068a18aa90e) - add transactions property, reject savepoints *(commit by [@QuadStingray](https://github.com/QuadStingray))*:

  savepoint methods throw SQLFeatureNotSupportedException; setAutoCommit(false) adds a SQLWarning by default and throws with transactions=strict

- due to [`01ce306`](https://github.com/MongoCamp/mongodb-driver/commit/01ce306d987d05734a8d84a3988f72753d4fd1d3) - enforce read-only connections *(commit by [@QuadStingray](https://github.com/QuadStingray))*:

  a connection with setReadOnly(true) rejects writes (INSERT, UPDATE, DELETE, DDL, batches and ResultSet updates) with SQLException, SQLState 25006, and DatabaseMetaData.isReadOnly() reports the flag. Call setReadOnly(false) before writing.

- due to [`d8cba10`](https://github.com/MongoCamp/mongodb-driver/commit/d8cba10b3ff89d262a4f907870cd208b87dfbcef) - support cancel, abort and a real isValid check *(commit by [@QuadStingray](https://github.com/QuadStingray))*:

  Statement.cancel() closes the streaming result set instead of throwing SQLFeatureNotSupportedException, Connection.abort(executor) closes the connection (null executor throws SQLException) and Connection.isValid(timeout) pings the server and returns false when it is unreachable; a negative isValid timeout throws SQLException.

- due to [`0566fef`](https://github.com/MongoCamp/mongodb-driver/commit/0566fef2e7f4cfda324fea7c419101aea7fda392) - bind ObjectId parameters as ObjectId *(commit by [@QuadStingray](https://github.com/QuadStingray))*:

  setObject with an ObjectId binds an ObjectId instead of its hex string

- due to [`a5cdd46`](https://github.com/MongoCamp/mongodb-driver/commit/a5cdd46541877dbe9159ac7902a2939c40fa5aeb) - report dates as TIMESTAMP and drop UNION support flags *(commit by [@QuadStingray](https://github.com/QuadStingray))*:

  DatabaseMetaData.getColumns and ResultSetMetaData report dates as Types.TIMESTAMP (java.sql.Timestamp, was DATE/NULL) and ObjectIds as VARCHAR; getObject of a date returns java.sql.Timestamp; isSigned is true for numeric columns; supportsUnion/supportsUnionAll are false; supportsResultSetConcurrency(FORWARD_ONLY, READ_ONLY|UPDATABLE) and ownUpdatesAreVisible(FORWARD_ONLY) are true; jdbcCompliant is false; getParentLogger throws SQLFeatureNotSupportedException; Statement.getResultSetConcurrency returns the requested concurrency. See docs/documentation/migration-4.0.md.

- due to [`99265d8`](https://github.com/MongoCamp/mongodb-driver/commit/99265d8a07aefcfb006c61003a8ffdc3510ca492) - forward-only result set follows the JDBC spec *(commit by [@QuadStingray](https://github.com/QuadStingray))*:

  ResultSet navigation and getters follow the JDBC spec. first, last, beforeFirst, afterLast, absolute, relative and previous throw SQLException; isAfterLast is true only after next() returned false and isLast is false without a current row. isBeforeFirst is false for an empty result and after the end, isFirst is false after the end, isAfterLast is false for an empty result. getByte and getShort saturate instead of wrapping. getBigDecimal of a double uses the shortest decimal form (0.1 is 0.1). getBinaryStream returns the bytes like getBytes (null for a null value), getUnicodeStream throws SQLFeatureNotSupportedException. Migration: read rows once with next(), use getCharacterStream instead of getUnicodeStream.

- due to [`87ef50e`](https://github.com/MongoCamp/mongodb-driver/commit/87ef50e29df457064cb192dd682b4e6f4ab229f4) - report decimals as DECIMAL and ObjectId class names consistently *(commit by [@QuadStingray](https://github.com/QuadStingray))*:

  getObject on a Decimal128 column returns java.math.BigDecimal; getObject on a BSON timestamp returns java.sql.Timestamp; ResultSetMetaData reports DECIMAL/java.math.BigDecimal and org.bson.types.ObjectId for the matching columns; DatabaseMetaData.getColumns reports a Decimal128 field as DECIMAL (was VARCHAR); ResultSetMetaData reports a BSON timestamp as TIMESTAMP

- due to [`2cf8b62`](https://github.com/MongoCamp/mongodb-driver/commit/2cf8b620b9d4051030da9384691ad7487fd79cdb) - bytes of a text column throw SQLDataException, integral doubles keep scale 0, more getter and position tests *(commit by [@QuadStingray](https://github.com/QuadStingray))*:

  getBytes and getBinaryStream of a text that is no byte list throw SQLDataException (3.3.7: NumberFormatException). getBigDecimal of a double that Java prints in exponent form, such as 1e7, has scale 0.

- due to [`1b6dd30`](https://github.com/MongoCamp/mongodb-driver/commit/1b6dd30fad38093fbc8579821f8b678b7ab2a831) - getObject of a non-finite Decimal128 throws SQLException, getTypeInfo names the date type TIMESTAMP *(commit by [@QuadStingray](https://github.com/QuadStingray))*:

  getObject of a non-finite Decimal128 (NaN, Infinity) throws SQLException (3.3.7: ArithmeticException). The TYPE_NAME of the date type in DatabaseMetaData.getTypeInfo is TIMESTAMP (3.3.7: DATE).

- due to [`fd6a0ff`](https://github.com/MongoCamp/mongodb-driver/commit/fd6a0ff2de4ab8e729bc8e54bd7223567471bcad) - follow the JDBC spec for holdability, unwrap and unsupported features *(commit by [@QuadStingray](https://github.com/QuadStingray))*:

  the CallableStatement getters by index (getString(1), getInt(1), wasNull() ...) throw SQLFeatureNotSupportedException instead of returning the value of an IN parameter; read results from the ResultSet. unwrap(iface) throws SQLException for interfaces the object does not implement (was null) and isWrapperFor returns true for implemented interfaces. Connection/Statement holdability is HOLD_CURSORS_OVER_COMMIT (was 0) and supportsResultSetHoldability(HOLD_CURSORS_OVER_COMMIT) is true. getGeneratedKeys returns an empty ResultSet (was null). setNetworkTimeout stores the value (null executor or negative value throws SQLException). DatabaseMetaData: getIdentifierQuoteString is a double quote, supportsMixedCaseIdentifiers and supportsTableCorrelationNames are true, getRowIdLifetime is ROWID_UNSUPPORTED.

- due to [`9504bc6`](https://github.com/MongoCamp/mongodb-driver/commit/9504bc64a8dc80eca37a518889c70bbaecf3a702) - robust schema detection with $defs *(commit by [@QuadStingray](https://github.com/QuadStingray))*:

  JsonSchema.definitions is renamed to $defs, references point to #/$defs/; the analysed document count is estimated (estimatedDocumentCount); the objectId pattern is ^[a-fA-F0-9]{24}$; arrays without analysed elements have no items and the "Error" type is removed

- due to [`4888305`](https://github.com/MongoCamp/mongodb-driver/commit/4888305fd7492553704fdbacd4020dd51c33d5df) - ship only the library's own native image configuration *(commit by [@QuadStingray](https://github.com/QuadStingray))*:

  reflection and resource entries for build tools, logback, netty and foreign native libraries are removed, and build-time initialization is removed. Applications must supply their own native image configuration for these (see docs/documentation/migration-4.0.md).

- due to [`623ec0e`](https://github.com/MongoCamp/mongodb-driver/commit/623ec0ebbd529da1b4ff397c8a8e0845ce439f2d) - read numeric unique flags and prefix metadata keys exactly *(commit by [@QuadStingray](https://github.com/QuadStingray))*:

  GridFS metadata keys that only start with "metadata" (e.g. metadataX) are now prefixed as metadata.metadataX; only "metadata" and keys starting with "metadata." stay unchanged

- due to [`1cef65a`](https://github.com/MongoCamp/mongodb-driver/commit/1cef65ab1c7a64ccb4b0c3209b07bfd7446552ff) - join USING on one column and reject NATURAL JOIN *(commit by [@QuadStingray](https://github.com/QuadStingray))*:

  JOIN USING (x) filters by the column instead of returning the cross join. JOIN USING with several columns, NATURAL JOIN, a qualified USING column and a USING after a join on another column (or after an ON or comma join) throw SqlCommandNotSupportedException instead of running as a cross join.

- due to [`af45e26`](https://github.com/MongoCamp/mongodb-driver/commit/af45e268c42c5874892a07fc9d27118a5fd3ca0d) - honour LEFT JOIN, reject RIGHT and FULL JOIN and never match NULL join keys *(commit by [@QuadStingray](https://github.com/QuadStingray))*:

  LEFT JOIN keeps unmatched base rows instead of running as an inner join, RIGHT JOIN, FULL JOIN, bare OUTER, apply, semi and other non-inner join kinds throw SqlCommandNotSupportedException instead of running as inner joins, LEFT JOIN and STRAIGHT_JOIN without ON or USING throw, null or missing join keys no longer match each other, and a foreign key that is an array containing null no longer joins through its other elements' array match on null.

- due to [`9dc895b`](https://github.com/MongoCamp/mongodb-driver/commit/9dc895b3be99bd147ce3013c34ff25fe7e0a2bae) - a quoted alias with a dot behaves like any other alias *(commit by [@QuadStingray](https://github.com/QuadStingray))*:

  a quoted alias with a dot used to return no rows or fail  
  in JOIN ON; it now behaves like any other alias, and a.b.x resolves to the  
  alias "a.b" instead of the nested path b.x of an alias a.

- due to [`83ef8a8`](https://github.com/MongoCamp/mongodb-driver/commit/83ef8a82ae8b98033834a3185038da1c9656c05d) - honour an explicit CONCUR_READ_ONLY, re-read the row in refreshRow and type columns from the first non-null row *(commit by [@QuadStingray](https://github.com/QuadStingray))*:

  refreshRow re-reads the row through the query: getDocument after refreshRow or updateRow is the row as selected (labels of the query), not the whole stored document; a deleted row throws SQLException "the row was deleted" (3.3.7: "Row not found"); pending update* changes are dropped. getWarnings can return a warning for a downgraded explicit CONCUR_UPDATABLE (3.3.7: always null).

- due to [`0dad0c4`](https://github.com/MongoCamp/mongodb-driver/commit/0dad0c4e64e9c13f7bbd35e5d77edea505bc7bb6) - emit valid JSON Schema types and an inlined form for validators *(commit by [@QuadStingray](https://github.com/QuadStingray))*:

  detectSchema no longer writes BSON type names (decimal, binData, timestamp, ...) as "type"; read the BSON type from "x-bsonType" (also added for objectId and date). A field without a detected type is {} instead of "oneOf": []. Mixed types are written as anyOf (3.3.7: oneOf). See migration-4.0.md.

- due to [`714994a`](https://github.com/MongoCamp/mongodb-driver/commit/714994a833f9128e94b6ae9f00429f3345fe71d6) - fetch page data and total count in two queries instead of one $facet *(commit by [@QuadStingray](https://github.com/QuadStingray))*:

  MongoPaginatedAggregation runs the page and the count as two queries instead of one $facet; pages larger than 16 MB work, but data and total count are no longer one snapshot.

- due to [`bf405d3`](https://github.com/MongoCamp/mongodb-driver/commit/bf405d373a55091beeb3be983c2797cecf4a41fa) - search all-digit values with a leading zero as text, quoted or not *(commit by [@QuadStingray](https://github.com/QuadStingray))*:

  an all-digit value with a leading zero (plz:01067) is text. It was interpreted as a date before.

- due to [`c288723`](https://github.com/MongoCamp/mongodb-driver/commit/c288723e43a44cd65314924e2601f8d89ed9a388) - uploads default to the chunk size configured on the bucket *(commit by [@QuadStingray](https://github.com/QuadStingray))*:

  upload, uploadFile and insertOne no longer default chunkSizeBytes to 256 KiB but to the chunk size of the bucket, so withChunkSizeBytes now takes effect.

- due to [`9976433`](https://github.com/MongoCamp/mongodb-driver/commit/99764336f941f30a345cf6c71878727e5e2aa46f) - store arrays as BsonArray and make Array[Byte] round trip through JSON *(commit by [@QuadStingray](https://github.com/QuadStingray))*:

  arrays of any element type (Array[String], Array[Int], ...) are stored as BSON arrays instead of empty documents, and Array[Byte] is converted to a JSON number array for circe decoding instead of the text "[B@...".

- due to [`0da375f`](https://github.com/MongoCamp/mongodb-driver/commit/0da375ff219c25886ff757db2e760e499943e9bb) - reject userName without password and password without userName *(commit by [@QuadStingray](https://github.com/QuadStingray))*:

  a MongoConfig with only one of userName and password used to connect without credentials. It now throws an IllegalArgumentException when the client settings are built.

- due to [`52063b7`](https://github.com/MongoCamp/mongodb-driver/commit/52063b7f0d6e1dfb2e05fb1ab70bfe5d5fcafeff) - convert java.util.Set and Enumeration subclass values, reject cyclic collections *(commit by [@QuadStingray](https://github.com/QuadStingray))*:

  values of Enumeration subclasses are stored by name instead of going to the converter plugin, java.util.Set becomes a BSON array and cyclic maps, collections and arrays throw IllegalArgumentException.

- due to [`31ff1dd`](https://github.com/MongoCamp/mongodb-driver/commit/31ff1dd302df6f72a4cc4a8ce319068265e68626) - reject silently ignored clauses and NULL comparisons, support LIMIT a, b, FETCH and TOP *(commit by [@QuadStingray](https://github.com/QuadStingray))*:

  statements that used to ignore the listed clauses, compared with NULL using = or <>, or stored CURRENT_DATE as text now throw SqlCommandNotSupportedException or IllegalArgumentException

- due to [`a0fe112`](https://github.com/MongoCamp/mongodb-driver/commit/a0fe112275eb837e2b2e7b002be9f8b2c19f6adc) - align driver, statement, result set and metadata with the JDBC contract *(commit by [@QuadStingray](https://github.com/QuadStingray))*:

  DatabaseMetaData values changed (batch updates and outer joins are now true, multiple result sets is false, the function lists are empty strings instead of null).

- due to [`1de4d1c`](https://github.com/MongoCamp/mongodb-driver/commit/1de4d1c0993bf763cecd65ac15d1dd23c4b6bd4c) - insertRow writes only the values of the insert row and supports moveToInsertRow *(commit by [@QuadStingray](https://github.com/QuadStingray))*:

  insertRow no longer copies the current row (which failed with a duplicate _id when _id was selected); use moveToInsertRow, update* and insertRow. moveToInsertRow and moveToCurrentRow are supported.


### :sparkles: New Features
- [`7034153`](https://github.com/MongoCamp/mongodb-driver/commit/703415397722ef231c9e0c3fb571ef92e049ceb5) - **jdbc**: support setMaxRows/getMaxRows to bound result size *(commit by [@QuadStingray](https://github.com/QuadStingray))*
- [`d175a1a`](https://github.com/MongoCamp/mongodb-driver/commit/d175a1a1f7abcae5c9a6dcfbe1c8a6ee3f2f24c5) - make change observers cancellable and add error callback *(commit by [@QuadStingray](https://github.com/QuadStingray))*
- [`f618d12`](https://github.com/MongoCamp/mongodb-driver/commit/f618d1248daa6ad455ad8cd0bea4f1ecb7a96518) - configure TLS via MongoConfig *(commit by [@QuadStingray](https://github.com/QuadStingray))*
- [`e640155`](https://github.com/MongoCamp/mongodb-driver/commit/e640155db2fdc41c3a9379a88c5d350a907c24cf) - **sql**: honour DISTINCT in aggregates and compute aggregates of HAVING and ORDER BY *(commit by [@QuadStingray](https://github.com/QuadStingray))*
- [`9781663`](https://github.com/MongoCamp/mongodb-driver/commit/978166303fbb26aae4ce65415498473db177f0a2) - **jdbc**: apply the query timeout on the server as maxTimeMS *(commit by [@QuadStingray](https://github.com/QuadStingray))*
- [`bc12197`](https://github.com/MongoCamp/mongodb-driver/commit/bc121977e99dfc7e48de1bfb63ddacba9f4dd5d3) - **jdbc**: stream result sets when a fetch size is set *(commit by [@QuadStingray](https://github.com/QuadStingray))*
- [`92f271f`](https://github.com/MongoCamp/mongodb-driver/commit/92f271f51ff1558c6b6b84ef9cb306d2dbf434a6) - **jdbc**: support addBatch and executeBatch, inserts are sent as one insertMany *(commit by [@QuadStingray](https://github.com/QuadStingray))*
- [`09ca1e2`](https://github.com/MongoCamp/mongodb-driver/commit/09ca1e236d0407d6ffb3ec048522cfcf3c4ba8bf) - **sql**: bind object and array parameters as embedded documents and arrays *(commit by [@QuadStingray](https://github.com/QuadStingray))*
- [`017c61e`](https://github.com/MongoCamp/mongodb-driver/commit/017c61e9135ef2fb746604b6797aad487af5bc44) - **sql**: validate INSERT and UPDATE values and concatenate literals and columns *(commit by [@QuadStingray](https://github.com/QuadStingray))*
- [`8b7f1d5`](https://github.com/MongoCamp/mongodb-driver/commit/8b7f1d556f2f002454e6f99a96f6de8d591361cd) - **sql**: support functions and arithmetic in the select list *(commit by [@QuadStingray](https://github.com/QuadStingray))*
- [`2ed29ca`](https://github.com/MongoCamp/mongodb-driver/commit/2ed29ca26f3856614b44d6f91308d4a0115d0407) - **config**: keep the password in a masked Secret *(commit by [@QuadStingray](https://github.com/QuadStingray))*
- [`bc90e6b`](https://github.com/MongoCamp/mongodb-driver/commit/bc90e6b5e7d6308efef7d73a38ffccdd3711ec50) - **sync**: read the sync result through acknowledged *(commit by [@QuadStingray](https://github.com/QuadStingray))*
- [`6c8bc48`](https://github.com/MongoCamp/mongodb-driver/commit/6c8bc48ea21c817740461fc287ef6a5d880fcb56) - **transaction**: retry the commit on UnknownTransactionCommitResult *(commit by [@QuadStingray](https://github.com/QuadStingray))*
- [`f247586`](https://github.com/MongoCamp/mongodb-driver/commit/f2475863a94e1ea11cbd08a21ed128b5d8c24751) - **database**: opt-in retry of the whole withTransaction block on TransientTransactionError *(commit by [@QuadStingray](https://github.com/QuadStingray))*

### :bug: Bug Fixes
- [`fb456e2`](https://github.com/MongoCamp/mongodb-driver/commit/fb456e27e05d061a827fc8537398e8e6b7430595) - pass given provider to DocumentDao instead of enclosing instance *(commit by [@QuadStingray](https://github.com/QuadStingray))*
- [`6207412`](https://github.com/MongoCamp/mongodb-driver/commit/62074125de1febb94a8a7452de0d639daa034b82) - mask password in MongoConfig.toString and drop config from MongoDAO.toString *(commit by [@QuadStingray](https://github.com/QuadStingray))*
- [`17545cd`](https://github.com/MongoCamp/mongodb-driver/commit/17545cd87b1292a8aca81465f40d908f47794eac) - propagate commit failure from withTransaction and suppress abort errors *(commit by [@QuadStingray](https://github.com/QuadStingray))*
- [`dbf5c62`](https://github.com/MongoCamp/mongodb-driver/commit/dbf5c6214fb9f2a763dda6977500bd5a975365f8) - throw MongoCampDecodingException instead of emitting null on decode errors *(commit by [@QuadStingray](https://github.com/QuadStingray))*
- [`89a1910`](https://github.com/MongoCamp/mongodb-driver/commit/89a19102bc7c1caf4e1e1084dca3e571205efe8e) - **jdbc**: escape string parameters and ignore placeholders inside literals *(commit by [@QuadStingray](https://github.com/QuadStingray))*
- [`dd03137`](https://github.com/MongoCamp/mongodb-driver/commit/dd0313723d073f35d2e399e1959c34518dd9a1ac) - **jdbc**: quote non-string setObject values and strengthen injection tests *(commit by [@QuadStingray](https://github.com/QuadStingray))*
- [`cf344a0`](https://github.com/MongoCamp/mongodb-driver/commit/cf344a097714d7320434ebfa1f38670095b1fda0) - **jdbc**: honour connection string options when connecting *(commit by [@QuadStingray](https://github.com/QuadStingray))*
- [`920a15e`](https://github.com/MongoCamp/mongodb-driver/commit/920a15ed272ffc88ab0b048a80416d5b3e21bbef) - **jdbc**: keep application name, pool defaults and authSource precedence *(commit by [@QuadStingray](https://github.com/QuadStingray))*
- [`53765b3`](https://github.com/MongoCamp/mongodb-driver/commit/53765b3defd7d6e2b089136a8b45d8cbe95cc4c6) - **sql**: anchor and escape LIKE patterns, support underscore wildcard *(commit by [@QuadStingray](https://github.com/QuadStingray))*
- [`c100bff`](https://github.com/MongoCamp/mongodb-driver/commit/c100bffd700f31ed6eb8aa327204ef289013dd4e) - **sync**: replace changed documents via upsert and honour configured maxWait *(commit by [@QuadStingray](https://github.com/QuadStingray))*
- [`f675ba0`](https://github.com/MongoCamp/mongodb-driver/commit/f675ba08e87381860c180212b221c0f26bb33326) - **jdbc**: throw SQLException from execute/executeQuery and detect _id by selected fields *(commit by [@QuadStingray](https://github.com/QuadStingray))*
- [`2b4cc4f`](https://github.com/MongoCamp/mongodb-driver/commit/2b4cc4f21ef4fe40a0e9d13335734f4bb864c41a) - **jdbc**: match qualified and case-insensitive _id selections *(commit by [@QuadStingray](https://github.com/QuadStingray))*
- [`1459a3b`](https://github.com/MongoCamp/mongodb-driver/commit/1459a3bd511728fc7f44a94af8b3d19f8305839f) - make DatabaseProvider client and caches thread-safe *(commit by [@QuadStingray](https://github.com/QuadStingray))*
- [`6debec8`](https://github.com/MongoCamp/mongodb-driver/commit/6debec8471ccb21e8c398051a9fa14242f7bec80) - fill provider caches under the client lock *(commit by [@QuadStingray](https://github.com/QuadStingray))*
- [`8c715be`](https://github.com/MongoCamp/mongodb-driver/commit/8c715beb7b7bfed05d4dee2dacf95de99315996b) - resolve MongoDAO collection lazily so DAOs survive closeClient *(commit by [@QuadStingray](https://github.com/QuadStingray))*
- [`f733667`](https://github.com/MongoCamp/mongodb-driver/commit/f733667f8d61df10184bdd63fadcd19015507edc) - **relation**: bounded thread-safe relation cache and useCache defaulting to false *(commit by [@QuadStingray](https://github.com/QuadStingray))*
- [`88ec5f6`](https://github.com/MongoCamp/mongodb-driver/commit/88ec5f64fd904e7cd05195dd79db42f1329beebe) - **relation**: separate cache keys per relationship kind *(commit by [@QuadStingray](https://github.com/QuadStingray))*
- [`e0e2a69`](https://github.com/MongoCamp/mongodb-driver/commit/e0e2a694becf934e6ae8fa2fdf7cafbbc1207a14) - **gridfs**: wait for download completion with Promise and timeout instead of busy loop *(commit by [@QuadStingray](https://github.com/QuadStingray))*
- [`fd1f84e`](https://github.com/MongoCamp/mongodb-driver/commit/fd1f84e0faf323844dd8f7470a06d861a5ff4935) - **gridfs**: open upload stream lazily, close on cancel and honour request(n) *(commit by [@QuadStingray](https://github.com/QuadStingray))*
- [`a2e8277`](https://github.com/MongoCamp/mongodb-driver/commit/a2e8277e358da05eaed8b910192db3ba85d389e8) - **gridfs**: keep GridFSStreamObservable state per subscription and drain by demand *(commit by [@QuadStingray](https://github.com/QuadStingray))*
- [`29a1743`](https://github.com/MongoCamp/mongodb-driver/commit/29a174342730a5925fa22be09616a823845cf2c0) - **gridfs**: close eager stream on early cancel and serialize request errors *(commit by [@QuadStingray](https://github.com/QuadStingray))*
- [`ad540be`](https://github.com/MongoCamp/mongodb-driver/commit/ad540beed772f7f5b2eefdd79a166b8641d1b27f) - decode full document in typed DAO change observers instead of unchecked cast *(commit by [@QuadStingray](https://github.com/QuadStingray))*
- [`a7c44ad`](https://github.com/MongoCamp/mongodb-driver/commit/a7c44add078c83028da32aceee14aefd8c773a89) - deliver decoded documents to plain change observers and share cancellation base *(commit by [@QuadStingray](https://github.com/QuadStingray))*
- [`27ad148`](https://github.com/MongoCamp/mongodb-driver/commit/27ad148c3babba562928294f8d3b7ce47b5481c3) - build fieldComparisonFilter with $expr and operator whitelist *(commit by [@QuadStingray](https://github.com/QuadStingray))*
- [`7da0d7f`](https://github.com/MongoCamp/mongodb-driver/commit/7da0d7f0cc8dcabf2cfab9fb5be7ba5e87eaabe5) - **sync**: process documents in batches to avoid oversized $in filters *(commit by [@QuadStingray](https://github.com/QuadStingray))*
- [`a8b8d64`](https://github.com/MongoCamp/mongodb-driver/commit/a8b8d649e8558eb544399097af04f187d3c15cd7) - **bson**: keep BSON types in updateDocumentValue and make converterPlugin volatile *(commit by [@QuadStingray](https://github.com/QuadStingray))*
- [`50fe926`](https://github.com/MongoCamp/mongodb-driver/commit/50fe9269a49f8525cd9c1bd6eac4787a82c21428) - propagate errors when reading indexes instead of returning an empty list *(commit by [@QuadStingray](https://github.com/QuadStingray))*
- [`df4dad4`](https://github.com/MongoCamp/mongodb-driver/commit/df4dad4381655a673fc91c6f2d33e331b259448b) - handle empty collections in columnNames and make JSON import all-or-nothing *(commit by [@QuadStingray](https://github.com/QuadStingray))*
- [`82ed87f`](https://github.com/MongoCamp/mongodb-driver/commit/82ed87f18a70d04521c1c37418fc34738cd7a997) - **sync**: implement decoders for exceptions in the sync log *(commit by [@QuadStingray](https://github.com/QuadStingray))*
- [`f8d88d8`](https://github.com/MongoCamp/mongodb-driver/commit/f8d88d821b84b1edb4f709da4ce9eee0ebb626f1) - **jdbc**: make close() idempotent as required by JDBC *(commit by [@QuadStingray](https://github.com/QuadStingray))*
- [`b572fd9`](https://github.com/MongoCamp/mongodb-driver/commit/b572fd9d668d6001da6af8e54dd4d24e19b85ba6) - close jar file systems, support http import URLs and avoid deleteOnExit leak *(commit by [@QuadStingray](https://github.com/QuadStingray))*
- [`486420e`](https://github.com/MongoCamp/mongodb-driver/commit/486420ecef3623f7ba1c7a64bbba1a78a324d7c1) - **lucene**: reject field names starting with $ and catch only non-fatal errors *(commit by [@QuadStingray](https://github.com/QuadStingray))*
- [`90db61f`](https://github.com/MongoCamp/mongodb-driver/commit/90db61f777d16e69410e8c33bbbbfb627fdf8673) - **server**: delete generated H2 temp files on shutdown *(commit by [@QuadStingray](https://github.com/QuadStingray))*
- [`a5aa10e`](https://github.com/MongoCamp/mongodb-driver/commit/a5aa10e2a4b5f47c267133991cbed5b58145db1e) - **gridfs**: respect limit in find and correct default chunk size *(commit by [@QuadStingray](https://github.com/QuadStingray))*
- [`4ff906f`](https://github.com/MongoCamp/mongodb-driver/commit/4ff906f2c3b4843208f00f8af6ebe53b7e996f0d) - **relation**: restore removed DefaultRelationCache API as deprecated *(commit by [@QuadStingray](https://github.com/QuadStingray))*
- [`b2601a0`](https://github.com/MongoCamp/mongodb-driver/commit/b2601a01488a488de89597da60a49deaf6957a79) - **sql**: let LIKE match values containing line breaks *(commit by [@QuadStingray](https://github.com/QuadStingray))*
- [`58f1070`](https://github.com/MongoCamp/mongodb-driver/commit/58f10706a9809cf9ae7a78a4386a4ca50d8f6173) - **jdbc**: default MongoPreparedStatement fetch size to 0 *(commit by [@QuadStingray](https://github.com/QuadStingray))*
- [`1e533db`](https://github.com/MongoCamp/mongodb-driver/commit/1e533db92e109946ad791d80debabdfecb2f85e8) - **sync**: add batchSize default to reference.conf *(commit by [@QuadStingray](https://github.com/QuadStingray))*
- [`d177eaa`](https://github.com/MongoCamp/mongodb-driver/commit/d177eaac96f38acf09b1c198dbb65c409dc25c3b) - **jdbc**: close the provider client without creating one *(commit by [@QuadStingray](https://github.com/QuadStingray))*
- [`4199903`](https://github.com/MongoCamp/mongodb-driver/commit/4199903fb3c7c9378ed51a652dcc8e3cba9e3461) - **jdbc**: reject double quotes in Iterable parameters *(commit by [@QuadStingray](https://github.com/QuadStingray))*
- [`d0a1705`](https://github.com/MongoCamp/mongodb-driver/commit/d0a17055d6952f20d4901c7874253c7a1c43082a) - **jdbc**: getString throws SQLException for an unknown column *(commit by [@QuadStingray](https://github.com/QuadStingray))*
- [`0dcc44a`](https://github.com/MongoCamp/mongodb-driver/commit/0dcc44ab05e3b48a381306149017cfa4d9d7d29e) - **jdbc**: no silent no-ops in MongoPreparedStatement setters and batch *(commit by [@QuadStingray](https://github.com/QuadStingray))*
- [`d7618d3`](https://github.com/MongoCamp/mongodb-driver/commit/d7618d387c8ffea079398d93b24c97a2d90f038d) - **sql**: honour the ESCAPE clause of LIKE *(commit by [@QuadStingray](https://github.com/QuadStingray))*
- [`083b51c`](https://github.com/MongoCamp/mongodb-driver/commit/083b51ccd030a46134cc8eed5fbe2458c6b7244a) - **jdbc**: keep quotes in bound parameter values and skip backtick identifiers *(commit by [@QuadStingray](https://github.com/QuadStingray))*
- [`3d2b6f1`](https://github.com/MongoCamp/mongodb-driver/commit/3d2b6f1ae20b52557440a38267165c697588e7f4) - **jdbc**: wrap DatabaseMetaData server failures in SQLException *(commit by [@QuadStingray](https://github.com/QuadStingray))*
- [`da2e305`](https://github.com/MongoCamp/mongodb-driver/commit/da2e30567ceb4d6cec8301f78757e36b1310e177) - **jdbc**: DatabaseMetaData.getURL returns the connection URL without credentials *(commit by [@QuadStingray](https://github.com/QuadStingray))*
- [`9d51f01`](https://github.com/MongoCamp/mongodb-driver/commit/9d51f01740c66897a34239a27d0bc3a8f8a7a2e4) - **jdbc**: label based ResultSet getters throw for an unknown column *(commit by [@QuadStingray](https://github.com/QuadStingray))*
- [`2a462f1`](https://github.com/MongoCamp/mongodb-driver/commit/2a462f1b08d982136747b84bcb8b00e18575f542) - **jdbc**: DatabaseMetaData.getURL drops credential bearing options *(commit by [@QuadStingray](https://github.com/QuadStingray))*
- [`0e0fd2f`](https://github.com/MongoCamp/mongodb-driver/commit/0e0fd2f64e4713450e28315299ca420733ded300) - **sql**: reject invalid LIKE ESCAPE sequences and accept a quote as escape *(commit by [@QuadStingray](https://github.com/QuadStingray))*
- [`44dcc8d`](https://github.com/MongoCamp/mongodb-driver/commit/44dcc8df43e4fe6158af004bfc8486df2f67d609) - **gridfs**: with* methods keep the settings of earlier calls *(commit by [@QuadStingray](https://github.com/QuadStingray))*
- [`b8b9158`](https://github.com/MongoCamp/mongodb-driver/commit/b8b9158331af9ce09b3c17ebc057bd992135d748) - **gridfs**: resolve the bucket from the provider on every use *(commit by [@QuadStingray](https://github.com/QuadStingray))*
- [`151d83a`](https://github.com/MongoCamp/mongodb-driver/commit/151d83aa361ed279bac6a507afed8c5fad499d3e) - **gridfs**: cancel a download that ran into the timeout *(commit by [@QuadStingray](https://github.com/QuadStingray))*
- [`bda9082`](https://github.com/MongoCamp/mongodb-driver/commit/bda9082afef78053d128e97d152754e158c137ad) - **gridfs**: keep GridFSStreamObservable lazy on copy and close the stream once *(commit by [@QuadStingray](https://github.com/QuadStingray))*
- [`3e01b24`](https://github.com/MongoCamp/mongodb-driver/commit/3e01b248fa6c9d07caf1f80d82af342708ca0d33) - **gridfs**: cancel a download without racing a running write *(commit by [@QuadStingray](https://github.com/QuadStingray))*
- [`45e4084`](https://github.com/MongoCamp/mongodb-driver/commit/45e40843bdbdd99a65a594e3a832a1cfda242002) - **gridfs**: GridFSDAO and GridFSStreamObservable cleanups *(commit by [@QuadStingray](https://github.com/QuadStingray))*
- [`0def87e`](https://github.com/MongoCamp/mongodb-driver/commit/0def87e16857034edd03f2421f0f516f725fc9a1) - **gridfs**: close the OutputStream exactly once when a cancel races a write *(commit by [@QuadStingray](https://github.com/QuadStingray))*
- [`60cb95a`](https://github.com/MongoCamp/mongodb-driver/commit/60cb95a0ad266aacc1a50676f51161cc621fd220) - **gridfs**: finish the cancel handling of GridFSStreamObserver *(commit by [@QuadStingray](https://github.com/QuadStingray))*
- [`c92d3ce`](https://github.com/MongoCamp/mongodb-driver/commit/c92d3ce257b930d0088300e236c9f3279948b505) - **stream**: catch failures of the error callback and unsubscribe exactly once *(commit by [@QuadStingray](https://github.com/QuadStingray))*
- [`4457925`](https://github.com/MongoCamp/mongodb-driver/commit/445792520bed2ac0def305ada2795bafa7dca786) - **sync**: stamp every completed batch with _lastSync *(commit by [@QuadStingray](https://github.com/QuadStingray))*
- [`f3851ee`](https://github.com/MongoCamp/mongodb-driver/commit/f3851ee49b5534b44f4ea2c19fe1691772b45a25) - **sync**: keep the stored class name when reading exceptions from the sync log *(commit by [@QuadStingray](https://github.com/QuadStingray))*
- [`fdbe8da`](https://github.com/MongoCamp/mongodb-driver/commit/fdbe8da6a710625a72bcfe5bb9d0c8e0beb4ca2f) - **sync**: align the sync log collection name fallback with reference.conf *(commit by [@QuadStingray](https://github.com/QuadStingray))*
- [`edf6190`](https://github.com/MongoCamp/mongodb-driver/commit/edf61904c2171e704e331285052cf68f5d4cf067) - **stream**: unsubscribe per subscription and state the close guarantee precisely *(commit by [@QuadStingray](https://github.com/QuadStingray))*
- [`d0d0470`](https://github.com/MongoCamp/mongodb-driver/commit/d0d04702617b2d34bb9bdc21f1825234e9cb006d) - **sync**: keep the class name of stored exceptions on rewrite, tidy batch stamping *(commit by [@QuadStingray](https://github.com/QuadStingray))*
- [`414dd2d`](https://github.com/MongoCamp/mongodb-driver/commit/414dd2db9614c8a6173ee0920e45a0361fe586df) - **transaction**: do not suppress an exception into itself when abort rethrows it *(commit by [@QuadStingray](https://github.com/QuadStingray))*
- [`44dd68f`](https://github.com/MongoCamp/mongodb-driver/commit/44dd68fd1000f3555fbbd21fe00eeb69c0a86b4b) - **bson**: copy BsonDocument and BsonArray values in updateDocumentValue *(commit by [@QuadStingray](https://github.com/QuadStingray))*
- [`66c2e0f`](https://github.com/MongoCamp/mongodb-driver/commit/66c2e0f9e48e47df3be8a4e8ff9aadcf862b95eb) - **pagination**: treat a missing facet metadata or data entry as an empty page *(commit by [@QuadStingray](https://github.com/QuadStingray))*
- [`c79b77d`](https://github.com/MongoCamp/mongodb-driver/commit/c79b77dab8e729befdd34c501a92737d103a2e73) - **lucene**: reject unsupported query types and convert boosted queries *(commit by [@QuadStingray](https://github.com/QuadStingray))*
- [`75c1afb`](https://github.com/MongoCamp/mongodb-driver/commit/75c1afb8a9d3dc9a6efb062db641306637572db0) - **lucene**: use the Filter format for the invalid field name message *(commit by [@QuadStingray](https://github.com/QuadStingray))*
- [`5bf023b`](https://github.com/MongoCamp/mongodb-driver/commit/5bf023b82f7c988ceeb63b9bb6161b27ce6ae253) - **utils**: read jar: URLs without opening a jar file system *(commit by [@QuadStingray](https://github.com/QuadStingray))*
- [`349d421`](https://github.com/MongoCamp/mongodb-driver/commit/349d421828c85bed8cea6ad1bd8bec9d013987d7) - **sync**: make StoredSyncException equality symmetric *(commit by [@QuadStingray](https://github.com/QuadStingray))*
- [`1ef5c2e`](https://github.com/MongoCamp/mongodb-driver/commit/1ef5c2e601ae66df9ae501b33b960457d734f676) - **database**: compact the collections of the given database in compactDatabase *(commit by [@QuadStingray](https://github.com/QuadStingray))*
- [`dcc6bac`](https://github.com/MongoCamp/mongodb-driver/commit/dcc6bac72608afbed7b5debc1f4e6a2914d155e8) - **lucene**: a negated match all query matches nothing *(commit by [@QuadStingray](https://github.com/QuadStingray))*
- [`2b0f700`](https://github.com/MongoCamp/mongodb-driver/commit/2b0f700e4cb07abf637852a123e4e8cc0636eb0b) - **jdbc**: getColumns rows contain the JDBC columns IS_GENERATEDCOLUMN and SCOPE_CATALOG *(commit by [@QuadStingray](https://github.com/QuadStingray))*
- [`a9fa352`](https://github.com/MongoCamp/mongodb-driver/commit/a9fa352131b947421d66d82a2406c0c1c5550503) - **jdbc**: ResultSet.findColumn throws SQLException for an unknown column *(commit by [@QuadStingray](https://github.com/QuadStingray))*
- [`beb61ec`](https://github.com/MongoCamp/mongodb-driver/commit/beb61ec1b939e18ded45568ca64e03286590795e) - **jdbc**: text readers of ResultSet check the column label and read the value *(commit by [@QuadStingray](https://github.com/QuadStingray))*
- [`b6c37f6`](https://github.com/MongoCamp/mongodb-driver/commit/b6c37f65db2e31e6a8085fb5cd9584b5484685ad) - **gridfs**: GridFSStreamObservable lets fatal errors of a subscriber propagate *(commit by [@QuadStingray](https://github.com/QuadStingray))*
- [`b1b1cf2`](https://github.com/MongoCamp/mongodb-driver/commit/b1b1cf259c9e94a61f96ae3970f1627147d874d4) - **gridfs**: GridFSStreamObserver closes the stream before done fails *(commit by [@QuadStingray](https://github.com/QuadStingray))*
- [`0164671`](https://github.com/MongoCamp/mongodb-driver/commit/0164671ebbe0ed3a2499ebc4e86400182802976c) - **lucene**: a FILTER clause of a BooleanQuery is converted like MUST *(commit by [@QuadStingray](https://github.com/QuadStingray))*
- [`0f4aba2`](https://github.com/MongoCamp/mongodb-driver/commit/0f4aba29a69812c5b0569ce31684b8170e2cc2bb) - **jdbc**: keep the misspelled SCOPE_CATLOG column as an alias *(commit by [@QuadStingray](https://github.com/QuadStingray))*
- [`6cce845`](https://github.com/MongoCamp/mongodb-driver/commit/6cce845487ef758356bc8d24682d39186caf5725) - **jdbc**: strip user-info with / or @ in the password from getURL *(commit by [@QuadStingray](https://github.com/QuadStingray))*
- [`1992db0`](https://github.com/MongoCamp/mongodb-driver/commit/1992db0e33e15f43a044c269caf7d94060e6fc8b) - **jdbc**: keep credentials out of getURL for # in the password and @ in the path *(commit by [@QuadStingray](https://github.com/QuadStingray))*
- [`4fbdafe`](https://github.com/MongoCamp/mongodb-driver/commit/4fbdafeca2fb5d204cec38f54c3f375a3331e12a) - **jdbc**: build getURL from the parsed connection string *(commit by [@QuadStingray](https://github.com/QuadStingray))*
- [`25bea16`](https://github.com/MongoCamp/mongodb-driver/commit/25bea16bc596f07df7c53a4bea86ee520345efed) - **jdbc**: keep socket hosts and reserved characters encoded in getURL *(commit by [@QuadStingray](https://github.com/QuadStingray))*
- [`de397a4`](https://github.com/MongoCamp/mongodb-driver/commit/de397a45cb5e121b5e47c229b5d146ec6c964fdd) - **gridfs**: wait without limit in download overloads without maxWait *(commit by [@QuadStingray](https://github.com/QuadStingray))*
- [`d899056`](https://github.com/MongoCamp/mongodb-driver/commit/d899056861c27185a980137cfdf0674037499dfc) - **jdbc**: reject statements after Connection.close() *(commit by [@QuadStingray](https://github.com/QuadStingray))*
- [`ab4ae73`](https://github.com/MongoCamp/mongodb-driver/commit/ab4ae73be2ea63406b364b0604694df74a661159) - **sync**: support custom idColumnName and non-ObjectId id columns *(commit by [@QuadStingray](https://github.com/QuadStingray))*
- [`40b7cfe`](https://github.com/MongoCamp/mongodb-driver/commit/40b7cfe157c966e2f4df0d6cb62d6340f6585d6a) - **jdbc**: close metadata, result sets and statements together with the connection *(commit by [@QuadStingray](https://github.com/QuadStingray))*
- [`65dd1c5`](https://github.com/MongoCamp/mongodb-driver/commit/65dd1c5a8385f6f6451933adb1bd7277f0efc864) - **sync**: keep the source _id of new documents with a custom idColumnName *(commit by [@QuadStingray](https://github.com/QuadStingray))*
- [`1c8e52f`](https://github.com/MongoCamp/mongodb-driver/commit/1c8e52ffdec5ea49945ec607683c8dec8ed000de) - **sync**: match numeric id columns across Int32 and Int64 *(commit by [@QuadStingray](https://github.com/QuadStingray))*
- [`7db9af9`](https://github.com/MongoCamp/mongodb-driver/commit/7db9af93ef62e7d133a7ae42eecc2a02c84ba43b) - **jdbc**: isValid returns false on a closed connection *(commit by [@QuadStingray](https://github.com/QuadStingray))*
- [`724d067`](https://github.com/MongoCamp/mongodb-driver/commit/724d06731545993f8f4bd6786829cdf4fe4f4e41) - **jdbc**: keep _id in results for SELECT * and table.* *(commit by [@QuadStingray](https://github.com/QuadStingray))*
- [`30a72c4`](https://github.com/MongoCamp/mongodb-driver/commit/30a72c479460eba8228222635c3b927ce9028088) - **jdbc**: check the column label in all ResultSet getters *(commit by [@QuadStingray](https://github.com/QuadStingray))*
- [`d01d856`](https://github.com/MongoCamp/mongodb-driver/commit/d01d85637ac4ef9940f73f78dee72e81dbdc5910) - **jdbc**: bind java.util.Collection and arrays like Scala Iterables in setObject *(commit by [@QuadStingray](https://github.com/QuadStingray))*
- [`1bc8ef7`](https://github.com/MongoCamp/mongodb-driver/commit/1bc8ef73cfc3dc72efa7a41d205f5097cd57ca69) - **jdbc**: treat DatabaseMetaData patterns as JDBC SQL patterns and accept null *(commit by [@QuadStingray](https://github.com/QuadStingray))*
- [`8dfcdf1`](https://github.com/MongoCamp/mongodb-driver/commit/8dfcdf167f1f5ff0d2c7c7ac2953eb8dc9588771) - **jdbc**: encode + in database and collection names of getURL *(commit by [@QuadStingray](https://github.com/QuadStingray))*
- [`b0f3928`](https://github.com/MongoCamp/mongodb-driver/commit/b0f3928e84988e0b8c6344845a3237814e9a3058) - **jdbc**: return null from getBlob, getURL and typed getObject for NULL values *(commit by [@QuadStingray](https://github.com/QuadStingray))*
- [`24f9007`](https://github.com/MongoCamp/mongodb-driver/commit/24f900727f8961394bfb7a1e7d19442a27c0f52e) - **sql**: expand table.* in a select list instead of projecting a literal p.* field *(commit by [@QuadStingray](https://github.com/QuadStingray))*
- [`09ed858`](https://github.com/MongoCamp/mongodb-driver/commit/09ed85896000102697c5014f3c97ded7137e1ee9) - **jdbc**: encode a space in the collection name of getURL *(commit by [@QuadStingray](https://github.com/QuadStingray))*
- [`275c907`](https://github.com/MongoCamp/mongodb-driver/commit/275c907c00a20ce0208168400359654bb9972393) - **relation**: include provider and element type in the relation cache key *(commit by [@QuadStingray](https://github.com/QuadStingray))*
- [`e38841c`](https://github.com/MongoCamp/mongodb-driver/commit/e38841c28932b000999cc0160ba8904deacef4f2) - **bson**: treat a null parent like a missing key in updateDocumentValue *(commit by [@QuadStingray](https://github.com/QuadStingray))*
- [`1e4e753`](https://github.com/MongoCamp/mongodb-driver/commit/1e4e7534b65d48f4a69beba0bf99ba0a99154758) - **gridfs**: reject a non-positive bufferSize *(commit by [@QuadStingray](https://github.com/QuadStingray))*
- [`6fc0863`](https://github.com/MongoCamp/mongodb-driver/commit/6fc0863bf3df4621e5f86f6be6b860cd41d6eb69) - **jdbc**: parse the connection string in getURL without DNS lookups *(commit by [@QuadStingray](https://github.com/QuadStingray))*
- [`9ffb7b4`](https://github.com/MongoCamp/mongodb-driver/commit/9ffb7b4dcb868fefd9c99125ee926226bab8c17b) - **relation**: use a unique provider id instead of identityHashCode in the cache key *(commit by [@QuadStingray](https://github.com/QuadStingray))*
- [`7dec1c0`](https://github.com/MongoCamp/mongodb-driver/commit/7dec1c083f98f3e42369d995649138a1c3a8523c) - **sql**: name the unsupported expression in the LIKE error *(commit by [@QuadStingray](https://github.com/QuadStingray))*
- [`a6b85a5`](https://github.com/MongoCamp/mongodb-driver/commit/a6b85a5301ebb4887e270a4c4a214d8bb3f450fb) - **sql**: report SQL lexer errors as SQLException *(commit by [@QuadStingray](https://github.com/QuadStingray))*
- [`64ce9af`](https://github.com/MongoCamp/mongodb-driver/commit/64ce9afc3ba1bce5a22f498cd4a1cbbd0f04dba8) - **gridfs**: unsubscribe after the first failing write of a download *(commit by [@QuadStingray](https://github.com/QuadStingray))*
- [`a0fb256`](https://github.com/MongoCamp/mongodb-driver/commit/a0fb256ddab16572ae2780a05f50a4db86067321) - **sync**: match a Decimal128 negative zero id like zero; pin LIKE and SRV URL edge cases *(commit by [@QuadStingray](https://github.com/QuadStingray))*
- [`9d1540d`](https://github.com/MongoCamp/mongodb-driver/commit/9d1540db015bf1b7d1d8de2f0a405e637893dca3) - **jdbc**: render nested Java collections, maps and arrays in setObject like Scala values *(commit by [@QuadStingray](https://github.com/QuadStingray))*
- [`8195de9`](https://github.com/MongoCamp/mongodb-driver/commit/8195de96a1cfc358e1a014bdbc29c4d4427cfec7) - **gridfs**: guard unsubscribe failures and close the stream before done fails on a write error *(commit by [@QuadStingray](https://github.com/QuadStingray))*
- [`d00ed78`](https://github.com/MongoCamp/mongodb-driver/commit/d00ed78fd4780e58d8747cbe05ee21bb3e9453ac) - **sync**: match Double and Decimal128 NaN and Infinity ids *(commit by [@QuadStingray](https://github.com/QuadStingray))*
- [`34679cf`](https://github.com/MongoCamp/mongodb-driver/commit/34679cfc4ec45f3cbdebdb72e0fb5c23a1e8a47e) - **jdbc**: bind maps in setObject as JSON objects and reject cyclic, too deep or ambiguous values *(commit by [@QuadStingray](https://github.com/QuadStingray))*
- [`a20a048`](https://github.com/MongoCamp/mongodb-driver/commit/a20a0489aff2a3aef1dce91c3288a635dca532e1) - **gridfs**: guard the unsubscribe of a download cancelled before subscription *(commit by [@QuadStingray](https://github.com/QuadStingray))*
- [`8eca958`](https://github.com/MongoCamp/mongodb-driver/commit/8eca958c68c804691a0d0b21d7468d99f30acf26) - **jdbc**: expand table.* to its own fields, apply aliases next to * and match column count and labels *(commit by [@QuadStingray](https://github.com/QuadStingray))*
- [`2cfae09`](https://github.com/MongoCamp/mongodb-driver/commit/2cfae09cadbe3d1a7b3dd3d1ea9835ff28b47137) - **jdbc**: build select lists with * in select order, reject ambiguous labels and read qualified and nested columns *(commit by [@QuadStingray](https://github.com/QuadStingray))*
- [`551da28`](https://github.com/MongoCamp/mongodb-driver/commit/551da2812300b80b818c7761a4abb699739abb42) - **sql**: resolve unaliased tables in joins and qualified GROUP BY keys *(commit by [@QuadStingray](https://github.com/QuadStingray))*
- [`68191c0`](https://github.com/MongoCamp/mongodb-driver/commit/68191c0537b6cabfa291f6b3c7bf7ca1e7d44e07) - **jdbc**: read unqualified columns from the merged row, reject the table name after an alias and keep nested label values out of written rows *(commit by [@QuadStingray](https://github.com/QuadStingray))*
- [`80131f2`](https://github.com/MongoCamp/mongodb-driver/commit/80131f2ee712fdd78b501c54e7769687b07c4b7e) - **sql**: resolve column names with one rule in every clause *(commit by [@QuadStingray](https://github.com/QuadStingray))*
- [`dcb19ab`](https://github.com/MongoCamp/mongodb-driver/commit/dcb19ab47eaa358d6a36d1062f7c1edf0c182a39) - **sql**: resolve DISTINCT, comma joins and aggregates with the column rule, ORDER BY and HAVING by select alias *(commit by [@QuadStingray](https://github.com/QuadStingray))*
- [`7e2b723`](https://github.com/MongoCamp/mongodb-driver/commit/7e2b723be585478d6dc8f7c1d419db545cb58f60) - **sql**: rename dotted aggregate labels in Scala for MongoDB 4.4 and support DISTINCT with GROUP BY over unselected keys *(commit by [@QuadStingray](https://github.com/QuadStingray))*
- [`9e6142a`](https://github.com/MongoCamp/mongodb-driver/commit/9e6142ac457789d95234d0673be66daf497ce292) - **sql**: reject ORDER BY on an unselected column with DISTINCT *(commit by [@QuadStingray](https://github.com/QuadStingray))*
- [`f516434`](https://github.com/MongoCamp/mongodb-driver/commit/f51643406b4d6372c1991f5026c3516ed73bf070) - **jdbc**: treat a backslash before other characters as literal in metadata patterns *(commit by [@QuadStingray](https://github.com/QuadStingray))*
- [`98dee49`](https://github.com/MongoCamp/mongodb-driver/commit/98dee4946be9a8a82761d2140cf94b173240a2e1) - **relation**: make the provider relation id a random UUID that is renewed on deserialization *(commit by [@QuadStingray](https://github.com/QuadStingray))*
- [`a4340e7`](https://github.com/MongoCamp/mongodb-driver/commit/a4340e708581360c00b7f731cef8bf30ec09a4c2) - **jdbc**: return no row for an empty grouped result and count 0 for an empty aggregate *(commit by [@QuadStingray](https://github.com/QuadStingray))*
- [`26e6df7`](https://github.com/MongoCamp/mongodb-driver/commit/26e6df7a333e5fbcd75472e577d1536dad2ca3e7) - **jdbc**: limit the server only after an explicit setQueryTimeout *(commit by [@QuadStingray](https://github.com/QuadStingray))*
- [`dd7e8ab`](https://github.com/MongoCamp/mongodb-driver/commit/dd7e8ab77abd9cccdaf00bfdd5cb34deb1d8e1ed) - **jdbc**: report the MongoDB server version from getDatabaseMajorVersion and getDatabaseMinorVersion *(commit by [@QuadStingray](https://github.com/QuadStingray))*
- [`43a7b1f`](https://github.com/MongoCamp/mongodb-driver/commit/43a7b1ff7371153f0df51a6cd0d380da4277db44) - **sql**: return no row for HAVING without GROUP BY and reject non-aggregate functions after grouping *(commit by [@QuadStingray](https://github.com/QuadStingray))*
- [`dfca4b9`](https://github.com/MongoCamp/mongodb-driver/commit/dfca4b989710273fc21d79a648c3555fb8a24b14) - **jdbc**: cache the server buildInfo per connection and wrap version errors in SQLException *(commit by [@QuadStingray](https://github.com/QuadStingray))*
- [`a015090`](https://github.com/MongoCamp/mongodb-driver/commit/a015090cd73068114cd542ad44e9faea86ba79c8) - **sql**: reject unresolvable ORDER BY and HAVING expressions in grouped queries, evaluate HAVING over an empty aggregate *(commit by [@QuadStingray](https://github.com/QuadStingray))*
- [`8598e1f`](https://github.com/MongoCamp/mongodb-driver/commit/8598e1f98a993d28e6804dda55e59a5c3f44f1ab) - **jdbc**: throw SQLException when buildInfo has no version string *(commit by [@QuadStingray](https://github.com/QuadStingray))*
- [`789ea62`](https://github.com/MongoCamp/mongodb-driver/commit/789ea6292abe28002a32bdee0ccf10cb8cb112c9) - **sql**: reject plain columns that are no group key in ORDER BY and HAVING of grouped queries *(commit by [@QuadStingray](https://github.com/QuadStingray))*
- [`57e3021`](https://github.com/MongoCamp/mongodb-driver/commit/57e3021279c63564e485bb6d50a092a6a16d1399) - **jdbc**: list the columns of SELECT * in document order *(commit by [@QuadStingray](https://github.com/QuadStingray))*
- [`a844b92`](https://github.com/MongoCamp/mongodb-driver/commit/a844b92537b32324146d8671bf6178d5e535adbe) - **jdbc**: list the columns of the DatabaseMetaData result sets in JDBC order *(commit by [@QuadStingray](https://github.com/QuadStingray))*
- [`85fbbeb`](https://github.com/MongoCamp/mongodb-driver/commit/85fbbeb02d2f6e313387b4d2e4afa3d8b07a9df3) - **jdbc**: return an integer PRECISION from getTypeInfo and number ORDINAL_POSITION from 1 *(commit by [@QuadStingray](https://github.com/QuadStingray))*
- [`096a051`](https://github.com/MongoCamp/mongodb-driver/commit/096a05192554d437bf14eb57f7c11fd1cabfbd3c) - **jdbc**: return the JDBC types from getIndexInfo and number KEY_SEQ of getPrimaryKeys from 1 *(commit by [@QuadStingray](https://github.com/QuadStingray))*
- [`fd68cc6`](https://github.com/MongoCamp/mongodb-driver/commit/fd68cc601d45159b0463741c2b194835ef948e14) - **jdbc**: make the DatabaseMetaData index, key, table and column results follow the JDBC javadoc *(commit by [@QuadStingray](https://github.com/QuadStingray))*
- [`5d1dfa2`](https://github.com/MongoCamp/mongodb-driver/commit/5d1dfa251cbce54a919cd625ffc32a65a39707d5) - **jdbc**: read Int64 and Decimal128 columns exactly in getLong and getBigDecimal *(commit by [@QuadStingray](https://github.com/QuadStingray))*
- [`fa7085a`](https://github.com/MongoCamp/mongodb-driver/commit/fa7085a9ee1c360f22845f9ea883c5c96f0fdb03) - **schema**: give every schema analysis its own field buffer *(commit by [@QuadStingray](https://github.com/QuadStingray))*
- [`e45886c`](https://github.com/MongoCamp/mongodb-driver/commit/e45886c5b27399362b471bce99f095a268cce057) - **schema**: compute percentageOfAnalysed without integer division *(commit by [@QuadStingray](https://github.com/QuadStingray))*
- [`b7e2f3a`](https://github.com/MongoCamp/mongodb-driver/commit/b7e2f3a082d682b60fe815dc754b2ce680e20216) - **bson**: skip lazy vals and compiler-generated fields when converting objects *(commit by [@QuadStingray](https://github.com/QuadStingray))*
- [`1f5fe4f`](https://github.com/MongoCamp/mongodb-driver/commit/1f5fe4fe9e1ae5dee29596d342ac08c54a5a89a3) - **json**: encode a Document as a JSON object and convert documents in nested arrays *(commit by [@QuadStingray](https://github.com/QuadStingray))*
- [`c258309`](https://github.com/MongoCamp/mongodb-driver/commit/c2583097b01aef63c2e7600c9f069e5d1643aeda) - **dao**: signal an exception of the import observer as onError *(commit by [@QuadStingray](https://github.com/QuadStingray))*
- [`289574e`](https://github.com/MongoCamp/mongodb-driver/commit/289574ec8354a9e11cc24bb1b753aea2c74be16c) - **json**: encode raw BSON values and java collections as JSON instead of their toString *(commit by [@QuadStingray](https://github.com/QuadStingray))*
- [`e38772e`](https://github.com/MongoCamp/mongodb-driver/commit/e38772ecf79e7647d4bd86d414fef33785eb4cef) - **bson**: read a Decimal128 negative zero as a zero BigDecimal instead of throwing *(commit by [@QuadStingray](https://github.com/QuadStingray))*
- [`c477669`](https://github.com/MongoCamp/mongodb-driver/commit/c477669bd4c2a66dce6528649f604a49dbd72ab2) - **jdbc**: keep the scale and the exact value of a Decimal128 in getBigDecimal *(commit by [@QuadStingray](https://github.com/QuadStingray))*
- [`c5e5e29`](https://github.com/MongoCamp/mongodb-driver/commit/c5e5e29f914698071399dc67e110091b36b49750) - **json**: decode Document fields from JSON objects in typed reads *(commit by [@QuadStingray](https://github.com/QuadStingray))*
- [`d5ffe63`](https://github.com/MongoCamp/mongodb-driver/commit/d5ffe63cb3f51ef40c9807334f4730e007173cec) - **jdbc**: bind a Document parameter as a JSON object *(commit by [@QuadStingray](https://github.com/QuadStingray))*
- [`e730f5b`](https://github.com/MongoCamp/mongodb-driver/commit/e730f5b31c74e79ff3c92adf3e2e83f09020f293) - **sql**: keep the sign of negative numbers *(commit by [@QuadStingray](https://github.com/QuadStingray))*
- [`89ffef3`](https://github.com/MongoCamp/mongodb-driver/commit/89ffef36ac8504637ed5612cb95e4b17f5fa7073) - **sql**: keep the column order of an INSERT in the stored document *(commit by [@QuadStingray](https://github.com/QuadStingray))*
- [`9b5b0d7`](https://github.com/MongoCamp/mongodb-driver/commit/9b5b0d7d0b47c1ddeac3cbd4686aaf5efd875a81) - **sql**: evaluate CONCAT of literals in WHERE *(commit by [@QuadStingray](https://github.com/QuadStingray))*
- [`c833fe6`](https://github.com/MongoCamp/mongodb-driver/commit/c833fe6012996a8c9f8b952e93202e2b88212e7d) - **sql**: write nested fields in UPDATE SET *(commit by [@QuadStingray](https://github.com/QuadStingray))*
- [`de31218`](https://github.com/MongoCamp/mongodb-driver/commit/de312183f39123e216d35875c954abe865befb53) - **sql**: resolve the table qualifier in the WHERE of UPDATE and DELETE *(commit by [@QuadStingray](https://github.com/QuadStingray))*
- [`a703219`](https://github.com/MongoCamp/mongodb-driver/commit/a70321956ade1a9f1dd5771ef57471def2112165) - **sql**: resolve the columns of INSERT as field paths *(commit by [@QuadStingray](https://github.com/QuadStingray))*
- [`ab5d496`](https://github.com/MongoCamp/mongodb-driver/commit/ab5d49611feb02f55c6919de0a383df3b61dc3ee) - **sql**: unescape doubled quotes in quoted names, collections and labels *(commit by [@QuadStingray](https://github.com/QuadStingray))*
- [`b78af03`](https://github.com/MongoCamp/mongodb-driver/commit/b78af03b0c0711f3b8ce1641a140a23565fbdaac) - **sql**: reject literals on the left side of WHERE, check field paths and keep names exact *(commit by [@QuadStingray](https://github.com/QuadStingray))*
- [`3543b0c`](https://github.com/MongoCamp/mongodb-driver/commit/3543b0c17a35a0f5ca4710cf03cd7972a7865f19) - **sql**: fold comparisons of two literals in WHERE into a constant condition *(commit by [@QuadStingray](https://github.com/QuadStingray))*
- [`3bf2090`](https://github.com/MongoCamp/mongodb-driver/commit/3bf20903c44f0d8c321c133a366dc22895ca3220) - **sql**: treat column case in duplicate labels and reject signed numbers in ORDER BY *(commit by [@QuadStingray](https://github.com/QuadStingray))*
- [`56f4d06`](https://github.com/MongoCamp/mongodb-driver/commit/56f4d0609d537a14d317e4842b0b1bb5291e8008) - **sql**: render arrays and documents in CONCAT as the same JSON text on every server version *(commit by [@QuadStingray](https://github.com/QuadStingray))*
- [`d5a16b4`](https://github.com/MongoCamp/mongodb-driver/commit/d5a16b465aec25a4ce37510da38ee6bb62e289f8) - **bson**: convert Decimal128 and other BSON type values instead of reflecting their fields *(commit by [@QuadStingray](https://github.com/QuadStingray))*
- [`9b1b312`](https://github.com/MongoCamp/mongodb-driver/commit/9b1b312ece092854bdcad0a61e56777a9979f162) - **sql**: convert double literals in text functions on the server *(commit by [@QuadStingray](https://github.com/QuadStingray))*
- [`cb50d7d`](https://github.com/MongoCamp/mongodb-driver/commit/cb50d7d129dd815059e7c6020663b2508acedd99) - **bson**: convert a CodeWithScope without scope and keep the binary subtype *(commit by [@QuadStingray](https://github.com/QuadStingray))*
- [`3586241`](https://github.com/MongoCamp/mongodb-driver/commit/3586241723ef2b0f5d51a01d348b9d927465a6ba) - **sql**: exclude the bounds in NOT BETWEEN and negate compound conditions with $nor *(commit by [@QuadStingray](https://github.com/QuadStingray))*
- [`0744621`](https://github.com/MongoCamp/mongodb-driver/commit/074462196f55686d2f8ac1eeecf627f66189755b) - **jdbc**: bind parameters safely, store NaN and the infinities as BSON doubles *(commit by [@QuadStingray](https://github.com/QuadStingray))*
- [`f790747`](https://github.com/MongoCamp/mongodb-driver/commit/f790747c57ceb7b012929df3105b3f0dd62eafa8) - **jdbc**: wrap negative bound numbers in parentheses *(commit by [@QuadStingray](https://github.com/QuadStingray))*
- [`cbe6072`](https://github.com/MongoCamp/mongodb-driver/commit/cbe60727634c173f42fe007283410814a1d4c6d8) - **jdbc**: keep the client on a new ApplicationName and return only real client info keys *(commit by [@QuadStingray](https://github.com/QuadStingray))*
- [`dde4a46`](https://github.com/MongoCamp/mongodb-driver/commit/dde4a468d00ce7937e5fe04378357d1da6340de0) - **jdbc**: return false from execute for updates and compare statements by identity *(commit by [@QuadStingray](https://github.com/QuadStingray))*
- [`0d20572`](https://github.com/MongoCamp/mongodb-driver/commit/0d205726560f7d9c1f6a8809dd49f795cca43e52) - **jdbc**: convert getObject to the requested class and map driver errors to SQLException *(commit by [@QuadStingray](https://github.com/QuadStingray))*
- [`d5360f6`](https://github.com/MongoCamp/mongodb-driver/commit/d5360f69cc6f992d18590b1fc82b3be4e14bf248) - **jdbc**: build metadata for empty results *(commit by [@QuadStingray](https://github.com/QuadStingray))*
- [`a84f4b6`](https://github.com/MongoCamp/mongodb-driver/commit/a84f4b68b66aa31bb0bc47e91f99fd3ed72d0a1d) - **jdbc**: bind BigDecimal and BigInteger parameters as Decimal128 *(commit by [@QuadStingray](https://github.com/QuadStingray))*
- [`2107b34`](https://github.com/MongoCamp/mongodb-driver/commit/2107b34420fd7c25bb9ec7fde65be150dd605ff5) - **dao**: resolve the database name like the collection *(commit by [@QuadStingray](https://github.com/QuadStingray))*
- [`4197df1`](https://github.com/MongoCamp/mongodb-driver/commit/4197df1455f43c0e35f76f66a1dee1fa08fa4e39) - **jdbc**: parse prepared statements with bound values without the parse cache *(commit by [@QuadStingray](https://github.com/QuadStingray))*
- [`795d0c8`](https://github.com/MongoCamp/mongodb-driver/commit/795d0c8774f7000e62827213de103054e0fbdd98) - **jdbc**: release the rows when a result set or its statement closes *(commit by [@QuadStingray](https://github.com/QuadStingray))*
- [`25659cf`](https://github.com/MongoCamp/mongodb-driver/commit/25659cfab432413fa2f7338dbac0acbff7f132c1) - **config**: keep the application name of custom client settings *(commit by [@QuadStingray](https://github.com/QuadStingray))*
- [`9ee34a3`](https://github.com/MongoCamp/mongodb-driver/commit/9ee34a323a22052864a0dbc7ea3d3db64a652299) - **jdbc**: validate client info and convert primitive and document types in getObject *(commit by [@QuadStingray](https://github.com/QuadStingray))*
- [`035f69e`](https://github.com/MongoCamp/mongodb-driver/commit/035f69ef1759c9ba057cb4cab78d4d3b0fcbed09) - **jdbc**: bind Decimal128 parameters as Decimal128 and return rows from SHOW and EXECUTE *(commit by [@QuadStingray](https://github.com/QuadStingray))*
- [`b58b196`](https://github.com/MongoCamp/mongodb-driver/commit/b58b1963167a2615d532a9c33e40f9d978fc1746) - **relation**: resolve relation cache ids per call and key them by value type *(commit by [@QuadStingray](https://github.com/QuadStingray))*
- [`468e9c0`](https://github.com/MongoCamp/mongodb-driver/commit/468e9c036d80d8b2cbc827dc86fe64ae264a0784) - **gridfs**: resolve the database name like the bucket *(commit by [@QuadStingray](https://github.com/QuadStingray))*
- [`1628f3f`](https://github.com/MongoCamp/mongodb-driver/commit/1628f3facb46312d8baeed5055b5083d4acebc23) - **jdbc**: release metadata and rows on close and close the previous result set on re-execute *(commit by [@QuadStingray](https://github.com/QuadStingray))*
- [`cdde573`](https://github.com/MongoCamp/mongodb-driver/commit/cdde5734a9b54147f2c999412671a5107ecc973b) - **lucene**: collapse wildcard runs and limit wildcard terms *(commit by [@QuadStingray](https://github.com/QuadStingray))*
- [`f27dc98`](https://github.com/MongoCamp/mongodb-driver/commit/f27dc9871e96491969032e99f36e1fe912a823b8) - **jdbc**: read fields that appear after the first streamed batch *(commit by [@QuadStingray](https://github.com/QuadStingray))*
- [`d4cd5bc`](https://github.com/MongoCamp/mongodb-driver/commit/d4cd5bc2a3f9c01a38520e7f7639b87d3e5ec3a3) - **sql**: flatten AND and OR chains and turn deep nesting into an error *(commit by [@QuadStingray](https://github.com/QuadStingray))*
- [`96520db`](https://github.com/MongoCamp/mongodb-driver/commit/96520dbf3967bf4bbeb593623db82deb8be173a6) - **sql**: reject SQL nested deeper than 200 parentheses before parsing *(commit by [@QuadStingray](https://github.com/QuadStingray))*
- [`1557620`](https://github.com/MongoCamp/mongodb-driver/commit/15576203c17f328f6cd83b303506e7ff6116aea3) - **relation**: share the cache key between lookup and removal and accept null values *(commit by [@QuadStingray](https://github.com/QuadStingray))*
- [`3074e8e`](https://github.com/MongoCamp/mongodb-driver/commit/3074e8e1a987ca761d07e910cfddc2f895d880dd) - **jdbc**: cache statements whose parameters are all placeholders *(commit by [@QuadStingray](https://github.com/QuadStingray))*
- [`1a45664`](https://github.com/MongoCamp/mongodb-driver/commit/1a4566416e6e27ba85df4b81a56e13f39f67c56a) - **config**: let a non-default application name win over custom client settings *(commit by [@QuadStingray](https://github.com/QuadStingray))*
- [`42cac29`](https://github.com/MongoCamp/mongodb-driver/commit/42cac29855c019c4fb5afae4446805737c44d614) - **jdbc**: validate client info first, close safely and reject unsupported getMoreResults modes *(commit by [@QuadStingray](https://github.com/QuadStingray))*
- [`24a6abb`](https://github.com/MongoCamp/mongodb-driver/commit/24a6abb86357a11df9915eec7a686370cca20fc4) - **sql**: return no rows for LIMIT 0 and ignore redundant parentheses in the WHERE depth *(commit by [@QuadStingray](https://github.com/QuadStingray))*
- [`8536b9c`](https://github.com/MongoCamp/mongodb-driver/commit/8536b9c34dd707bd6e19539607f0fcd8874ffed2) - **jdbc**: throw SQLException without a current row and return the producing statement *(commit by [@QuadStingray](https://github.com/QuadStingray))*
- [`7137772`](https://github.com/MongoCamp/mongodb-driver/commit/713777284aedbbac86791d967167757633a55263) - **jdbc**: store byte arrays as BSON binary and accept null in setBytes and setURL *(commit by [@QuadStingray](https://github.com/QuadStingray))*
- [`358220a`](https://github.com/MongoCamp/mongodb-driver/commit/358220a57deda47acd00dd452374a4f0ad26a645) - **sql**: build prefix LIKE regexes without a trailing wildcard and limit LIKE wildcards *(commit by [@QuadStingray](https://github.com/QuadStingray))*
- [`c955048`](https://github.com/MongoCamp/mongodb-driver/commit/c95504816c7f1c187d48b810a9bf9dade20e0480) - **jdbc**: never open a new client after the connection was closed *(commit by [@QuadStingray](https://github.com/QuadStingray))*
- [`56e5dcb`](https://github.com/MongoCamp/mongodb-driver/commit/56e5dcb6acb8a67571328b5bba79c49f773b32b5) - **sql**: count parentheses with the parser's tokens and require integral LIMIT literals *(commit by [@QuadStingray](https://github.com/QuadStingray))*
- [`602e85a`](https://github.com/MongoCamp/mongodb-driver/commit/602e85a8ad6e288292dc21a25bceb4e28a173fde) - **jdbc**: report unknown columns of fully loaded result sets *(commit by [@QuadStingray](https://github.com/QuadStingray))*
- [`54e090e`](https://github.com/MongoCamp/mongodb-driver/commit/54e090e165aa702eb5e4466738c74485cb29977f) - **server**: clean up the temporary store when the local server cannot bind *(commit by [@QuadStingray](https://github.com/QuadStingray))*
- [`2667488`](https://github.com/MongoCamp/mongodb-driver/commit/2667488d3a5d10565741a63696873bd091eaf9b4) - **dao**: report deeply nested import lines as invalid *(commit by [@QuadStingray](https://github.com/QuadStingray))*
- [`b137d65`](https://github.com/MongoCamp/mongodb-driver/commit/b137d65410818daba229be901a696b75536ec4b7) - **json**: encode maps with non-string keys *(commit by [@QuadStingray](https://github.com/QuadStingray))*
- [`26429b6`](https://github.com/MongoCamp/mongodb-driver/commit/26429b614b51e291e5a11caf8c341b28de242952) - **gridfs**: compare GridFS stream observers by identity and close streams on the I/O thread *(commit by [@QuadStingray](https://github.com/QuadStingray))*
- [`369516c`](https://github.com/MongoCamp/mongodb-driver/commit/369516cab07e9116b41c451e3fcb534b0cdfd047) - **gridfs**: limit the GridFS I/O threads and set their class loader *(commit by [@QuadStingray](https://github.com/QuadStingray))*
- [`44d1ce5`](https://github.com/MongoCamp/mongodb-driver/commit/44d1ce5b926ab0b408d258ce6cf28a1051b8550f) - **stream**: cancel every subscription of a change observer and report decode errors separately *(commit by [@QuadStingray](https://github.com/QuadStingray))*
- [`a53310f`](https://github.com/MongoCamp/mongodb-driver/commit/a53310faec561cf8dd870c81bc3c9a1431281829) - **gridfs**: keep the I/O pool unbounded by default and close a cancelled upload at once *(commit by [@QuadStingray](https://github.com/QuadStingray))*
- [`35b7904`](https://github.com/MongoCamp/mongodb-driver/commit/35b790476831d75127f7865890d3dde632098068) - serializable Secret, local server cleanup and change observer subscription bookkeeping *(commit by [@QuadStingray](https://github.com/QuadStingray))*
- [`1dc46fa`](https://github.com/MongoCamp/mongodb-driver/commit/1dc46fab283fb9dd005b1872b0e16dd88d13be50) - **jdbc**: read binary values as a number list and copy bound byte arrays *(commit by [@QuadStingray](https://github.com/QuadStingray))*
- [`8b48002`](https://github.com/MongoCamp/mongodb-driver/commit/8b480021ebb5e26eeb15983d2472ae386d893c2f) - **sql**: count only percent wildcards, anchor LIKE with \z and accept whole decimal LIMIT *(commit by [@QuadStingray](https://github.com/QuadStingray))*
- [`f60f6fd`](https://github.com/MongoCamp/mongodb-driver/commit/f60f6fd0e443ff3e40cefa128de3e9e596e211c6) - **sql**: reject SQL with many unterminated brackets before lexing *(commit by [@QuadStingray](https://github.com/QuadStingray))*
- [`df21ce0`](https://github.com/MongoCamp/mongodb-driver/commit/df21ce0b89ec1c266f1e5879d34c6ff85900b768) - **schema**: report a missing sampled document count as 0 instead of -1 *(commit by [@QuadStingray](https://github.com/QuadStingray))*
- [`7b79aa7`](https://github.com/MongoCamp/mongodb-driver/commit/7b79aa72355791b4ec5f2bb3392d7ab3c0e2486d) - **jdbc**: round getBigDecimal with a scale half up and share the client wait grace *(commit by [@QuadStingray](https://github.com/QuadStingray))*
- [`9768c43`](https://github.com/MongoCamp/mongodb-driver/commit/9768c43db5eb3459236414a906625fc159f83ad9) - **sync**: keep the MongoSyncer operations thread safe and terminated atomic *(commit by [@QuadStingray](https://github.com/QuadStingray))*
- [`a94bbac`](https://github.com/MongoCamp/mongodb-driver/commit/a94bbac11d4d0caed365f446d6242bdf2b50d804) - **sql**: bound the scan length of every [ bracket *(commit by [@QuadStingray](https://github.com/QuadStingray))*
- [`01a7c3d`](https://github.com/MongoCamp/mongodb-driver/commit/01a7c3d7f6e18ec214b44b73c703dba1f0da73fe) - **jdbc**: return a copy of binary values from getObject *(commit by [@QuadStingray](https://github.com/QuadStingray))*
- [`d7e3e28`](https://github.com/MongoCamp/mongodb-driver/commit/d7e3e289753ae52a6c221e62257e213fe5774c42) - **gridfs**: close a cancelled upload stream on the I/O pool *(commit by [@QuadStingray](https://github.com/QuadStingray))*
- [`666650a`](https://github.com/MongoCamp/mongodb-driver/commit/666650aac3f283e4e9dfb171137d5e7421985c1a) - **stream**: never drop a live change stream subscription *(commit by [@QuadStingray](https://github.com/QuadStingray))*
- [`82de6a8`](https://github.com/MongoCamp/mongodb-driver/commit/82de6a88a908f56e9dd9e582ea2710f482f8d4bd) - **lucene**: anchor wildcard regexes with \z *(commit by [@QuadStingray](https://github.com/QuadStingray))*
- [`1090a5c`](https://github.com/MongoCamp/mongodb-driver/commit/1090a5cf0473ce3fd08b2554a4148328603a97e5) - **gridfs**: close a cancelled upload on the executor of its reads *(commit by [@QuadStingray](https://github.com/QuadStingray))*
- [`731b70f`](https://github.com/MongoCamp/mongodb-driver/commit/731b70f44b59cf6942f448cc6d2000705900162f) - **json**: format asPlainJson dates thread safe with milliseconds *(commit by [@QuadStingray](https://github.com/QuadStingray))*
- [`6adb7c3`](https://github.com/MongoCamp/mongodb-driver/commit/6adb7c3f61957d2d9b7e323a817a7821fdb2a929) - **database**: read collection sizes as Long *(commit by [@QuadStingray](https://github.com/QuadStingray))*
- [`5b4af75`](https://github.com/MongoCamp/mongodb-driver/commit/5b4af75a441f0eeceb1e6d6ca4d31fc383241973) - **database**: read missing or non numeric values as 0 *(commit by [@QuadStingray](https://github.com/QuadStingray))*
- [`88f0654`](https://github.com/MongoCamp/mongodb-driver/commit/88f06548aacaff07c5c55a0fdc93af7e42540690) - **config**: fall back to defaults for empty values and a missing local server config *(commit by [@QuadStingray](https://github.com/QuadStingray))*
- [`4d0ce55`](https://github.com/MongoCamp/mongodb-driver/commit/4d0ce5553269ccd473e6780d2e13457a48192b01) - **lucene**: reject a non positive max token length and keep surrogate pairs together *(commit by [@QuadStingray](https://github.com/QuadStingray))*
- [`901a63c`](https://github.com/MongoCamp/mongodb-driver/commit/901a63c121fd6fc7ef68c7939ccbd358457aaddf) - **json**: log decode and resource errors readable and name the type in toDocument *(commit by [@QuadStingray](https://github.com/QuadStingray))*
- [`690c041`](https://github.com/MongoCamp/mongodb-driver/commit/690c0417be925edc02f6ae2213d732ebccf73fff) - **native**: correct class names, resource patterns and protocols of the native image config *(commit by [@QuadStingray](https://github.com/QuadStingray))*
- [`50afe56`](https://github.com/MongoCamp/mongodb-driver/commit/50afe56ecf72051066256f2aa5072ffbe5f125ac) - **pagination**: reset the request counter of the blocking iterator *(commit by [@QuadStingray](https://github.com/QuadStingray))*
- [`0487175`](https://github.com/MongoCamp/mongodb-driver/commit/0487175bbee2ac8e8e787f565595ed08f6733747) - **api**: give compositeProjection the same result on every server version *(commit by [@QuadStingray](https://github.com/QuadStingray))*
- [`bfc53ee`](https://github.com/MongoCamp/mongodb-driver/commit/bfc53ee138e759e958fbe397e927705d1255865a) - **gridfs**: reject an empty metadata update map *(commit by [@QuadStingray](https://github.com/QuadStingray))*
- [`e878359`](https://github.com/MongoCamp/mongodb-driver/commit/e8783592593c8730bbaec282d6d5fc5b94bcc6be) - **jdbc**: report unsupported SQL commands as SQLFeatureNotSupportedException *(commit by [@QuadStingray](https://github.com/QuadStingray))*
- [`07f5ff3`](https://github.com/MongoCamp/mongodb-driver/commit/07f5ff359ff5083a1d7ef5766ea5b385a4ff54c7) - **lucene**: do not split search terms up to 1000 characters *(commit by [@QuadStingray](https://github.com/QuadStingray))*
- [`1c5b079`](https://github.com/MongoCamp/mongodb-driver/commit/1c5b079dc54731f9a30eaee0fca6d2f428f08d65) - **filter**: valueFilter with null matches null instead of every document *(commit by [@QuadStingray](https://github.com/QuadStingray))*
- [`b374ce3`](https://github.com/MongoCamp/mongodb-driver/commit/b374ce37576c7165d7d08bca3f3b7fdf7a7fa168) - **bson**: store BigInt beyond Long as Decimal128 *(commit by [@QuadStingray](https://github.com/QuadStingray))*
- [`dd4f82a`](https://github.com/MongoCamp/mongodb-driver/commit/dd4f82a595e1ae830744f0ccdde73578461aec18) - **json**: invalid date and ObjectId strings fail decoding instead of throwing *(commit by [@QuadStingray](https://github.com/QuadStingray))*
- [`5a78910`](https://github.com/MongoCamp/mongodb-driver/commit/5a789101008bab144574bc99859fd2a159498b83) - **bson**: reject BigInt beyond the Decimal128 exponent range *(commit by [@QuadStingray](https://github.com/QuadStingray))*
- [`6984be6`](https://github.com/MongoCamp/mongodb-driver/commit/6984be6a314b280b8f7fe20cc86ce60d77a8116e) - **bson**: read BsonTimestamp seconds as seconds *(commit by [@QuadStingray](https://github.com/QuadStingray))*
- [`b8fd8fb`](https://github.com/MongoCamp/mongodb-driver/commit/b8fd8fbdb6f01a47f3f3e0389df6c8571d00c24c) - **bson**: include superclass fields and detect cycles in the reflection fallback *(commit by [@QuadStingray](https://github.com/QuadStingray))*
- [`af8f98c`](https://github.com/MongoCamp/mongodb-driver/commit/af8f98c38a225a9a082a7d0e80acb29742435050) - **bson**: read BsonTimestamp seconds as unsigned and update docs *(commit by [@QuadStingray](https://github.com/QuadStingray))*
- [`012e9d6`](https://github.com/MongoCamp/mongodb-driver/commit/012e9d637cf31ab5b95dc79fd3cb354cf91ae473) - **bson**: keep skipping a field that points directly to its own object *(commit by [@QuadStingray](https://github.com/QuadStingray))*
- [`7d4fd55`](https://github.com/MongoCamp/mongodb-driver/commit/7d4fd55db32c1cb09977470282bd26168ad02cb1) - **bson**: stop the reflection superclass walk at JDK classes *(commit by [@QuadStingray](https://github.com/QuadStingray))*
- [`567657a`](https://github.com/MongoCamp/mongodb-driver/commit/567657afea85c7050723df65469864c6711c8b3e) - **lucene**: map boolean clauses by occur, independent of their order *(commit by [@QuadStingray](https://github.com/QuadStingray))*
- [`d4c7663`](https://github.com/MongoCamp/mongodb-driver/commit/d4c766365c48b0829f4e9285c78d9c7f26a48027) - **lucene**: emit boolean parts in the order required, optional, excluded *(commit by [@QuadStingray](https://github.com/QuadStingray))*
- [`725c6a1`](https://github.com/MongoCamp/mongodb-driver/commit/725c6a1eb559d5a331ed8031fb43e682d3f9cc8d) - **operation**: cancel the subscription when waiting for a result times out *(commit by [@QuadStingray](https://github.com/QuadStingray))*
- [`c59e7cd`](https://github.com/MongoCamp/mongodb-driver/commit/c59e7cd25d42e9c9b9ca7138659aa113942ba317) - **lucene**: honour minimumShouldMatch 1 next to required clauses and document purely negative groups *(commit by [@QuadStingray](https://github.com/QuadStingray))*
- [`f5578f2`](https://github.com/MongoCamp/mongodb-driver/commit/f5578f2275c1c32d72f5dd38e82b107e0ce2a2e4) - **database**: keep DatabaseProvider serializable after use *(commit by [@QuadStingray](https://github.com/QuadStingray))*
- [`28a1777`](https://github.com/MongoCamp/mongodb-driver/commit/28a17779585134df33083d7fd1c7c0874e67db57) - **transaction**: commit wait uses transaction.commitMaxWait, MaxTimeMSExpired is not retried *(commit by [@QuadStingray](https://github.com/QuadStingray))*
- [`81a778d`](https://github.com/MongoCamp/mongodb-driver/commit/81a778d2756eac7f69961b753a363b95a611254c) - **config**: parse IPv6 hosts and report a missing database clearly *(commit by [@QuadStingray](https://github.com/QuadStingray))*
- [`981f46d`](https://github.com/MongoCamp/mongodb-driver/commit/981f46defdd6042bcf0cc514c78d89f9e8cac560) - **jdbc**: updateRow sets only changed columns and rejects non-updatable rows *(commit by [@QuadStingray](https://github.com/QuadStingray))*
- [`17746fe`](https://github.com/MongoCamp/mongodb-driver/commit/17746fe0d8ea566fd03e010a62328a5b490a5639) - **jdbc**: keep a single constructor with default arguments in MongoDbResultSet *(commit by [@QuadStingray](https://github.com/QuadStingray))*
- [`c5eb0cb`](https://github.com/MongoCamp/mongodb-driver/commit/c5eb0cb1d721b7ed63e928db1a90e3ee1bf028be) - **jdbc**: update by source field and original _id, exclude HAVING and nested _id, implement cancelRowUpdates *(commit by [@QuadStingray](https://github.com/QuadStingray))*
- [`83d03a9`](https://github.com/MongoCamp/mongodb-driver/commit/83d03a9b47a1709419edc6294330dfc35f923601) - **sql**: strip the table qualifier of a source path by its length *(commit by [@QuadStingray](https://github.com/QuadStingray))*
- [`232b56c`](https://github.com/MongoCamp/mongodb-driver/commit/232b56c7e67ec3a5695914471fb25888ff4b1745) - **jdbc**: star after an aliased column is not updatable, keep flat keys out of the row *(commit by [@QuadStingray](https://github.com/QuadStingray))*
- [`7a1182d`](https://github.com/MongoCamp/mongodb-driver/commit/7a1182d6e651fb1bbe2d9db1cfe95860a4f6486d) - **jdbc**: getDocument keeps alias labels and no dotted nested keys after update *(commit by [@QuadStingray](https://github.com/QuadStingray))*
- [`7764c7f`](https://github.com/MongoCamp/mongodb-driver/commit/7764c7fa5162a90f7ed21884cf3e1183800bf539) - **jdbc**: write nested path updates into the row document, document insertRow and alias rules *(commit by [@QuadStingray](https://github.com/QuadStingray))*
- [`c827130`](https://github.com/MongoCamp/mongodb-driver/commit/c8271304280953829f08e6d97bac320d8023778c) - **jdbc**: insertRow writes the row as selected including nested updates *(commit by [@QuadStingray](https://github.com/QuadStingray))*
- [`7d8c59d`](https://github.com/MongoCamp/mongodb-driver/commit/7d8c59d81d194a6b40ceebaf8a47665f7b73267a) - **jdbc**: store blob and binary stream updates as binary *(commit by [@QuadStingray](https://github.com/QuadStingray))*
- [`e67138a`](https://github.com/MongoCamp/mongodb-driver/commit/e67138a91b64406acc40bdae78b6144406b97359) - **jdbc**: validate stream updates before reading, honour clob length, accept empty blob *(commit by [@QuadStingray](https://github.com/QuadStingray))*
- [`8edab4a`](https://github.com/MongoCamp/mongodb-driver/commit/8edab4a09e42212eb8305a06ee362068a18aa90e) - **jdbc**: add transactions property, reject savepoints *(commit by [@QuadStingray](https://github.com/QuadStingray))*
- [`01ce306`](https://github.com/MongoCamp/mongodb-driver/commit/01ce306d987d05734a8d84a3988f72753d4fd1d3) - **jdbc**: enforce read-only connections *(commit by [@QuadStingray](https://github.com/QuadStingray))*
- [`d61f2bc`](https://github.com/MongoCamp/mongodb-driver/commit/d61f2bc20885e34d2156a6f622d336d39dbce9f2) - **jdbc**: keep refreshRow and cancelRowUpdates working on read-only connections *(commit by [@QuadStingray](https://github.com/QuadStingray))*
- [`d8cba10`](https://github.com/MongoCamp/mongodb-driver/commit/d8cba10b3ff89d262a4f907870cd208b87dfbcef) - **jdbc**: support cancel, abort and a real isValid check *(commit by [@QuadStingray](https://github.com/QuadStingray))*
- [`0566fef`](https://github.com/MongoCamp/mongodb-driver/commit/0566fef2e7f4cfda324fea7c419101aea7fda392) - **jdbc**: bind ObjectId parameters as ObjectId *(commit by [@QuadStingray](https://github.com/QuadStingray))*
- [`e1c9c21`](https://github.com/MongoCamp/mongodb-driver/commit/e1c9c219c703b9d21281029fcdaea1be2f32a623) - **jdbc**: release the client when abort is rejected, restore interrupt in isValid *(commit by [@QuadStingray](https://github.com/QuadStingray))*
- [`a5cdd46`](https://github.com/MongoCamp/mongodb-driver/commit/a5cdd46541877dbe9159ac7902a2939c40fa5aeb) - **jdbc**: report dates as TIMESTAMP and drop UNION support flags *(commit by [@QuadStingray](https://github.com/QuadStingray))*
- [`99265d8`](https://github.com/MongoCamp/mongodb-driver/commit/99265d8a07aefcfb006c61003a8ffdc3510ca492) - **jdbc**: forward-only result set follows the JDBC spec *(commit by [@QuadStingray](https://github.com/QuadStingray))*
- [`87ef50e`](https://github.com/MongoCamp/mongodb-driver/commit/87ef50e29df457064cb192dd682b4e6f4ab229f4) - **jdbc**: report decimals as DECIMAL and ObjectId class names consistently *(commit by [@QuadStingray](https://github.com/QuadStingray))*
- [`2cf8b62`](https://github.com/MongoCamp/mongodb-driver/commit/2cf8b620b9d4051030da9384691ad7487fd79cdb) - **jdbc**: bytes of a text column throw SQLDataException, integral doubles keep scale 0, more getter and position tests *(commit by [@QuadStingray](https://github.com/QuadStingray))*
- [`1b6dd30`](https://github.com/MongoCamp/mongodb-driver/commit/1b6dd30fad38093fbc8579821f8b678b7ab2a831) - **jdbc**: getObject of a non-finite Decimal128 throws SQLException, getTypeInfo names the date type TIMESTAMP *(commit by [@QuadStingray](https://github.com/QuadStingray))*
- [`fd6a0ff`](https://github.com/MongoCamp/mongodb-driver/commit/fd6a0ff2de4ab8e729bc8e54bd7223567471bcad) - **jdbc**: follow the JDBC spec for holdability, unwrap and unsupported features *(commit by [@QuadStingray](https://github.com/QuadStingray))*
- [`42c5b17`](https://github.com/MongoCamp/mongodb-driver/commit/42c5b17af12bdbffba2d768487e9d490ab321237) - **jdbc**: ResultSet holdability, OUT parameter message, deprecated getStringOption and stricter spec tests *(commit by [@QuadStingray](https://github.com/QuadStingray))*
- [`212c406`](https://github.com/MongoCamp/mongodb-driver/commit/212c4061298db7a448bed58ae79700dca8912d81) - **sql**: reject unsupported JOIN conditions and SHOW commands clearly *(commit by [@QuadStingray](https://github.com/QuadStingray))*
- [`9504bc6`](https://github.com/MongoCamp/mongodb-driver/commit/9504bc64a8dc80eca37a518889c70bbaecf3a702) - **schema**: robust schema detection with $defs *(commit by [@QuadStingray](https://github.com/QuadStingray))*
- [`a4661d1`](https://github.com/MongoCamp/mongodb-driver/commit/a4661d1504bb142d115b39d3c5dad679cc810376) - **schema**: describe all array element types and verify the count with a command listener *(commit by [@QuadStingray](https://github.com/QuadStingray))*
- [`c738c0b`](https://github.com/MongoCamp/mongodb-driver/commit/c738c0bb7ab01f8b52c6601a8123e687acce5996) - **schema**: keep definition names unique, collapse integer and number, count at least the sample *(commit by [@QuadStingray](https://github.com/QuadStingray))*
- [`4888305`](https://github.com/MongoCamp/mongodb-driver/commit/4888305fd7492553704fdbacd4020dd51c33d5df) - **native**: ship only the library's own native image configuration *(commit by [@QuadStingray](https://github.com/QuadStingray))*
- [`452b964`](https://github.com/MongoCamp/mongodb-driver/commit/452b964a1e07f672ef15b56c9319f4e155909d61) - **native**: register all library enumerations and pin the native image config in tests *(commit by [@QuadStingray](https://github.com/QuadStingray))*
- [`623ec0e`](https://github.com/MongoCamp/mongodb-driver/commit/623ec0ebbd529da1b4ff397c8a8e0845ce439f2d) - read numeric unique flags and prefix metadata keys exactly *(commit by [@QuadStingray](https://github.com/QuadStingray))*
- [`742500d`](https://github.com/MongoCamp/mongodb-driver/commit/742500dc98512b46ebf64908af7cef842aabe46a) - convert null values the same way on Scala 2.13 and 3 *(commit by [@QuadStingray](https://github.com/QuadStingray))*
- [`71bec7a`](https://github.com/MongoCamp/mongodb-driver/commit/71bec7a861ebc9bc96e0a58fb227454418a0a8fa) - **jdbc**: release the client when the abort executor fails and read doubles as BigDecimal consistently *(commit by [@QuadStingray](https://github.com/QuadStingray))*
- [`856fb9b`](https://github.com/MongoCamp/mongodb-driver/commit/856fb9b3c9b4e9d69f64db5545b3edde41f493f4) - **database**: bracket IPv6 hosts in connectionString *(commit by [@QuadStingray](https://github.com/QuadStingray))*
- [`8e9a040`](https://github.com/MongoCamp/mongodb-driver/commit/8e9a040a48dc1d9c47b357187356cc75d6904f00) - **sql**: name ObjectId parameters in rejection messages *(commit by [@QuadStingray](https://github.com/QuadStingray))*
- [`158afcd`](https://github.com/MongoCamp/mongodb-driver/commit/158afcdcbdf4ea1e2974455477cf6ddf561a6b2f) - **pagination**: clear the interrupt flag when the iterator throws InterruptedException *(commit by [@QuadStingray](https://github.com/QuadStingray))*
- [`c3763fa`](https://github.com/MongoCamp/mongodb-driver/commit/c3763fa8fde953750789c7f49b71ad299bf7d7f0) - **sql**: keep the alias stage for a quoted alias that contains a dot *(commit by [@QuadStingray](https://github.com/QuadStingray))*
- [`a52e58c`](https://github.com/MongoCamp/mongodb-driver/commit/a52e58cc02714f9b9d9cacbf9f501f2e16270c62) - **jdbc**: throw SQLException when a nested ResultSet update passes through a scalar or an array *(commit by [@QuadStingray](https://github.com/QuadStingray))*
- [`e9fdb09`](https://github.com/MongoCamp/mongodb-driver/commit/e9fdb0971d3b2f5537b367a08b5dc5fc2fc1f404) - **jdbc**: leave the row unchanged when a nested update is rejected *(commit by [@QuadStingray](https://github.com/QuadStingray))*
- [`1cef65a`](https://github.com/MongoCamp/mongodb-driver/commit/1cef65ab1c7a64ccb4b0c3209b07bfd7446552ff) - **sql**: join USING on one column and reject NATURAL JOIN *(commit by [@QuadStingray](https://github.com/QuadStingray))*
- [`af45e26`](https://github.com/MongoCamp/mongodb-driver/commit/af45e268c42c5874892a07fc9d27118a5fd3ca0d) - **sql**: honour LEFT JOIN, reject RIGHT and FULL JOIN and never match NULL join keys *(commit by [@QuadStingray](https://github.com/QuadStingray))*
- [`9dc895b`](https://github.com/MongoCamp/mongodb-driver/commit/9dc895b3be99bd147ce3013c34ff25fe7e0a2bae) - **sql**: a quoted alias with a dot behaves like any other alias *(commit by [@QuadStingray](https://github.com/QuadStingray))*
- [`83ef8a8`](https://github.com/MongoCamp/mongodb-driver/commit/83ef8a82ae8b98033834a3185038da1c9656c05d) - **jdbc**: honour an explicit CONCUR_READ_ONLY, re-read the row in refreshRow and type columns from the first non-null row *(commit by [@QuadStingray](https://github.com/QuadStingray))*
- [`0dad0c4`](https://github.com/MongoCamp/mongodb-driver/commit/0dad0c4e64e9c13f7bbd35e5d77edea505bc7bb6) - **schema**: emit valid JSON Schema types and an inlined form for validators *(commit by [@QuadStingray](https://github.com/QuadStingray))*
- [`202d0be`](https://github.com/MongoCamp/mongodb-driver/commit/202d0bedc8b184ff1401f717bc1532dd8aa5779a) - case-fold identifiers and keywords independent of the default locale *(commit by [@QuadStingray](https://github.com/QuadStingray))*
- [`714994a`](https://github.com/MongoCamp/mongodb-driver/commit/714994a833f9128e94b6ae9f00429f3345fe71d6) - **pagination**: fetch page data and total count in two queries instead of one $facet *(commit by [@QuadStingray](https://github.com/QuadStingray))*
- [`bf405d3`](https://github.com/MongoCamp/mongodb-driver/commit/bf405d373a55091beeb3be983c2797cecf4a41fa) - **lucene**: search all-digit values with a leading zero as text, quoted or not *(commit by [@QuadStingray](https://github.com/QuadStingray))*
- [`c288723`](https://github.com/MongoCamp/mongodb-driver/commit/c288723e43a44cd65314924e2601f8d89ed9a388) - **gridfs**: uploads default to the chunk size configured on the bucket *(commit by [@QuadStingray](https://github.com/QuadStingray))*
- [`d7be80c`](https://github.com/MongoCamp/mongodb-driver/commit/d7be80c6f4b30f58fda38362157e5d018b250f60) - **utils**: FileUtils.getFile accepts Path and plain file path strings *(commit by [@QuadStingray](https://github.com/QuadStingray))*
- [`309462b`](https://github.com/MongoCamp/mongodb-driver/commit/309462ba14e4a3761dacc9f4c37316ec27077c1a) - **schema**: count analysed documents without relying on _id and guard percentage divisions *(commit by [@QuadStingray](https://github.com/QuadStingray))*
- [`e2110d9`](https://github.com/MongoCamp/mongodb-driver/commit/e2110d99753d779d60ae059f330244cb6e47bf6f) - **database**: start the transaction inside the try so the session is always closed *(commit by [@QuadStingray](https://github.com/QuadStingray))*
- [`9976433`](https://github.com/MongoCamp/mongodb-driver/commit/99764336f941f30a345cf6c71878727e5e2aa46f) - **bson,json**: store arrays as BsonArray and make Array[Byte] round trip through JSON *(commit by [@QuadStingray](https://github.com/QuadStingray))*
- [`0da375f`](https://github.com/MongoCamp/mongodb-driver/commit/0da375ff219c25886ff757db2e760e499943e9bb) - **config**: reject userName without password and password without userName *(commit by [@QuadStingray](https://github.com/QuadStingray))*
- [`a45f4c4`](https://github.com/MongoCamp/mongodb-driver/commit/a45f4c45d65415058ed05e0dc9e318c071f17c48) - **sync**: terminate closes both clients and sets the flag even if closing one fails *(commit by [@QuadStingray](https://github.com/QuadStingray))*
- [`52063b7`](https://github.com/MongoCamp/mongodb-driver/commit/52063b7f0d6e1dfb2e05fb1ab70bfe5d5fcafeff) - **bson**: convert java.util.Set and Enumeration subclass values, reject cyclic collections *(commit by [@QuadStingray](https://github.com/QuadStingray))*
- [`56596ad`](https://github.com/MongoCamp/mongodb-driver/commit/56596ade62771e06a8ad8dcd3b85f8990b5faf07) - **gridfs**: convert the value of find(key, value) and findByMetadataValue with BsonConverter *(commit by [@QuadStingray](https://github.com/QuadStingray))*
- [`ee4eb52`](https://github.com/MongoCamp/mongodb-driver/commit/ee4eb52124f88ce334ea630ffbbc27b537771091) - **bson**: call the converter plugin through its public toBson again *(commit by [@QuadStingray](https://github.com/QuadStingray))*
- [`31ff1dd`](https://github.com/MongoCamp/mongodb-driver/commit/31ff1dd302df6f72a4cc4a8ce319068265e68626) - **sql**: reject silently ignored clauses and NULL comparisons, support LIMIT a, b, FETCH and TOP *(commit by [@QuadStingray](https://github.com/QuadStingray))*
- [`a0fe112`](https://github.com/MongoCamp/mongodb-driver/commit/a0fe112275eb837e2b2e7b002be9f8b2c19f6adc) - **jdbc**: align driver, statement, result set and metadata with the JDBC contract *(commit by [@QuadStingray](https://github.com/QuadStingray))*
- [`1de4d1c`](https://github.com/MongoCamp/mongodb-driver/commit/1de4d1c0993bf763cecd65ac15d1dd23c4b6bd4c) - **jdbc**: insertRow writes only the values of the insert row and supports moveToInsertRow *(commit by [@QuadStingray](https://github.com/QuadStingray))*
- [`7f982ee`](https://github.com/MongoCamp/mongodb-driver/commit/7f982ee1e5f43efcb81a06469f9de2fcde8c1e84) - **gridfs**: bucket default chunk size is 256 KiB unless withChunkSizeBytes sets another value *(commit by [@QuadStingray](https://github.com/QuadStingray))*
- [`3069ce8`](https://github.com/MongoCamp/mongodb-driver/commit/3069ce88c07461a2aca9e764613aadb68f032b76) - **sql**: LOCALTIMESTAMP in INSERT values is the current time instead of text *(commit by [@QuadStingray](https://github.com/QuadStingray))*
- [`edd8808`](https://github.com/MongoCamp/mongodb-driver/commit/edd8808b7174082fcaf2c5dbecc31dc9335e1a73) - **jdbc**: remove duplicated connect wrapper *(commit by [@QuadStingray](https://github.com/QuadStingray))*
- [`b4f4378`](https://github.com/MongoCamp/mongodb-driver/commit/b4f437867307ffea67ac1490a603ce9d413e12cb) - **sql**: FETCH FIRST ROW ONLY without a count returns one row *(commit by [@QuadStingray](https://github.com/QuadStingray))*
- [`55c192c`](https://github.com/MongoCamp/mongodb-driver/commit/55c192c382996a6091ecb0fba527998e89573455) - **sql**: accept CURRENT TIMESTAMP, CURRENT DATE and a precision in CURRENT_TIMESTAMP(n) *(commit by [@QuadStingray](https://github.com/QuadStingray))*
- [`94e1526`](https://github.com/MongoCamp/mongodb-driver/commit/94e1526bf1f0ea18959e71410f41bd6ca873b82c) - **jdbc**: column cache off by default with columnCacheSeconds, no stale cache after writes, insert row getters, credential checks and URL masking *(commit by [@QuadStingray](https://github.com/QuadStingray))*
- [`8d11ba9`](https://github.com/MongoCamp/mongodb-driver/commit/8d11ba9dd71440bfefd654572b7835de966318ce) - **jdbc**: build the insert row document for Scala 3, expect the rejected user without password *(commit by [@QuadStingray](https://github.com/QuadStingray))*
- [`5828faa`](https://github.com/MongoCamp/mongodb-driver/commit/5828faad0946b15c83bc6b3851c8273715ebdb7a) - **jdbc**: read a character stream only up to the given length and release the update state on close *(commit by [@QuadStingray](https://github.com/QuadStingray))*
- [`de1ad7e`](https://github.com/MongoCamp/mongodb-driver/commit/de1ad7eb89838d5c1abd655a3e159991f999d883) - **jdbc**: report the same catalog name in result set and database metadata *(commit by [@QuadStingray](https://github.com/QuadStingray))*

### :zap: Performance Improvements
- [`f057156`](https://github.com/MongoCamp/mongodb-driver/commit/f057156bee10fc535ec8e078133dc1a20922dfe8) - **jdbc**: index result set rows in O(1), read through a RowSource and build the metadata once *(commit by [@QuadStingray](https://github.com/QuadStingray))*
- [`2f8a99f`](https://github.com/MongoCamp/mongodb-driver/commit/2f8a99fa49d6d6116e97a8f13b7342f33c58011d) - **jdbc**: remove _id and rename aggregate labels inside the pipeline *(commit by [@QuadStingray](https://github.com/QuadStingray))*
- [`3247567`](https://github.com/MongoCamp/mongodb-driver/commit/32475670f60b42bde84dffc0e8bebaa65d716282) - **sql**: cache parsed statements and parse SQL without a byte stream *(commit by [@QuadStingray](https://github.com/QuadStingray))*
- [`7bab781`](https://github.com/MongoCamp/mongodb-driver/commit/7bab781fc0cee78968e67f8fa6ccd37f253c769c) - **jdbc**: getColumns analyses a sample of each collection *(commit by [@QuadStingray](https://github.com/QuadStingray))*
- [`febb2e7`](https://github.com/MongoCamp/mongodb-driver/commit/febb2e78f9acac831e08e74c845428c2b5d5aaae) - **bson**: convert objects and maps to one BsonDocument and cache the reflected fields *(commit by [@QuadStingray](https://github.com/QuadStingray))*
- [`a1092fe`](https://github.com/MongoCamp/mongodb-driver/commit/a1092fe2ec367bf9cf482e51b02d13199e1eef89) - **json**: decode documents through a direct BSON to JSON conversion and keep field order *(commit by [@QuadStingray](https://github.com/QuadStingray))*
- [`211012a`](https://github.com/MongoCamp/mongodb-driver/commit/211012adeae98879f3e6d24b00bcafaafe9a5ec9) - **sync**: stamp completed batches only on failure and re-read only conflicting documents for _id *(commit by [@QuadStingray](https://github.com/QuadStingray))*
- [`1a2e098`](https://github.com/MongoCamp/mongodb-driver/commit/1a2e0982df9cf91b107f330314e14d9e29054fc1) - **gridfs**: read upload streams on a dedicated I/O thread *(commit by [@QuadStingray](https://github.com/QuadStingray))*
- [`6652ca6`](https://github.com/MongoCamp/mongodb-driver/commit/6652ca61635a9323b8a281727a9af9a019cdfcac) - **gridfs**: write downloads on a dedicated I/O thread with one chunk in flight *(commit by [@QuadStingray](https://github.com/QuadStingray))*
- [`9a87c42`](https://github.com/MongoCamp/mongodb-driver/commit/9a87c42fdab159c4c885c52e4a78c37f4bf95074) - **dao**: cache the MongoCollection of a DAO and bound the DAO cache *(commit by [@QuadStingray](https://github.com/QuadStingray))*
- [`1800618`](https://github.com/MongoCamp/mongodb-driver/commit/18006183838a267681eed22ec0939edb2f84e844) - **dao**: import JSON files in validated batches *(commit by [@QuadStingray](https://github.com/QuadStingray))*
- [`e9f01b4`](https://github.com/MongoCamp/mongodb-driver/commit/e9f01b4c841085391dc4512f3b49fbf3e1bf2f9e) - **sync**: stamp only the transferred documents *(commit by [@QuadStingray](https://github.com/QuadStingray))*
- [`c8f79a0`](https://github.com/MongoCamp/mongodb-driver/commit/c8f79a0fef7535ced847cbaefc391b9567591e35) - **utils**: stream resource copies in FileUtils.getFile *(commit by [@QuadStingray](https://github.com/QuadStingray))*
- [`c2d3646`](https://github.com/MongoCamp/mongodb-driver/commit/c2d364615f0aa66c09beed6eb5f6e7343f480d31) - **pagination**: iterate foreach over one cursor without count queries *(commit by [@QuadStingray](https://github.com/QuadStingray))*
- [`73fc40c`](https://github.com/MongoCamp/mongodb-driver/commit/73fc40c9311c47a6a8f4d4599c7112ca7fe2238d) - **sql**: filter the base table before alias and join stages *(commit by [@QuadStingray](https://github.com/QuadStingray))*
- [`54ef892`](https://github.com/MongoCamp/mongodb-driver/commit/54ef89279ad360ddad9e3bfa32f4c2d979be0d39) - **sql**: keep alias rows identical after the base-table filter change *(commit by [@QuadStingray](https://github.com/QuadStingray))*
- [`dfeec6f`](https://github.com/MongoCamp/mongodb-driver/commit/dfeec6fe03d45c3ae2e68f4b04d63de57f1bb21b) - **jdbc**: getColumns analyses collections in parallel and caches the result per connection *(commit by [@QuadStingray](https://github.com/QuadStingray))*

### :recycle: Refactors
- [`c4c92f5`](https://github.com/MongoCamp/mongodb-driver/commit/c4c92f57fec2b3419ca8d4e51241924fbac4bd7f) - **pagination**: share facet pipeline and count via $count stage *(commit by [@QuadStingray](https://github.com/QuadStingray))*
- [`6c817f0`](https://github.com/MongoCamp/mongodb-driver/commit/6c817f057f9dfec707c4bb7b2d8719dbe42e2845) - **operation**: remove duplicated bulk write, id and limit logic *(commit by [@QuadStingray](https://github.com/QuadStingray))*
- [`1eeb9d9`](https://github.com/MongoCamp/mongodb-driver/commit/1eeb9d92a80cf1d30e09aa5deed6ebfd4b0aceed) - reuse Converter.toDocument in DocumentIncludes *(commit by [@QuadStingray](https://github.com/QuadStingray))*
- [`a6b550c`](https://github.com/MongoCamp/mongodb-driver/commit/a6b550cde6d3cd0b9ea5bfe1fa4ed757bc497444) - deprecate unused ObservableIncludes.debugString *(commit by [@QuadStingray](https://github.com/QuadStingray))*
- [`db4b4b3`](https://github.com/MongoCamp/mongodb-driver/commit/db4b4b342d5d5b6f22fcefd49c6e53de375011e3) - **sync**: scope the batch test hook to the operation instance *(commit by [@QuadStingray](https://github.com/QuadStingray))*
- [`5c05069`](https://github.com/MongoCamp/mongodb-driver/commit/5c05069f3a329556aa6fd80128ad6ce3f73d7fc6) - **operation**: convert the value once in replaceOne *(commit by [@QuadStingray](https://github.com/QuadStingray))*
- [`4a403c3`](https://github.com/MongoCamp/mongodb-driver/commit/4a403c3ac2523b985797b2671d85bd03cf38e358) - **lucene**: remove dead field validation cases and tighten new tests *(commit by [@QuadStingray](https://github.com/QuadStingray))*
- [`76ec34d`](https://github.com/MongoCamp/mongodb-driver/commit/76ec34d4c582fbe3035e3bdd8804cd75636109b8) - **bson**: marker trait HasStoredClassName replaces the dependency of BsonConverter on the sync package *(commit by [@QuadStingray](https://github.com/QuadStingray))*
- [`e694f1f`](https://github.com/MongoCamp/mongodb-driver/commit/e694f1f8c286bb25b38b65f35d2755f98bf2305f) - **jdbc**: keep the getURL scaladoc on withoutCredentials *(commit by [@QuadStingray](https://github.com/QuadStingray))*
- [`eeee3e2`](https://github.com/MongoCamp/mongodb-driver/commit/eeee3e2c835368cf11e46ec915580a987dd9f3db) - **sql**: deprecate the ignored charset parameter *(commit by [@QuadStingray](https://github.com/QuadStingray))*
- [`840bcac`](https://github.com/MongoCamp/mongodb-driver/commit/840bcac237c4d32e9adc3c83a12fed43f9034853) - **jdbc**: remove imports of the connection that are no longer used *(commit by [@QuadStingray](https://github.com/QuadStingray))*
- [`b2cf89c`](https://github.com/MongoCamp/mongodb-driver/commit/b2cf89c60b5cc2c9afe26986a56ad7814905d655) - **logging**: log stream and observer errors at debug level *(commit by [@QuadStingray](https://github.com/QuadStingray))*
- [`68cc189`](https://github.com/MongoCamp/mongodb-driver/commit/68cc1894e8d29c2c015bd217691787f6396cebc7) - **sql**: move constant patterns to the companion and scan expression keys linearly *(commit by [@QuadStingray](https://github.com/QuadStingray))*
- [`ac0ca07`](https://github.com/MongoCamp/mongodb-driver/commit/ac0ca0786b500156392dfcda2686431b077e13ad) - **config**: declare a serialVersionUID for Secret *(commit by [@QuadStingray](https://github.com/QuadStingray))*
- [`e75f6f4`](https://github.com/MongoCamp/mongodb-driver/commit/e75f6f4e3ff8102fdb3ed8682d84c4c18cddabdb) - **sql**: widen class-private members to the sql package *(commit by [@QuadStingray](https://github.com/QuadStingray))*
- [`d52fd98`](https://github.com/MongoCamp/mongodb-driver/commit/d52fd983a8c09c4edac4fb611494630816a484d9) - **sql**: move name helpers to SqlNames *(commit by [@QuadStingray](https://github.com/QuadStingray))*
- [`30c0cde`](https://github.com/MongoCamp/mongodb-driver/commit/30c0cdeb1646750a0de27c61c89b06175970d9d7) - **sql**: move parsing, guards and the parse cache to SqlParsing *(commit by [@QuadStingray](https://github.com/QuadStingray))*
- [`16b62fb`](https://github.com/MongoCamp/mongodb-driver/commit/16b62fb36ab17042de42a7b490ec3458a98c69f1) - **sql**: move value conversion to SqlValues *(commit by [@QuadStingray](https://github.com/QuadStingray))*
- [`0ae181a`](https://github.com/MongoCamp/mongodb-driver/commit/0ae181a0bc1f0d306e4d35afbb86c3cdb0faa936) - **sql**: move CONCAT and text conversion to ConcatText *(commit by [@QuadStingray](https://github.com/QuadStingray))*
- [`98e4bf2`](https://github.com/MongoCamp/mongodb-driver/commit/98e4bf247367cc4e3470696515018538edd31531) - **sql**: move select list calculations to SelectCalc *(commit by [@QuadStingray](https://github.com/QuadStingray))*
- [`af37294`](https://github.com/MongoCamp/mongodb-driver/commit/af37294cd4bbba04a00f354e3ffa07c9659210bf) - **sql**: move WHERE conversion and LIKE to WhereConverter *(commit by [@QuadStingray](https://github.com/QuadStingray))*
- [`f40f3fb`](https://github.com/MongoCamp/mongodb-driver/commit/f40f3fbca647081f272cbc84cb4fa4fef7934e07) - **sql**: move INSERT, UPDATE, DELETE and CREATE INDEX conversion to DmlConverter *(commit by [@QuadStingray](https://github.com/QuadStingray))*
- [`6cb0906`](https://github.com/MongoCamp/mongodb-driver/commit/6cb09068bc47b690413db664918a80d8b16b28c3) - **sql**: move SELECT planning to SelectPlanner *(commit by [@QuadStingray](https://github.com/QuadStingray))*
- [`0dfdeb5`](https://github.com/MongoCamp/mongodb-driver/commit/0dfdeb58f08ac42bbf994337b4e82a1ccf53fe6a) - **api**: deprecate blocking implicit conversions and OutcomeDivisor, convert compositeProjection keys with $convert *(commit by [@QuadStingray](https://github.com/QuadStingray))*
- [`7266c78`](https://github.com/MongoCamp/mongodb-driver/commit/7266c782395849024b9c7fe50df546b99f00996a) - **api**: avoid the deprecated OutcomeDivisor in divideProjection *(commit by [@QuadStingray](https://github.com/QuadStingray))*
- [`04281d8`](https://github.com/MongoCamp/mongodb-driver/commit/04281d8a8256a54f4d3d78a95149853fda15973d) - **schema**: replace the stage 11 group JSON with its only reachable branch *(commit by [@QuadStingray](https://github.com/QuadStingray))*
- [`088d039`](https://github.com/MongoCamp/mongodb-driver/commit/088d039653529bd59beebb2d90eca89c8eb9bec0) - use the replacement APIs of jsqlparser, Lucene, the JDK and Either *(commit by [@QuadStingray](https://github.com/QuadStingray))*
- [`135b932`](https://github.com/MongoCamp/mongodb-driver/commit/135b932ba96f9f04465467c63b8b18075a5882b3) - **search**: decode aggregation results in one place *(commit by [@QuadStingray](https://github.com/QuadStingray))*
- [`622e3cf`](https://github.com/MongoCamp/mongodb-driver/commit/622e3cf4a7384865cd922b6cc31984714ed6a862) - **sql**: split the select conversion into named steps *(commit by [@QuadStingray](https://github.com/QuadStingray))*

### :white_check_mark: Tests
- [`a4c61e0`](https://github.com/MongoCamp/mongodb-driver/commit/a4c61e0754b6937e805678140f6fa04d205113ee) - use additionalServerAddresses in test config and add doc regions *(commit by [@QuadStingray](https://github.com/QuadStingray))*
- [`1e42ff9`](https://github.com/MongoCamp/mongodb-driver/commit/1e42ff97d2d4944c27cc50a1351788255b114e1b) - **jdbc**: assert qualified _id selection returns the id *(commit by [@QuadStingray](https://github.com/QuadStingray))*
- [`3f68438`](https://github.com/MongoCamp/mongodb-driver/commit/3f6843849846e7d9aa12108aef910f5b33c9b55f) - **jdbc**: cover negative maxRows/fetchSize, GROUP BY and OFFSET with maxRows *(commit by [@QuadStingray](https://github.com/QuadStingray))*
- [`5344005`](https://github.com/MongoCamp/mongodb-driver/commit/5344005e9246ebad2c46a4a4473d3a890463d2bd) - **database**: cover the debug log of a failing compactDatabase collection *(commit by [@QuadStingray](https://github.com/QuadStingray))*
- [`75c9832`](https://github.com/MongoCamp/mongodb-driver/commit/75c983224f0307bd6acffec5302ca344868859b7) - **jdbc**: assert a second close releases the client only once, tighten Closing docs *(commit by [@QuadStingray](https://github.com/QuadStingray))*
- [`fb0defd`](https://github.com/MongoCamp/mongodb-driver/commit/fb0defd899b3ddbcb0d7b800fe4a8dbcf7fcde91) - derive pagination counts, single JSON assertions, per-path H2 checks, nowarn import order *(commit by [@QuadStingray](https://github.com/QuadStingray))*
- [`dea0b7d`](https://github.com/MongoCamp/mongodb-driver/commit/dea0b7dbb87be6777c2e6ac83f91dde6ae69810a) - propagate GridFS stress worker failures, attribute leaked import temp files to the test *(commit by [@QuadStingray](https://github.com/QuadStingray))*
- [`cbd745d`](https://github.com/MongoCamp/mongodb-driver/commit/cbd745dc4f9ce0e89861b768e0c1d5cc5c247ad0) - **transaction**: label the withTransaction success test as characterization *(commit by [@QuadStingray](https://github.com/QuadStingray))*
- [`4e5d5be`](https://github.com/MongoCamp/mongodb-driver/commit/4e5d5be42b6f3a42e1eaaabb1aba79e84ec0a13c) - **jdbc**: count closeClient calls so the double close test can fail *(commit by [@QuadStingray](https://github.com/QuadStingray))*
- [`0b13c55`](https://github.com/MongoCamp/mongodb-driver/commit/0b13c559e8dc0a61c920c322dd237bcfc56acd69) - time-box GridFS stress workers, share the import temp file helper, widen the H2 precondition *(commit by [@QuadStingray](https://github.com/QuadStingray))*
- [`56d6a86`](https://github.com/MongoCamp/mongodb-driver/commit/56d6a86c8738179f7517eef435f0d44af0f8aa4b) - **jdbc**: pin backslash handling of string parameters *(commit by [@QuadStingray](https://github.com/QuadStingray))*
- [`a69e2e5`](https://github.com/MongoCamp/mongodb-driver/commit/a69e2e5550d87cb8f0736a1c9e7565cd66924b3f) - **gridfs**: label characterization tests and tidy the download wait tests *(commit by [@QuadStingray](https://github.com/QuadStingray))*
- [`e7d744e`](https://github.com/MongoCamp/mongodb-driver/commit/e7d744e9e778967ce3f3527465ed908c731859db) - **server**: characterize startup with an empty temporary H2 file *(commit by [@QuadStingray](https://github.com/QuadStingray))*
- [`7cd41da`](https://github.com/MongoCamp/mongodb-driver/commit/7cd41dad8e53926d258b15020de89095fb216ec0) - **jdbc**: use a resolvable SRV host in the getURL credential test *(commit by [@QuadStingray](https://github.com/QuadStingray))*
- [`397befa`](https://github.com/MongoCamp/mongodb-driver/commit/397befa10a2d18e9ea0ab322f41e45c0eb2cf73c) - **sql**: pin backslash, escape and quoted LIKE edge cases *(commit by [@QuadStingray](https://github.com/QuadStingray))*
- [`0798695`](https://github.com/MongoCamp/mongodb-driver/commit/0798695e3f27c51ef8a8392580c3896a3da6f837) - **jdbc**: expect version 4.0 from the metadata version getters *(commit by [@QuadStingray](https://github.com/QuadStingray))*
- [`f9ea8aa`](https://github.com/MongoCamp/mongodb-driver/commit/f9ea8aace65772f978d74541e93ff0cf44a34c39) - configure the test server and expected MongoDB version through environment variables *(commit by [@QuadStingray](https://github.com/QuadStingray))*
- [`4ceeb31`](https://github.com/MongoCamp/mongodb-driver/commit/4ceeb31c304a1134934837fc0e0f506898949af0) - show literal URLs in the JDBC doc snippets, cover the version getter errors and harden the test server settings *(commit by [@QuadStingray](https://github.com/QuadStingray))*
- [`b6b8d9f`](https://github.com/MongoCamp/mongodb-driver/commit/b6b8d9ff2e04933d01f8edf72854e1f3b6c3234e) - read the TestServer host and port from the unit.test.mongo config and test a non-string buildInfo version *(commit by [@QuadStingray](https://github.com/QuadStingray))*
- [`76c6cd3`](https://github.com/MongoCamp/mongodb-driver/commit/76c6cd3b39e7e6a5fd6b1cab218d1109eed17d8e) - raise the munit timeout of the database suites to 5 minutes for slow test servers *(commit by [@QuadStingray](https://github.com/QuadStingray))*
- [`d60ad1d`](https://github.com/MongoCamp/mongodb-driver/commit/d60ad1dd891df8f1d7ca573e96cb4dff7d096b7f) - wait up to 5 minutes for the setup of the person and book suites *(commit by [@QuadStingray](https://github.com/QuadStingray))*
- [`7ddeac7`](https://github.com/MongoCamp/mongodb-driver/commit/7ddeac7c8850c1ba7dcaee26e62c40d6de06d8c3) - **gridfs**: wait outside of munit assertions *(commit by [@QuadStingray](https://github.com/QuadStingray))*
- [`4507c37`](https://github.com/MongoCamp/mongodb-driver/commit/4507c37b69a82fd509c31f16291cc4df28a92cb4) - raise the munit timeout of the compact suite to 5 minutes for slow test servers *(commit by [@QuadStingray](https://github.com/QuadStingray))*
- [`1f6eb67`](https://github.com/MongoCamp/mongodb-driver/commit/1f6eb67d8efd307ca5165af726362e2290b57c5d) - **jdbc**: cover a document parameter in JOIN ON *(commit by [@QuadStingray](https://github.com/QuadStingray))*
- [`cc3131c`](https://github.com/MongoCamp/mongodb-driver/commit/cc3131cffb2466a2b088ceff90a2f6b71ebe11e3) - **sql**: accept the JSON text of an array in CONCAT on MongoDB 8.3 and newer *(commit by [@QuadStingray](https://github.com/QuadStingray))*
- [`ccd250a`](https://github.com/MongoCamp/mongodb-driver/commit/ccd250a61a578086408675ce675f2a917c277ffc) - **jdbc**: cover negative bound numbers in IN lists, functions and UPDATE SET *(commit by [@QuadStingray](https://github.com/QuadStingray))*
- [`7199d78`](https://github.com/MongoCamp/mongodb-driver/commit/7199d7872063549eb4574e074d34a79677bb0b2d) - **jdbc**: align expectations with Decimal128 binding, the new message and an own connection *(commit by [@QuadStingray](https://github.com/QuadStingray))*
- [`0751b59`](https://github.com/MongoCamp/mongodb-driver/commit/0751b59c207ea0231a4ee869828d75d20f42b583) - **jdbc**: compare primitive getObject results as boxed values *(commit by [@QuadStingray](https://github.com/QuadStingray))*
- [`a00e58f`](https://github.com/MongoCamp/mongodb-driver/commit/a00e58f6516ff9025eeb9b3b0c071307f19f95fb) - **jdbc**: use an own connection for getClientInfo with a null name *(commit by [@QuadStingray](https://github.com/QuadStingray))*
- [`ed5be3a`](https://github.com/MongoCamp/mongodb-driver/commit/ed5be3a1376e26ee722d306057871e3df866f57e) - build observables without the removed tupled and type the stream override *(commit by [@QuadStingray](https://github.com/QuadStingray))*
- [`46ad29c`](https://github.com/MongoCamp/mongodb-driver/commit/46ad29c2b10c378ef612a26e1fb114445ef91a5c) - **gridfs**: adapt the tests to closing streams on the I/O thread *(commit by [@QuadStingray](https://github.com/QuadStingray))*
- [`496c278`](https://github.com/MongoCamp/mongodb-driver/commit/496c2789dc7533752d923bcfe45f9cae81de13f6) - **jdbc**: read the batch rows through the BSON document *(commit by [@QuadStingray](https://github.com/QuadStingray))*
- [`6e7d401`](https://github.com/MongoCamp/mongodb-driver/commit/6e7d4016a55f689b1bcff62ce97dd081ca02ac0e) - **gridfs**: wait for done before checking the close of a cancelled download *(commit by [@QuadStingray](https://github.com/QuadStingray))*
- [`f7740e9`](https://github.com/MongoCamp/mongodb-driver/commit/f7740e9d9371c39bbbc323c1a178ec355e3cde1c) - **jdbc**: cover a double LIMIT parameter, sub-paths on streaming results and a getObject copy *(commit by [@QuadStingray](https://github.com/QuadStingray))*
- [`af92c01`](https://github.com/MongoCamp/mongodb-driver/commit/af92c01ffbcf63ebc0f14347710964f5e946c8dc) - **gridfs**: close synchronously in the onNext-after-cancel test *(commit by [@QuadStingray](https://github.com/QuadStingray))*
- [`ce526f3`](https://github.com/MongoCamp/mongodb-driver/commit/ce526f3039cdd8bb306c247a035624b5a43a1416) - **sync**: pin the stored acknowleged key of the sync log *(commit by [@QuadStingray](https://github.com/QuadStingray))*
- [`334a5f6`](https://github.com/MongoCamp/mongodb-driver/commit/334a5f69e37daf33784d86de15b47a283040f038) - **bson**: use a 35-digit value for the inexact BigInt case *(commit by [@QuadStingray](https://github.com/QuadStingray))*
- [`65bbb75`](https://github.com/MongoCamp/mongodb-driver/commit/65bbb7526255e7f2e0e6614483f37cc22cf05871) - **bson**: compare the exact BigInt Decimal128 by value *(commit by [@QuadStingray](https://github.com/QuadStingray))*
- [`085fade`](https://github.com/MongoCamp/mongodb-driver/commit/085fade691b3b47f242fef5a5fd740fbbd4c24f6) - **bson**: cover the 10^6144 Decimal128 boundary for BigInt *(commit by [@QuadStingray](https://github.com/QuadStingray))*
- [`1866820`](https://github.com/MongoCamp/mongodb-driver/commit/186682000c84b8271e4584ddb2044a471014d433) - **database**: resolve classes through the test classloader when deserializing the provider *(commit by [@QuadStingray](https://github.com/QuadStingray))*
- [`d417ddb`](https://github.com/MongoCamp/mongodb-driver/commit/d417ddb34e71fef842f3f2ec153738e9806eb814) - **gridfs**: await deleteImage and dropIndexOnImages in the test helpers *(commit by [@QuadStingray](https://github.com/QuadStingray))*
- [`17313b8`](https://github.com/MongoCamp/mongodb-driver/commit/17313b828ae3a73e39d1f7aae3e08b0afa9ad174) - **jdbc**: check the timeouts refreshRow uses *(commit by [@QuadStingray](https://github.com/QuadStingray))*
- [`45ad3e9`](https://github.com/MongoCamp/mongodb-driver/commit/45ad3e9bc0329e97935428e111d11e2acf164b95) - **schema**: pin the validator types and items anyOf branches *(commit by [@QuadStingray](https://github.com/QuadStingray))*
- [`e7964b8`](https://github.com/MongoCamp/mongodb-driver/commit/e7964b8b69783a61bf2067401c49a23fc557f963) - fix compile errors in the new config, schema and transaction tests *(commit by [@QuadStingray](https://github.com/QuadStingray))*
- [`d0957e0`](https://github.com/MongoCamp/mongodb-driver/commit/d0957e0e04789110be553a1fd7934b7283bbb9cc) - **ci**: report replica-set tests as skipped and run them on a replica set *(commit by [@QuadStingray](https://github.com/QuadStingray))*
- [`19f7b3f`](https://github.com/MongoCamp/mongodb-driver/commit/19f7b3f468a361f86471b9255fb9a3b0bfec1344) - **config**: local test server config without userName and document that an empty password counts as not set *(commit by [@QuadStingray](https://github.com/QuadStingray))*
- [`f10131c`](https://github.com/MongoCamp/mongodb-driver/commit/f10131c1fa9156432ac0ef327f2253071474e380) - **sync**: shut down the LocalServer even if the syncer fails in afterAll *(commit by [@QuadStingray](https://github.com/QuadStingray))*
- [`e4037b0`](https://github.com/MongoCamp/mongodb-driver/commit/e4037b0381bbf0f712cff792216447ed506f80ad) - **jdbc**: setString(null) in a comparison is rejected, in INSERT and UPDATE it stores NULL *(commit by [@QuadStingray](https://github.com/QuadStingray))*
- [`bfeb9e1`](https://github.com/MongoCamp/mongodb-driver/commit/bfeb9e1c069e9ed36d1d81906eb520af0afe34e7) - **json**: binary is a JSON number array in the encode and key order tests *(commit by [@QuadStingray](https://github.com/QuadStingray))*
- [`582a46d`](https://github.com/MongoCamp/mongodb-driver/commit/582a46dd6b354921c04a89fd6eaeacd6bc43a80c) - **jdbc**: insertRow writes an alias to its source field, document the insert row in the migration guide *(commit by [@QuadStingray](https://github.com/QuadStingray))*
- [`85d26d1`](https://github.com/MongoCamp/mongodb-driver/commit/85d26d1883e7f90b58b35d20f06d0b3233b380f3) - **bson**: object cycles through a list field end in IllegalArgumentException *(commit by [@QuadStingray](https://github.com/QuadStingray))*
- [`588c5bd`](https://github.com/MongoCamp/mongodb-driver/commit/588c5bd8a281f00fef8eeb002d7ee5bdfc4dc846) - **gridfs**: wait for the asynchronous close after a cancel instead of checking it at once *(commit by [@QuadStingray](https://github.com/QuadStingray))*

### :wrench: Chores
- [`e387e43`](https://github.com/MongoCamp/mongodb-driver/commit/e387e433d1300d3cca7351e167823e2120134129) - 8 dependency updates for mongodb-driver *(commit by [@QuadStingray](https://github.com/QuadStingray))*
- [`f0ee5a1`](https://github.com/MongoCamp/mongodb-driver/commit/f0ee5a11dbd71d6344bc7ed48eb12794eb199025) - merge main (3.3.7 release) into develop *(commit by [@QuadStingray](https://github.com/QuadStingray))*
- [`459fcb4`](https://github.com/MongoCamp/mongodb-driver/commit/459fcb49fa33cfe5e12dca809615188d402ab89d) - prepare 4.0.0 *(commit by [@QuadStingray](https://github.com/QuadStingray))*
- [`bbf59e1`](https://github.com/MongoCamp/mongodb-driver/commit/bbf59e158fe413a71e682ce76165179df1fc419a) - remove unused import, fix typo and empty class body *(commit by [@QuadStingray](https://github.com/QuadStingray))*
- [`b658a37`](https://github.com/MongoCamp/mongodb-driver/commit/b658a37a05c9503571a9918ad869b218227880db) - **test**: remove stray sed backup file *(commit by [@QuadStingray](https://github.com/QuadStingray))*
- [`0869e41`](https://github.com/MongoCamp/mongodb-driver/commit/0869e41cf3a01f4d9cd05c42510ef0170e08f5b1) - remove unused imports and warn about unused imports when compiling *(commit by [@QuadStingray](https://github.com/QuadStingray))*
- [`3aa3e8b`](https://github.com/MongoCamp/mongodb-driver/commit/3aa3e8bde164875991d19435664ec82a7a86351d) - release 4.0.0 *(commit by [@QuadStingray](https://github.com/QuadStingray))*
- [`1f89176`](https://github.com/MongoCamp/mongodb-driver/commit/1f891762126d962b520ada8584ba96546132dc0d) - merge main into develop, keep the MongoDB version matrix 6.0 to 9.0 of develop *(commit by [@QuadStingray](https://github.com/QuadStingray))*
- [`330feb9`](https://github.com/MongoCamp/mongodb-driver/commit/330feb9e295a34db47616fefaeee03457a70d209) - ignore local review notes *(commit by [@QuadStingray](https://github.com/QuadStingray))*


## [v3.3.7] - 2026-11-10
### :bug: Bug Fixes
- [`9ae6117`](https://github.com/MongoCamp/mongodb-driver/commit/9ae61174fd29a4428631d14bfd21207bc23a5bd9) - convert open ranges, comparison operators and exists in lucene queries *(commit by [@sfxcode](https://github.com/sfxcode))*
  - :arrow_lower_right: *fixes issue [#86](https://github.com/MongoCamp/mongodb-driver/issues/86) opened by [@sfxcode](https://github.com/sfxcode)*
- [`3f91d6c`](https://github.com/MongoCamp/mongodb-driver/commit/3f91d6cc0fb049189fbf6e067cda9631b08b3d26) - keep order of range operators in lucene range queries *(commit by [@sfxcode](https://github.com/sfxcode))*
- [`1397797`](https://github.com/MongoCamp/mongodb-driver/commit/1397797c63146fa6ffb44b13edb8d2301f7cfaea) - remove build-time initialization of logging from native-image.properties *(commit by [@sfxcode](https://github.com/sfxcode))*
  - :arrow_lower_right: *fixes issue [#87](https://github.com/MongoCamp/mongodb-driver/issues/87) opened by [@sfxcode](https://github.com/sfxcode)*


## [v3.3.5] - 2026-10-25
### :bug: Bug Fixes
- [`0b01180`](https://github.com/MongoCamp/mongodb-driver/commit/0b01180f4243f8009e48f93fdb65acc20d1f5eb0) - encode Enumeration values and unknown types in encodeAnyToJson *(commit by [@QuadStingray](https://github.com/QuadStingray))*


## [v3.3.4] - 2026-10-21
### :wrench: Chores
- [`a0fe92b`](https://github.com/MongoCamp/mongodb-driver/commit/a0fe92b231ce9c114a01230806358552dcb9aafe) - 3 dependency updates for mongodb-driver *(commit by [@QuadStingray](https://github.com/QuadStingray))*


## [v3.3.3] - 2026-10-11
### :bug: Bug Fixes
- [`6db6293`](https://github.com/MongoCamp/mongodb-driver/commit/6db62932ba51ae3191d8db20419d9652cae56df2) - search escaped characters in lucene wildcard queries *(commit by [@QuadStingray](https://github.com/QuadStingray))*

### :white_check_mark: Tests
- [`4d3aeb7`](https://github.com/MongoCamp/mongodb-driver/commit/4d3aeb7a684d6214a17c4fd2800c82b8f77460be) - compare lucene search results with lucene itself *(commit by [@QuadStingray](https://github.com/QuadStingray))*


## [v3.3.2] - 2026-10-09
### :bug: Bug Fixes
- [`67a5c68`](https://github.com/MongoCamp/mongodb-driver/commit/67a5c6881fa2ba76ebbdf1cf4b9f45a36b3db678) - parse lucene dates without time zone offset in the default time zone of the JVM *(commit by [@QuadStingray](https://github.com/QuadStingray))*


## [v3.3.1] - 2026-10-09
### :sparkles: New Features
- [`db48868`](https://github.com/MongoCamp/mongodb-driver/commit/db48868d7752902387179e995816371e0ac2c38c) - support UUID, java.time and Joda types in BSON conversion *(commit by [@QuadStingray](https://github.com/QuadStingray))*
- [`ba53605`](https://github.com/MongoCamp/mongodb-driver/commit/ba53605b96a886fac577fad19cb38f4915f61551) - search quoted lucene values as exact value *(commit by [@QuadStingray](https://github.com/QuadStingray))*

### :bug: Bug Fixes
- [`75f4c4c`](https://github.com/MongoCamp/mongodb-driver/commit/75f4c4c6f361c6e9214aa05400bc5f121a5287ee) - keep email addresses and dates as one term in lucene queries, add Tokenizer as param *(commit by [@QuadStingray](https://github.com/QuadStingray))*
- [`036a6a2`](https://github.com/MongoCamp/mongodb-driver/commit/036a6a22224389d8e3214da053b3015bcaf29f25) - JDBC date and time handling according to the java.sql specification *(commit by [@QuadStingray](https://github.com/QuadStingray))*
- [`d9c48ff`](https://github.com/MongoCamp/mongodb-driver/commit/d9c48ff3d8cc2cb53203dee34b0cb1b3cd81d123) - anchor lucene wildcard and prefix queries *(commit by [@QuadStingray](https://github.com/QuadStingray))*

### :recycle: Refactors
- [`ab69fd2`](https://github.com/MongoCamp/mongodb-driver/commit/ab69fd2cee54256cf76f79afbfdd466a5a1c0f11) - Rename MongoCampWhitespaceTokenizer => MongoCampTokenizer *(commit by [@QuadStingray](https://github.com/QuadStingray))*

### :white_check_mark: Tests
- [`0df67f8`](https://github.com/MongoCamp/mongodb-driver/commit/0df67f88b54741b9a3710e1f12369e26c08b6f26) - document lucene search behavior with search cases *(commit by [@QuadStingray](https://github.com/QuadStingray))*

### :wrench: Chores
- [`c3d30e6`](https://github.com/MongoCamp/mongodb-driver/commit/c3d30e6fa4551394d0ea8901b8c7c7c9b8fab48f) - update dependencies, sbt plugins and Scala to 3.10.0 *(commit by [@QuadStingray](https://github.com/QuadStingray))*


## [v3.3.0] - 2026-09-11
### :sparkles: New Features
- [`bfcbe36`](https://github.com/MongoCamp/mongodb-driver/commit/bfcbe361b1d9d055710f2bb5096b9af9b392f20d) - add configurable serverSelectionTimeoutMS to MongoConfig *(commit by [@QuadStingray](https://github.com/QuadStingray))*
- [`3d5dfb9`](https://github.com/MongoCamp/mongodb-driver/commit/3d5dfb9c7bc2c42c7cc1ce0832bb7dfc849a042c) - make default result wait timeout configurable via Duration *(commit by [@QuadStingray](https://github.com/QuadStingray))*

### :white_check_mark: Tests
- [`e7bc95c`](https://github.com/MongoCamp/mongodb-driver/commit/e7bc95c5d86103bd6437d5944590fc489a8d51cc) - add coverage for configurable timeouts *(commit by [@QuadStingray](https://github.com/QuadStingray))*
- [`40d2eef`](https://github.com/MongoCamp/mongodb-driver/commit/40d2eef21255f6f8cc4dc8de25b0f605ff820c66) - update assertion for database minor version in ExploreJdbcSuite *(commit by [@QuadStingray](https://github.com/QuadStingray))*

### :wrench: Chores
- [`3d5718a`](https://github.com/MongoCamp/mongodb-driver/commit/3d5718ad5b90e570a0f87abb16b3f2ba0cb3633f) - 6 dependency updates for mongodb-driver *(commit by [@QuadStingray](https://github.com/QuadStingray))*


## [v3.2.4] - 2026-07-28
### :sparkles: New Features
- [`5d06166`](https://github.com/MongoCamp/mongodb-driver/commit/5d0616691c65a74ad505f2279e7189a430c8cbf0) - add `topologyType` method to identify MongoDB topology and corresponding test *(commit by [@QuadStingray](https://github.com/QuadStingray))*

### :wrench: Chores
- [`93f3b85`](https://github.com/MongoCamp/mongodb-driver/commit/93f3b85b6b7eee98374f3e183315f497607f1375) - 6 dependency updates for mongodb-driver *(commit by [@QuadStingray](https://github.com/QuadStingray))*


## [v3.2.3] - 2026-07-23
### :boom: BREAKING CHANGES
- due to [`2c5144d`](https://github.com/MongoCamp/mongodb-driver/commit/2c5144d1d135670c5a2b6b77b9dbc22b44df8515) - replace `getFileByUrl` calls with `getFile` in MongoDAO and FileUtilsSuite *(commit by [@QuadStingray](https://github.com/QuadStingray))*:

  Rename all FileUtils Method names


### :sparkles: New Features
- [`cbbe5e1`](https://github.com/MongoCamp/mongodb-driver/commit/cbbe5e18a1b8170cdad467480a0aa5535d7b08a5) - enhance FileUtils to support multiple input types (URL, URI, Path, and String) and resolve JAR resource paths *(commit by [@QuadStingray](https://github.com/QuadStingray))*

### :bug: Bug Fixes
- [`c6d8936`](https://github.com/MongoCamp/mongodb-driver/commit/c6d893694689b5fdd4e13883d15fd6ffffc0ab75) - delete temporary file after import and bump version to 3.2.3 *(commit by [@QuadStingray](https://github.com/QuadStingray))*

### :recycle: Refactors
- [`2c5144d`](https://github.com/MongoCamp/mongodb-driver/commit/2c5144d1d135670c5a2b6b77b9dbc22b44df8515) - replace `getFileByUrl` calls with `getFile` in MongoDAO and FileUtilsSuite *(commit by [@QuadStingray](https://github.com/QuadStingray))*


## [v3.2.1] - 2026-07-22
### :sparkles: New Features
- [`9b488f7`](https://github.com/MongoCamp/mongodb-driver/commit/9b488f77d0fc5d076d263b41001ed2701c8de846) - support importJsonFile from a URL or URI, not just a File (#sbt 2.x fix) *(commit by [@QuadStingray](https://github.com/QuadStingray))*
- [`357288b`](https://github.com/MongoCamp/mongodb-driver/commit/357288b2714c666e55170d43e3ba28b75c3e0d3e) - added FileUtils to load data from Jar Based Infos *(commit by [@QuadStingray](https://github.com/QuadStingray))*

### :bug: Bug Fixes
- [`f750f85`](https://github.com/MongoCamp/mongodb-driver/commit/f750f8587f91ec6db0083c2f9786e742e42e3c9f) - missing replicaSetName in MongoConfig constructor *(commit by [@QuadStingray](https://github.com/QuadStingray))*

### :recycle: Refactors
- [`111647d`](https://github.com/MongoCamp/mongodb-driver/commit/111647d90fff3f340799568c17b282bcfce0219a) - make DurationFormat implicit value lazy *(commit by [@QuadStingray](https://github.com/QuadStingray))*


## [v3.2.0] - 2026-07-20
### :sparkles: New Features
- [`8aee18c`](https://github.com/MongoCamp/mongodb-driver/commit/8aee18c9da33d1f19f0f8041a3d0568d2dca650d) - added default support for additional server addresses *(commit by [@QuadStingray](https://github.com/QuadStingray))*

### :white_check_mark: Tests
- [`9794238`](https://github.com/MongoCamp/mongodb-driver/commit/9794238b9685c6d70b94c95c58991a2cf86b1e3c) - update assertion for database minor version to 2 *(commit by [@QuadStingray](https://github.com/QuadStingray))*

### :wrench: Chores
- [`3752bf1`](https://github.com/MongoCamp/mongodb-driver/commit/3752bf1ba1f1e4a7b1b2b718cf636df15e191bd1) - 10 dependency updates for mongodb-driver *(commit by [@QuadStingray](https://github.com/QuadStingray))*


## [v3.1.1] - 2026-05-13
### :sparkles: New Features
- [`b4c8898`](https://github.com/MongoCamp/mongodb-driver/commit/b4c88981d62fd2e174111ac808e2b5561d3e3d01) - add conversion for joda date time
- [`68dad45`](https://github.com/MongoCamp/mongodb-driver/commit/68dad45fb9c2771ecfeffed8cf9ce822488d41ed) - add conversion for scala duration

### :wrench: Chores
- [`733a2c6`](https://github.com/MongoCamp/mongodb-driver/commit/733a2c6a59d6a652ba0d245af6447f8b7c3e618d) - 5 dependency updates for mongodb-driver


## [v3.1.0] - 2026-04-30
### :sparkles: New Features
- [`8762e24`](https://github.com/MongoCamp/mongodb-driver/commit/8762e246a77c80ab7b6f4b94e875917a3c66c055) - add atomic find-and-modify operations *(commit by [@QuadStingray](https://github.com/QuadStingray))*
- [`db2b727`](https://github.com/MongoCamp/mongodb-driver/commit/db2b7273ca9351843184b8197a6aaf2b1c5ca53e) - add multi-document ACID transaction support *(commit by [@QuadStingray](https://github.com/QuadStingray))*
- [`45dba93`](https://github.com/MongoCamp/mongodb-driver/commit/45dba93167a4606c6946e07d1104baef199e1d23) - add capped and time-series collection support *(commit by [@QuadStingray](https://github.com/QuadStingray))*
- [`9b3f6f9`](https://github.com/MongoCamp/mongodb-driver/commit/9b3f6f9923995630425c56dff550c76f4dd044e7) - add enhanced change stream API *(commit by [@QuadStingray](https://github.com/QuadStingray))*
- [`24087c7`](https://github.com/MongoCamp/mongodb-driver/commit/24087c7b36a5d8d7ccf5042079612355dee74f26) - add enum/enumeration round-trip tests and fix serialisation *(commit by [@QuadStingray](https://github.com/QuadStingray))*

### :recycle: Refactors
- [`8e7a461`](https://github.com/MongoCamp/mongodb-driver/commit/8e7a46164bd7970fa8f511db3fa8771cb5c9c96f) - simplify `compact` logic and improve code formatting in `DatabaseProvider` *(commit by [@QuadStingray](https://github.com/QuadStingray))*

### :white_check_mark: Tests
- [`ac01aa3`](https://github.com/MongoCamp/mongodb-driver/commit/ac01aa3752662224f2d4a6556af2ff0a36cf18d8) - update minor version assertion in ExploreJdbcSuite *(commit by [@QuadStingray](https://github.com/QuadStingray))*
- [`bc1638e`](https://github.com/MongoCamp/mongodb-driver/commit/bc1638e4abc9a67a9f4bb34a61f4df9454fe5812) - add test for Json conversion with null values in string list *(commit by [@QuadStingray](https://github.com/QuadStingray))*

### :wrench: Chores
- [`edfe598`](https://github.com/MongoCamp/mongodb-driver/commit/edfe598c51bdaeb9d7ef1b16ba7c9ca415a8c02b) - 9 dependency updates for mongodb-driver *(commit by [@QuadStingray](https://github.com/QuadStingray))*
- [`d7d9b8f`](https://github.com/MongoCamp/mongodb-driver/commit/d7d9b8f934aa4022bab3bf41abbfe9d71120d264) - update 2 plugins *(commit by [@QuadStingray](https://github.com/QuadStingray))*


## [v3.0.12] - 2025-11-07
### :white_check_mark: Tests
- [`1315bf3`](https://github.com/MongoCamp/mongodb-driver/commit/1315bf3464cbdefdb9cd32d3c600a0bfeac1e603) - added test on mongodb 8.2 *(commit by [@QuadStingray](https://github.com/QuadStingray))*

### :wrench: Chores
- [`5265ba3`](https://github.com/MongoCamp/mongodb-driver/commit/5265ba35911c4b89556609ffd54a780fa61693be) - 10 dependency updates for mongodb-driver *(commit by [@QuadStingray](https://github.com/QuadStingray))*


## [v3.0.11] - 2025-09-24
### :zap: Performance Improvements
- [`eade27a`](https://github.com/MongoCamp/mongodb-driver/commit/eade27a70abf5d416245e0d9cf23ade45db82a1d) - for Int.Max value in search do not use any limit *(commit by [@QuadStingray](https://github.com/QuadStingray))*


## [v3.0.10] - 2025-09-24
### :recycle: Refactors
- [`97f5062`](https://github.com/MongoCamp/mongodb-driver/commit/97f50624b673af446959c9037801b1c72f16da0f) - limit for pagination is an int in official mongodb driver *(commit by [@QuadStingray](https://github.com/QuadStingray))*
- [`76fb36d`](https://github.com/MongoCamp/mongodb-driver/commit/76fb36d23d25d6a09f914b17cd47eb98c881b15f) - limit for pagination is an int in official mongodb driver *(commit by [@QuadStingray](https://github.com/QuadStingray))*

### :white_check_mark: Tests
- [`b785ceb`](https://github.com/MongoCamp/mongodb-driver/commit/b785ceb0784aa5e805c0df73584a8abd9fc0258e) - replaced java 23 test with java 25 *(commit by [@QuadStingray](https://github.com/QuadStingray))*


## [v3.0.9] - 2025-09-24
### :wrench: Chores
- [`e6d7da6`](https://github.com/MongoCamp/mongodb-driver/commit/e6d7da634dde8fa86f43867fd7f93c6c5215ceef) - update library dependencies to latest versions *(commit by [@QuadStingray](https://github.com/QuadStingray))*


## [v3.0.7] - 2025-09-05
### :recycle: Refactors
- [`0b657ae`](https://github.com/MongoCamp/mongodb-driver/commit/0b657aef3efc26981991c0ee951859448fca97d9) - add customizable error logging in JSON conversion *(commit by [@QuadStingray](https://github.com/QuadStingray))*
- [`33503ab`](https://github.com/MongoCamp/mongodb-driver/commit/33503abd3cccb1d4ff96e7e9fcc80b23e0a46063) - add overload for `toObject` method in `JsonConverter` to binary compatible *(commit by [@QuadStingray](https://github.com/QuadStingray))*


## [v3.0.8] - 2025-09-04
### :recycle: Refactors
- [`ff4b750`](https://github.com/MongoCamp/mongodb-driver/commit/ff4b75048a65cf43b41ab31b9283d6cfda5b5c04) - improve `JsonConverter` and `CirceSchema` methods *(commit by [@QuadStingray](https://github.com/QuadStingray))*


## [v3.0.3] - 2025-03-31
### :recycle: Refactors
- [`28dc13e`](https://github.com/MongoCamp/mongodb-driver/commit/28dc13e220e344aa258f31ac131bc323916404e9) - package object json extends AutoDerivation to not need double import *(commit by [@QuadStingray](https://github.com/QuadStingray))*
- [`271d212`](https://github.com/MongoCamp/mongodb-driver/commit/271d21281195c39b1f32075d57c5debc94a1683b) - package object json extends AutoDerivation to not need double import *(commit by [@QuadStingray](https://github.com/QuadStingray))*


## [v3.0.2] - 2025-03-30
### :wrench: Chores
- [`76dcbff`](https://github.com/MongoCamp/mongodb-driver/commit/76dcbffb58ae8cb3333a59628860f4e26c392850) - 8 dependency updates for mongodb-driver *(commit by [@QuadStingray](https://github.com/QuadStingray))*


## [v3.0.1] - 2025-03-21
### :bug: Bug Fixes
- [`fe480df`](https://github.com/MongoCamp/mongodb-driver/commit/fe480df58cd74d17e8591a023244ed90390bf083) - jdbc access to functional named fields *(commit by [@QuadStingray](https://github.com/QuadStingray))*

### :white_check_mark: Tests
- [`20f1a47`](https://github.com/MongoCamp/mongodb-driver/commit/20f1a4742b70fd28fccea4c04ee40c094e21bab4) - added `OR` and `AND` with negation test for lucene query *(commit by [@QuadStingray](https://github.com/QuadStingray))*


## [v3.0.0] - 2025-02-07
### :sparkles: New Features
- [`968c4b5`](https://github.com/MongoCamp/mongodb-driver/commit/968c4b5dfb93dd562bef51987bce278ab6eea4cd) - try to implement conversion from document to object with circe *(commit by [@QuadStingray](https://github.com/QuadStingray))*
- [`b1f5d78`](https://github.com/MongoCamp/mongodb-driver/commit/b1f5d789d50d74b30eaf00bd8692973557ac1a14) - use circe scheme to convert documents to objects *(commit by [@QuadStingray](https://github.com/QuadStingray))*
- [`22f09e8`](https://github.com/MongoCamp/mongodb-driver/commit/22f09e8b2944cb0b5ac0b50c5005f92d05923300) - added skip to find method *(commit by [@QuadStingray](https://github.com/QuadStingray))*
- [`73b7e40`](https://github.com/MongoCamp/mongodb-driver/commit/73b7e4009699244f462ede31fe2ce8d11b0bd641) - more converter for net.sf.jsqlparser expressions *(commit by [@QuadStingray](https://github.com/QuadStingray))*
- [`986aa14`](https://github.com/MongoCamp/mongodb-driver/commit/986aa140ba6a266697a09d63dbca9aac2c467634) - Migration Plugin needed *(commit by [@QuadStingray](https://github.com/QuadStingray))*

### :bug: Bug Fixes
- [`76d4bc6`](https://github.com/MongoCamp/mongodb-driver/commit/76d4bc6221c0b68c690d8467507b2be3c3d46bda) - Field order in JDBC Driver closes[#72](https://github.com/MongoCamp/mongodb-driver/pull/72) *(commit by [@QuadStingray](https://github.com/QuadStingray))*
- [`3d3b60a`](https://github.com/MongoCamp/mongodb-driver/commit/3d3b60ab5fc1976b9209eec245763d11aa0e7ef7) - lucene query some cases not negates closes[#71](https://github.com/MongoCamp/mongodb-driver/pull/71) *(commit by [@QuadStingray](https://github.com/QuadStingray))*
- [`d1ce373`](https://github.com/MongoCamp/mongodb-driver/commit/d1ce3739a5dd9ce6bc0ff683eca85494e1ce9148) - scala 2 compatibility *(commit by [@QuadStingray](https://github.com/QuadStingray))*
- [`b4982df`](https://github.com/MongoCamp/mongodb-driver/commit/b4982df67cdbd2cc0703f6aac2d30a77c6959443) - scala 2 compatibility *(commit by [@QuadStingray](https://github.com/QuadStingray))*

### :recycle: Refactors
- [`319babd`](https://github.com/MongoCamp/mongodb-driver/commit/319babd7d74eef89d1a2846e12ab77a0c76efc90) - use sbt-scala3-migrate plugin to optimize code *(commit by [@sfxcode](https://github.com/sfxcode))*
- [`3caf2e6`](https://github.com/MongoCamp/mongodb-driver/commit/3caf2e6a91b0742239d0ebde4187be89240159ec) - remove compilation errors for source *(commit by [@sfxcode](https://github.com/sfxcode))*
- [`ec72741`](https://github.com/MongoCamp/mongodb-driver/commit/ec72741285c76d506e40190dd698a37d62faf2b6) - first try to refactor DAO Pattern *(commit by [@sfxcode](https://github.com/sfxcode))*
- [`1e90836`](https://github.com/MongoCamp/mongodb-driver/commit/1e90836e5541bf3539781e148428a878a178831a) - return scala BigDecimal *(commit by [@QuadStingray](https://github.com/QuadStingray))*
- [`d2760e2`](https://github.com/MongoCamp/mongodb-driver/commit/d2760e25901702b65f3e3aa7d23583c53c2e67e9) - collection only can use document *(commit by [@QuadStingray](https://github.com/QuadStingray))*
- [`7bc6716`](https://github.com/MongoCamp/mongodb-driver/commit/7bc6716462cb56e5d7f74406eeecd455846ae042) - remove not longer needed bson codecs *(commit by [@QuadStingray](https://github.com/QuadStingray))*
- [`7b95ad0`](https://github.com/MongoCamp/mongodb-driver/commit/7b95ad0ef25a3d03a28fa050d0436941b050c9db) - remove duplicate conversion to circe.JSON *(commit by [@QuadStingray](https://github.com/QuadStingray))*
- [`bc44de2`](https://github.com/MongoCamp/mongodb-driver/commit/bc44de26c16f8ad34642b108b184adcd3ae66435) - moved json conversion to own package *(commit by [@QuadStingray](https://github.com/QuadStingray))*
- [`6104bd4`](https://github.com/MongoCamp/mongodb-driver/commit/6104bd499b42755d6e2cb58d974f793a2b1d4d93) - code cleanup on jdbc package *(commit by [@QuadStingray](https://github.com/QuadStingray))*
- [`b73cf96`](https://github.com/MongoCamp/mongodb-driver/commit/b73cf96a55c9788543ca9cf927eb2fe81d2a6469) - Remove not working methode updateValue on document *(commit by [@QuadStingray](https://github.com/QuadStingray))*

### :white_check_mark: Tests
- [`7107c59`](https://github.com/MongoCamp/mongodb-driver/commit/7107c5949e428e35499219736325359d296e3701) - revert all test *(commit by [@QuadStingray](https://github.com/QuadStingray))*
- [`05cd13e`](https://github.com/MongoCamp/mongodb-driver/commit/05cd13e5d6c797c00cbb7c00bb3a506412d4e0f2) - try to fix ci test problem *(commit by [@QuadStingray](https://github.com/QuadStingray))*
- [`9cd33ce`](https://github.com/MongoCamp/mongodb-driver/commit/9cd33cebdc7e2aeff338f0d9397a08d2dd9cf6e1) - changed all test from spec2 to munit *(commit by [@QuadStingray](https://github.com/QuadStingray))*
- [`5f60784`](https://github.com/MongoCamp/mongodb-driver/commit/5f6078476908a1e36e72c8c0016a24f66183b4fe) - drop database before checking liquibase *(commit by [@QuadStingray](https://github.com/QuadStingray))*
- [`6bdd907`](https://github.com/MongoCamp/mongodb-driver/commit/6bdd907d04afce28f83f79d5a9fc8770c1490446) - drop database before SchemaSuite *(commit by [@QuadStingray](https://github.com/QuadStingray))*
- [`2a32bad`](https://github.com/MongoCamp/mongodb-driver/commit/2a32bad5ecbe716103a212657cc606e9c4c496ff) - added more tests for jdbc package *(commit by [@QuadStingray](https://github.com/QuadStingray))*
- [`c047fbb`](https://github.com/MongoCamp/mongodb-driver/commit/c047fbb0fd12209da5ef08327de13aca6f7cba6c) - added more tests for jdbc package *(commit by [@QuadStingray](https://github.com/QuadStingray))*
- [`8d28c81`](https://github.com/MongoCamp/mongodb-driver/commit/8d28c81c3651a3c5837824ce1a57054d358bb42c) - added more tests for jdbc package *(commit by [@QuadStingray](https://github.com/QuadStingray))*
- [`37a07f4`](https://github.com/MongoCamp/mongodb-driver/commit/37a07f405376a5da2af3bca6639d423777a0aa62) - fix to have space between key and value *(commit by [@QuadStingray](https://github.com/QuadStingray))*

### :wrench: Chores
- [`91ed0be`](https://github.com/MongoCamp/mongodb-driver/commit/91ed0be2adce3fe38ea180f74b74278153c62601) - 9 dependency updates for mongodb-driver *(commit by [@QuadStingray](https://github.com/QuadStingray))*
- [`60e1350`](https://github.com/MongoCamp/mongodb-driver/commit/60e1350cbdbc3f6abb1f8e304ad3e57db356d843) - plugin updates *(commit by [@QuadStingray](https://github.com/QuadStingray))*


## [v2.8.1] - 2024-11-05
### :sparkles: New Features
- [`df5a348`](https://github.com/MongoCamp/mongodb-driver/commit/df5a348515cf60f7ff419efde4e619a5013b2fab) - joins without on statement in oracle style *(commit by [@QuadStingray](https://github.com/QuadStingray))*

### :bug: Bug Fixes
- [`0e64c07`](https://github.com/MongoCamp/mongodb-driver/commit/0e64c07a7cae391e90bc18b757abc5a2e4e4cb34) - use double to read number values from document *(commit by [@QuadStingray](https://github.com/QuadStingray))*
- [`23fae6e`](https://github.com/MongoCamp/mongodb-driver/commit/23fae6e36b0d2a5f9f92b333942730dd9a215892) - added bytes read und write from and to mongodb *(commit by [@QuadStingray](https://github.com/QuadStingray))*
- [`90f867b`](https://github.com/MongoCamp/mongodb-driver/commit/90f867b8eb34a34dd44530fa7ce33242ed43c538) - parameter replacement needs to keep order *(commit by [@QuadStingray](https://github.com/QuadStingray))*
- [`242ee8e`](https://github.com/MongoCamp/mongodb-driver/commit/242ee8eaa570c59db110fe9364b3bb5306be6b78) - executeUpdate response sum from matched, delete and inserted count *(commit by [@QuadStingray](https://github.com/QuadStingray))*

### :recycle: Refactors
- [`43ee50b`](https://github.com/MongoCamp/mongodb-driver/commit/43ee50b5f197ee2488636f323c7a1e18036be83e) - conversion is now scala 2.12.x conform *(commit by [@QuadStingray](https://github.com/QuadStingray))*

### :wrench: Chores
- [`323dc0a`](https://github.com/MongoCamp/mongodb-driver/commit/323dc0a1d265f5df8da5489d724d8881b545221f) - 3 dependency updates for mongodb-driver *(commit by [@QuadStingray](https://github.com/QuadStingray))*
- [`5a12245`](https://github.com/MongoCamp/mongodb-driver/commit/5a122458ed2959f7fad029e49e7abd8fad0a0e0d) - 3 plugins and sbt versions updated *(commit by [@QuadStingray](https://github.com/QuadStingray))*


## [v2.8.0] - 2024-10-22
### :boom: BREAKING CHANGES
- due to [`51aa927`](https://github.com/MongoCamp/mongodb-driver/commit/51aa92708c5aa5585c1925b6c5d97f5adb9bcbd7) - drop java 11 and 19 support because `org.apache.lucene.queryparser` has dropped it *(commit by [@QuadStingray](https://github.com/QuadStingray))*:

  Lucene Query Parser has dropped Java 11 and 19 and only support Java 21 Support


### :sparkles: New Features
- [`9e73ce1`](https://github.com/MongoCamp/mongodb-driver/commit/9e73ce18a4c4fe5b4354da51962365db303f63cf) - support lucene query converter support search with long value on string field *(commit by [@QuadStingray](https://github.com/QuadStingray))*
- [`c6fe36b`](https://github.com/MongoCamp/mongodb-driver/commit/c6fe36b5c41e356d9540b9e85d30ca61f50dc9aa) - **jdbc**: start implementing jdbc driver for mongodb *(commit by [@QuadStingray](https://github.com/QuadStingray))*
- [`36a4307`](https://github.com/MongoCamp/mongodb-driver/commit/36a43071d15a0b5ad9dc4a26c94fe06be215265f) - sql converter with execution *(commit by [@QuadStingray](https://github.com/QuadStingray))*
- [`0408c7e`](https://github.com/MongoCamp/mongodb-driver/commit/0408c7e2cd9d581775697f7bc30cf1856c2d938a) - implemented jdbc driver methods *(commit by [@QuadStingray](https://github.com/QuadStingray))*
- [`0a7a7de`](https://github.com/MongoCamp/mongodb-driver/commit/0a7a7de71071c4f6eaeda16fd6528b0fdf578df0) - added show databases and show tables implementation *(commit by [@QuadStingray](https://github.com/QuadStingray))*
- [`cf5aa46`](https://github.com/MongoCamp/mongodb-driver/commit/cf5aa462ab64554bf96aaf3380451841436c1971) - execute sql with database selection *(commit by [@QuadStingray](https://github.com/QuadStingray))*
- [`8e24215`](https://github.com/MongoCamp/mongodb-driver/commit/8e242155af024145d0cb7c378f051a9149bb336e) - detect schema *(commit by [@QuadStingray](https://github.com/QuadStingray))*
- [`2ecc276`](https://github.com/MongoCamp/mongodb-driver/commit/2ecc2769539fc111a24dd8da5a7f1fe99c52a016) - implemented jdbc driver methods *(commit by [@QuadStingray](https://github.com/QuadStingray))*
- [`8a39da8`](https://github.com/MongoCamp/mongodb-driver/commit/8a39da85d512f133ad861e979e038a75961b81c6) - compatibility for scala 2.12 *(commit by [@QuadStingray](https://github.com/QuadStingray))*
- [`022cc63`](https://github.com/MongoCamp/mongodb-driver/commit/022cc63ed9fa5eaae628c2502b25c140bda7705e) - refactor for jsqlparser 5.0 *(commit by [@QuadStingray](https://github.com/QuadStingray))*

### :bug: Bug Fixes
- [`d2f9727`](https://github.com/MongoCamp/mongodb-driver/commit/d2f9727f78d74409ab2a2ea0d84df87b96bdc4d0) - fix not compiling test for schema *(commit by [@QuadStingray](https://github.com/QuadStingray))*

### :recycle: Refactors
- [`0c8861a`](https://github.com/MongoCamp/mongodb-driver/commit/0c8861a677416d972240d6ac30c6635ab73d1333) - added serverAddressList as connection option *(commit by [@QuadStingray](https://github.com/QuadStingray))*
- [`51aa927`](https://github.com/MongoCamp/mongodb-driver/commit/51aa92708c5aa5585c1925b6c5d97f5adb9bcbd7) - **java**: drop java 11 and 19 support because `org.apache.lucene.queryparser` has dropped it *(commit by [@QuadStingray](https://github.com/QuadStingray))*

### :white_check_mark: Tests
- [`08e247f`](https://github.com/MongoCamp/mongodb-driver/commit/08e247f60108a1c868309b965f6e35b75ad23f98) - some errors on rerun tests *(commit by [@QuadStingray](https://github.com/QuadStingray))*

### :wrench: Chores
- [`4d18469`](https://github.com/MongoCamp/mongodb-driver/commit/4d1846930ba430da4872c7d41b3b8e4bf8283d62) - Dependency Update and changes for mongo-scala-driver 5.0.0 *(commit by [@QuadStingray](https://github.com/QuadStingray))*
- [`094f50d`](https://github.com/MongoCamp/mongodb-driver/commit/094f50d4afb2cbf9774c18c4a0fb998000c62221) - plugins updated 5 dependency updates for project *(commit by [@QuadStingray](https://github.com/QuadStingray))*
- [`5f5c1ab`](https://github.com/MongoCamp/mongodb-driver/commit/5f5c1ab1ca04359cdac37dbc1c6f5a879c4347be) - 7 dependency updates for mongodb-driver *(commit by [@QuadStingray](https://github.com/QuadStingray))*
- [`3948d48`](https://github.com/MongoCamp/mongodb-driver/commit/3948d48029f9389e7b13f0e9961657ef9f4d1fb0) - 13 dependency updates for mongodb-driver *(commit by [@QuadStingray](https://github.com/QuadStingray))*


## [v2.7.0] - 2024-02-24
### :wrench: Chores
- [`0970eec`](https://github.com/MongoCamp/mongodb-driver/commit/0970eec2d2e99439cd0d9c864a20b193e0e58df2) - Prepare next 2.7.x versions *(commit by [@sfxcode](https://github.com/sfxcode))*


## [v2.6.9] - 2024-02-24
### :wrench: Chores
- [`f7b3fbc`](https://github.com/MongoCamp/mongodb-driver/commit/f7b3fbc319ad1918a1f214a1769c96b4277473de) - **Dependencies**: use last scala versions *(commit by [@sfxcode](https://github.com/sfxcode))*


## [v2.6.8] - 2023-11-21
### :recycle: Refactors
- [`292355c`](https://github.com/MongoCamp/mongodb-driver/commit/292355c1ca47fb8e79f98aadd01018eecf0e4451) - Use MaxWait also Pagination and other calls *(commit by [@QuadStingray](https://github.com/QuadStingray))*

### :wrench: Chores
- [`63c3b46`](https://github.com/MongoCamp/mongodb-driver/commit/63c3b466c1fafdf52eef0475027f883bd4387d9e) - dependency updates *(commit by [@QuadStingray](https://github.com/QuadStingray))*


## [v2.6.7] - 2023-11-04
### :white_check_mark: Tests
- [`bdd695b`](https://github.com/MongoCamp/mongodb-driver/commit/bdd695b956e30450be7a478539e4b5c3bf5b6852) - Added Java 21 to test *(commit by [@QuadStingray](https://github.com/QuadStingray))*

### :wrench: Chores
- [`a679168`](https://github.com/MongoCamp/mongodb-driver/commit/a6791682e8d7cf780a46a8d42ef7170122be4bd3) - fix build pipeline *(commit by [@QuadStingray](https://github.com/QuadStingray))*
- [`89484d4`](https://github.com/MongoCamp/mongodb-driver/commit/89484d41c613cbc65dd61320460d1da8125bb4ef) - update sbt to 1.9.7 *(commit by [@QuadStingray](https://github.com/QuadStingray))*


## [v2.6.5] - 2023-10-22
### :recycle: Refactors
- [`96203b8`](https://github.com/MongoCamp/mongodb-driver/commit/96203b88658b167bd30a3e006ca8a2aab89d0432) - GraalVm native configuration *(commit by [@QuadStingray](https://github.com/QuadStingray))*

### :wrench: Chores
- [`331b556`](https://github.com/MongoCamp/mongodb-driver/commit/331b5567d50a01b3c6093ebbd76334c4b5f929d8) - Found 11 dependency updates for mongodb-driver *(commit by [@QuadStingray](https://github.com/QuadStingray))*


## [2.6.4]() (2023-07-29)


### Maintenance

* **Dependencies:** mongo scala driver 4.10.2 ([faa22b0](https://github.com/MongoCamp/mongodb-driver/commit/faa22b041f84b290b72eae509ed6993ed571926e))

## [2.6.3]() (2023-05-12)


### Bug Fixes

* paginated aggregation with empty response ([0acf10c](https://github.com/MongoCamp/mongodb-driver/commit/0acf10cc1089da7f7f9411dfc44972609c3cab8e))


### Maintenance

* dependency update `lucene-queryparser` 9.5.0 -> 9.6.0 ([a71a599](https://github.com/MongoCamp/mongodb-driver/commit/a71a599071ae889a5df5f3b5ab5c254c7b29e0bf))

## [2.6.2]() (2023-04-29)


### Bug Fixes

* deploy_ghpages.sh wrong cname ([42bdf99](https://github.com/MongoCamp/mongodb-driver/commit/42bdf994c25940e717662d2b3671acd53fa6c797))


### Maintenance

* **Dependencies:** mongo scala driver 4.9.1 ([c1795d8](https://github.com/MongoCamp/mongodb-driver/commit/c1795d8374941ebc7ae4b91d12dd092e1651e4ef))

## [2.6.1]() (2023-04-01)


### Bug Fixes

* provided removed and docs fixed ([c18592d](https://github.com/MongoCamp/mongodb-driver/commit/c18592da3a53a5bf6098df03e6198c44334262c4))

## [2.6.0]() (2023-04-01)


### Bug Fixes

* compatibility for scala 2.12 in LuceneQueryConverter ([fdb1d35](https://github.com/MongoCamp/mongodb-driver/commit/fdb1d35e71c217b7b7cdaf25871e75e71a656b6c))
* pagination aggregation should always use the RAW-DAO ([0bf5dc9](https://github.com/MongoCamp/mongodb-driver/commit/0bf5dc9e52b3e281d6b3f2617d679db786c5a82c))


### Code Refactoring

* cleanup plugins ([5f3134d](https://github.com/MongoCamp/mongodb-driver/commit/5f3134da4d62ecd56335bbcc664e89c0f0137812))
* DocumentIncludes and MongoImplicits to own files ([753a633](https://github.com/MongoCamp/mongodb-driver/commit/753a63381dea71a92fa696aaa28f849580069af6))
* foreach moved to pagination trait ([ecbb62f](https://github.com/MongoCamp/mongodb-driver/commit/ecbb62f4a4a1f8b6fd1f4c1ee82dd56099567d79))
* foreach moved to pagination trait ([54dd250](https://github.com/MongoCamp/mongodb-driver/commit/54dd25072f7fb4091400a600129299e68908589c))


### Features

* Compact Method for complete user scope ([e567be7](https://github.com/MongoCamp/mongodb-driver/commit/e567be7fe2666d85ef8b96f98868a6f4844a6fe0))
* Compact Methods for Database or DAO ([0926b1d](https://github.com/MongoCamp/mongodb-driver/commit/0926b1da0ba3d80f0be1bb996fc18ff18a9db535))
* Foreach in Pagination Result ([1fe1d8b](https://github.com/MongoCamp/mongodb-driver/commit/1fe1d8ba31f34e13df2afc3d1c3c9ae1f6b034ea))
* Implicit for LuceneQuery to BsonDocument ([32f1029](https://github.com/MongoCamp/mongodb-driver/commit/32f10294baa8ef73bff2e26247f07e4639340ff3))
* Lucene Query can converted to Bson ([e56e5d4](https://github.com/MongoCamp/mongodb-driver/commit/e56e5d416535b21a4d2c92932db82b488a4321af))
* Pagination for MongoDb Search and Aggregation ([52abbe3](https://github.com/MongoCamp/mongodb-driver/commit/52abbe3f8b34a434e88b889b9f19a595037936ff))


### Maintenance

* **dependencies:** Found 7 dependency updates ([89a0e27](https://github.com/MongoCamp/mongodb-driver/commit/89a0e272072b8f9dfeefb920627a048091e08ca1))
* **plugins:** Found 5 dependency updates ([cc13a06](https://github.com/MongoCamp/mongodb-driver/commit/cc13a06bdb495cfa2518b44d21058928b32fac6a))


### Reverts

* sonatype removed by accident ([e320ed1](https://github.com/MongoCamp/mongodb-driver/commit/e320ed1eef7bb9ffad5234743f882f65ee1bf3dc))

## [2.5.4]() (2023-02-12)


### Maintenance

* **Dependencies:** mongo scala driver 4.9.0 ([356c7c4](https://github.com/MongoCamp/mongodb-driver/commit/356c7c42291ca7d3f7a7ad69a60dfac3493dbc9f))

## [2.5.3]() (2022-12-04)


### Maintenance

* **Dependencies:** mongo scala driver 4.8.0 ([2a3af87](https://github.com/MongoCamp/mongodb-driver/commit/2a3af879df3229fe44aca7dd92c6faefccdfa118))

## [2.5.1]() (2022-10-11)


### Maintenance

* **Dependencies:** mongo scala driver 4.7.2 ([f050d78](https://github.com/MongoCamp/mongodb-driver/commit/f050d78ac16e6cfbbf52c067a3eacd8091965bbb))

## [2.5.0]() (2022-07-27)


### Maintenance

* **Dependencies:** mongo scala driver 4.7.0 ([9e37be8](https://github.com/MongoCamp/mongodb-driver/commit/9e37be88878bfb27d1ba092a45fbb19c63e431e6))

## [2.4.9]() (2022-07-13)


### Bug Fixes

* recursive BsonConverter.asMap for List of Documents ([3c7d0c8](https://github.com/MongoCamp/mongodb-driver/commit/3c7d0c87096f0342936d38dd0e2fbd0c0bf64785))
* recursive BsonConverter.asMap for List of Documents ([901fb0d](https://github.com/MongoCamp/mongodb-driver/commit/901fb0d6670feb31697cd25b7b5eb326b2ac5695))


### Maintenance

* 2 dependency updates ([00d3202](https://github.com/MongoCamp/mongodb-driver/commit/00d3202c8d5449d54ce4d1d3b0f4a3b8ad28f045))

## [2.4.8]() (2022-06-29)

## [2.4.7]() (2022-06-27)


### Bug Fixes

* **Database:** Database Size ([c35778c](https://github.com/MongoCamp/mongodb-driver/commit/c35778c8e3cff94d0759a62c9400342e154c9c9d))


### Code Refactoring

* **Project:** moved to github mongocamp organization ([bb65f8b](https://github.com/MongoCamp/mongodb-driver/commit/bb65f8b87e6c77bd5976a1828595366e3e3953d2))


### Features

* Added MongoDb Listeners to MongoConfig (Command and Connection Pool) ([bbe77de](https://github.com/MongoCamp/mongodb-driver/commit/bbe77de2e7151ac3c00a38f38c3ed29c1da06388))
* installed pgp key from secret ([b15f232](https://github.com/MongoCamp/mongodb-driver/commit/b15f23295e831b498aec0b132dedcdbbcfd2d05b))


### Maintenance

* 7 dependency updates ([3e844ad](https://github.com/MongoCamp/mongodb-driver/commit/3e844ad65aeada7abc30cad8fa92e98a3882be59))
* **Dependencies:** mongo scala driver 4.6.1 ([6397659](https://github.com/MongoCamp/mongodb-driver/commit/63976595197ed9a75932803429347dd25666af86))
* **dependencies:** prepare release ([676cb29](https://github.com/MongoCamp/mongodb-driver/commit/676cb2964c5f11d42e1b08315e7fa538a7f5cf11))
* **dependencies:** update ([4f52595](https://github.com/MongoCamp/mongodb-driver/commit/4f52595ec2d99430669b0b032914f55f83c14abd))
* **dependencies:** update ([e3e073e](https://github.com/MongoCamp/mongodb-driver/commit/e3e073e28c497627df0d5da62235862f5ef600bc))
* **dependencies:** update ([cf7d00e](https://github.com/MongoCamp/mongodb-driver/commit/cf7d00e4991f5d6f453dc73ea8b05d9451a329c0))
* **dependencies:** update ([0fd5bb7](https://github.com/MongoCamp/mongodb-driver/commit/0fd5bb71aedacda535538c579891cff79efc27c9))
* Dependency Updates ([9e4658c](https://github.com/MongoCamp/mongodb-driver/commit/9e4658c210a1bbd869b5ff294e89349951eb1e23))
* Dependency Updates ([3f749c0](https://github.com/MongoCamp/mongodb-driver/commit/3f749c05300b23eaf48588966aec7a926f3c4f1c))
* **deps:** mongo scala driver 4.5.0 ([c547da7](https://github.com/MongoCamp/mongodb-driver/commit/c547da7bb78e60013ead92c814d5ef4646c5e76b))
* **deps:** mongo scala driver 4.5.1 ([208eb54](https://github.com/MongoCamp/mongodb-driver/commit/208eb54b58c616e19d515df18cfbf27bcdbe3b0a))
* **plugins:** Dependency Updates ([50c44a2](https://github.com/MongoCamp/mongodb-driver/commit/50c44a255a53721ea7dad36336b959290cb6c4e7))
* **version:** prepare next release version ([d01f042](https://github.com/MongoCamp/mongodb-driver/commit/d01f042043ac745320b01316f1493565acdcf2b2))
* **version:** prepare next release version ([0396f10](https://github.com/MongoCamp/mongodb-driver/commit/0396f1058a589836e09addf3a3648891929ecded))
* **version:** prepare next release version ([54c87c4](https://github.com/MongoCamp/mongodb-driver/commit/54c87c4f25ca2f77757f352df44cb6f4aca68314))
* **version:** prepare next release version ([5aa71df](https://github.com/MongoCamp/mongodb-driver/commit/5aa71df7fc3e875d48f950787c93024020a6d3e0))
* **version:** prepare next release version ([637f262](https://github.com/MongoCamp/mongodb-driver/commit/637f2629256785e754047e605f47cb5abc148f8d))


[v2.6.5]: https://github.com/MongoCamp/mongodb-driver/compare/v2.6.4...v2.6.5
[v2.6.7]: https://github.com/MongoCamp/mongodb-driver/compare/v2.6.6...v2.6.7
[v2.6.8]: https://github.com/MongoCamp/mongodb-driver/compare/v2.6.7...v2.6.8
[v2.6.9]: https://github.com/MongoCamp/mongodb-driver/compare/v2.6.8...v2.6.9
[v2.7.0]: https://github.com/MongoCamp/mongodb-driver/compare/v2.6.10...v2.7.0
[v2.8.0]: https://github.com/MongoCamp/mongodb-driver/compare/v2.7.0...v2.8.0
[v2.8.1]: https://github.com/MongoCamp/mongodb-driver/compare/v2.8.0...v2.8.1
[v3.0.0]: https://github.com/MongoCamp/mongodb-driver/compare/v2.8.1...v3.0.0
[v3.0.1]: https://github.com/MongoCamp/mongodb-driver/compare/v3.0.0...v3.0.1
[v3.0.2]: https://github.com/MongoCamp/mongodb-driver/compare/v3.0.1...v3.0.2
[v3.0.3]: https://github.com/MongoCamp/mongodb-driver/compare/v3.0.2...v3.0.3
[v3.0.8]: https://github.com/MongoCamp/mongodb-driver/compare/v3.0.7...v3.0.8
[v3.0.7]: https://github.com/MongoCamp/mongodb-driver/compare/v3.0.6...v3.0.7
[v3.0.9]: https://github.com/MongoCamp/mongodb-driver/compare/v3.0.8...v3.0.9
[v3.0.10]: https://github.com/MongoCamp/mongodb-driver/compare/v3.0.9...v3.0.10
[v3.0.11]: https://github.com/MongoCamp/mongodb-driver/compare/v3.0.10...v3.0.11
[v3.0.12]: https://github.com/MongoCamp/mongodb-driver/compare/v3.0.11...v3.0.12
[v3.1.0]: https://github.com/MongoCamp/mongodb-driver/compare/v3.0.12...v3.1.0
[v3.1.1]: https://github.com/MongoCamp/mongodb-driver/compare/v3.1.0...v3.1.1
[v3.2.0]: https://github.com/MongoCamp/mongodb-driver/compare/v3.1.1...v3.2.0
[v3.2.1]: https://github.com/MongoCamp/mongodb-driver/compare/v3.2.0...v3.2.1
[v3.2.3]: https://github.com/MongoCamp/mongodb-driver/compare/v3.2.1...v3.2.3
[v3.2.4]: https://github.com/MongoCamp/mongodb-driver/compare/v3.2.3...v3.2.4
[v3.3.0]: https://github.com/MongoCamp/mongodb-driver/compare/v3.2.4...v3.3.0
[v3.3.1]: https://github.com/MongoCamp/mongodb-driver/compare/v3.3.0...v3.3.1
[v3.3.2]: https://github.com/MongoCamp/mongodb-driver/compare/v3.3.1...v3.3.2
[v3.3.3]: https://github.com/MongoCamp/mongodb-driver/compare/v3.3.2...v3.3.3
[v3.3.4]: https://github.com/MongoCamp/mongodb-driver/compare/v3.3.3...v3.3.4
[v3.3.5]: https://github.com/MongoCamp/mongodb-driver/compare/v3.3.4...v3.3.5
[v3.3.7]: https://github.com/MongoCamp/mongodb-driver/compare/v3.3.6...v3.3.7
[v4.0.0]: https://github.com/MongoCamp/mongodb-driver/compare/v3.3.7...v4.0.0
[v4.0.1]: https://github.com/MongoCamp/mongodb-driver/compare/v4.0.0...v4.0.1
[v4.0.2]: https://github.com/MongoCamp/mongodb-driver/compare/v4.0.1...v4.0.2
[v4.0.3]: https://github.com/MongoCamp/mongodb-driver/compare/v4.0.2...v4.0.3
[v4.0.4]: https://github.com/MongoCamp/mongodb-driver/compare/v4.0.3...v4.0.4
