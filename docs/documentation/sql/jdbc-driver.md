# JDBC driver

The JDBC driver is a way to use the SQL queries in your application and run them like a 'normal' SQL database. The driver is based on the [MongoSqlQueryHolder](queryholder.md) to convert the SQL query to a Mongo query and execute it on the MongoDB database.

## Usage

### Register Driver
The driver is registered automatically through the Java `ServiceLoader` (`META-INF/services/java.sql.Driver`). In some environments you have to register the driver manually. This is the case for example in the tests. `DriverManager` discovers drivers with the `ServiceLoader` of the system class loader, and `getConnection` only returns a driver that the calling class's class loader can also load (the same driver class). Under sbt (layered class loaders) and in containers with isolated class loaders the driver is not visible through the system class loader, so `DriverManager.getConnection` fails with "No suitable driver"; call `DriverManager.registerDriver(new MongoJdbcDriver())` from your own code in that case. This is a class loader effect, not a defect of the service registration.

<<< @/../src/test/scala/dev/mongocamp/driver/mongodb/jdbc/BaseJdbcSuite.scala#register-driver

After the driver is registered you can use the driver like a normal [JDBC driver](https://www.baeldung.com/java-jdbc).

### Connection URL

The URL has the format `jdbc:mongodb://[username:password@]host1[:port1][,host2[:port2],...[,hostN[:portN]]][/[database][?options]]`. The schemes `mongodb://` and `mongodb+srv://` are accepted, with or without the `jdbc:` prefix.

### Driver properties

Additional settings are passed as `java.util.Properties`.

| Property | Description | Default |
|---|---|---|
| `user` | user name | |
| `password` | password | |
| `auth_database` | database used for authentication | `admin` |
| `appName` | application name sent to the server (URL option `appName` wins) | `mongocampdb-app` |
| `database` | database to use | `admin` |

<<< @/../src/test/scala/dev/mongocamp/driver/mongodb/jdbc/JdbcPropertiesSuite.scala#jdbc-properties

### Liquibase

The driver can be used to migrate your database with Liquibase, see `LiquibaseJdbcSuite` in the tests of the repository for an example. The `mergeColumns` change works too: its `UPDATE ... SET c = a || ' ' || b` runs as an update pipeline (MongoDB 4.2 or newer).

:::tip
The most default sql statements are supported, but because the difference between MongoDb and SQL the driver can't support SQL statements with subselects. 
:::

### Connection URL
The URL (without the `jdbc:` prefix) is parsed as a MongoDB connection string, so its options are applied: `tls`, `authSource`, `replicaSet`, timeouts such as `serverSelectionTimeoutMS`, credentials in the URL (`jdbc:mongodb://user:password@host:27017/db`) and `mongodb+srv://` hosts. The `user` and `password` properties (both required) are only used when the URL contains no credentials. For those credentials the authentication database is the URL option `authSource`, then the `auth_database` property, then `admin`. Without pool options in the URL the library defaults apply (max pool size 50, max idle time 60s); the `appName` URL option wins over the `appName` property (default `mongocampdb-app`).

### Error behavior
`execute` and `executeQuery` throw a `java.sql.SQLException` when the SQL cannot be parsed, is not supported, or fails on execution (including `null` SQL), instead of returning `false` or an empty result set. Unsupported statements (for example `CREATE VIEW`, also when issued by a Liquibase changelog) now fail with a `SQLException` instead of being silently ignored.

### Closing
`close()` is idempotent on connections, statements and result sets, so calling it again on a closed object does nothing. Closing a connection releases its MongoDB client. A closed connection rejects every `createStatement` and `prepareStatement` overload with a `java.sql.SQLException`, and a statement created earlier throws a `java.sql.SQLException` when executed. The same holds for `getMetaData()`, for `DatabaseMetaData` objects obtained earlier, and for the result sets and statements of the connection: they report `isClosed()` and throw (this includes `insertRow`, `updateRow`, `deleteRow` and `refreshRow`). None of them reconnects, so no new client is created after `close()`. `isValid()` returns `false` on a closed connection instead of throwing. A statement that is already running while another thread closes the connection may still finish. Most other methods of a closed object throw a `java.sql.SQLException`, except a few plain getters and setters: `getFetchSize` and `isReadOnly` still return their value, and `getQueryTimeout` / `setQueryTimeout` keep working on a closed statement.

### Query timeout
`Statement.setQueryTimeout(seconds)` bounds every server operation the statement runs (the aggregation of a `SELECT`, `INSERT`, `UPDATE`, `DELETE`, index and table statements) and the row operations of its result set (`insertRow`, `updateRow`, `deleteRow`, `refreshRow`). The timeout is sent to the server as `maxTimeMS`, so the server stops the operation when it runs too long, and the statement throws a `java.sql.SQLTimeoutException` (a `SQLException`) with the driver exception as cause; the client waits five seconds longer than the timeout. Without a `setQueryTimeout` call there is no server limit and the client waits 10 seconds for the result, as in 3.3.7 (`getQueryTimeout` returns 10); a query that takes longer throws `SQLTimeoutException` on the client while the server finishes it. `setQueryTimeout(0)` means no limit at all (no `maxTimeMS`, the client waits without limit), and a negative value throws a `SQLException`. Works with MongoDB 4.4 and later.

### Reading columns
The label based getters of `ResultSet` (`getString`, `getInt`, `getBoolean`, `getObject`, `getTimestamp`, `getNString`, `getClob`, `getCharacterStream`, `getAsciiStream`, ...) throw a `java.sql.SQLException` for a column that is not part of the result. A column that exists in the result but is missing in the current row (documents of a collection do not all have the same fields) is SQL NULL, which is standard JDBC: the object getters return `null` (`rs.getString("x")` may be `null`, also `getBigDecimal`, `getBytes`, `getDate`, `getTime`, `getTimestamp`), the primitive getters return `0` or `false`, and `wasNull()` returns `true` right after reading such a value (and `false` after a present value). `getNString`, `getClob`, `getCharacterStream` and `getAsciiStream` read the value as text (`getAsciiStream` as US-ASCII); the `getNCharacterStream`, `getNClob`, `getBinaryStream` and `getUnicodeStream` getters are not supported (the last two return `null`). `findColumn` throws a `java.sql.SQLException` for an unknown label as well, instead of returning `0`.

The numeric getters read the stored type exactly: `getLong` and `getBigDecimal` return Int32, Int64 and Decimal128 values without rounding through `double`, a Double is truncated by `getLong`/`getInt`. In `getInt` and `getLong` values outside the target range saturate (`getInt` of `3000000000` is `Int.MaxValue`, `getLong` of Decimal128 `1E+20` is `Long.MaxValue`), by label and by index; NaN reads as `0`. A string column is parsed as a number (`"12"`, `"1e3"`), `getBigDecimal` keeps the scale of the text (`"1.50"`); a string that is no number reads as `0`. `getBigDecimal` of NaN or Infinity throws a `java.sql.SQLException`.

### The `_id` column
`SELECT *` (also `SELECT p.*`) returns the `_id` column, so `SELECT * FROM people WHERE _id = ?` can be read back by `_id`. A selection of single columns returns only those columns: `SELECT name` hides `_id`, `SELECT _id, name` keeps it, and `SELECT _id AS docId` returns the document id as the column `docId`.

### Column lists, `table.*` and aliases
`ResultSetMetaData.getColumnCount()` equals the number of column labels, and every index from 1 to the count has a label, name and type, so reading by index and by label returns the same value (a column missing in a row is NULL, `wasNull()` is `true`). The labels follow the select list in order.

- A column qualified with its table or alias (`SELECT p.name`, `SELECT people.name`) is labelled with the plain column name (`name`), an alias is the label (`SELECT name AS n`). A nested path keeps its path as label (`SELECT address.city` is labelled `address.city` and returns the nested value).
- Two columns with the same label (`SELECT p.name, o.name`) are ambiguous and throw a `java.sql.SQLException` (`ambiguous column 'name', use an alias`).
- `table.*` returns only the fields of that table (nested document of the alias or joined collection, `_id` included): `SELECT p.*` returns the fields of `people`, `SELECT o.*` the fields of `orders`.
- `*` expands every table of the FROM clause in FROM order, like `p.*, o.*`; there are no nested alias documents (`p`, `o`) as extra columns, with and without aliases. A field name that exists in several tables (for example `_id`) is one column holding the value of the later table; `p.*, o.*` behaves the same.
- `*` and `table.*` can be combined with further columns and aliases (`SELECT p.*, o.total AS amount`, `SELECT *, name AS n`). The select list is evaluated in order and a later item wins: `SELECT p.*, p.age AS name` and `SELECT name AS age, *` have one column of the colliding name (a document cannot hold a field twice). That column sits at the position of the aliased item, the other expanded columns keep their order.
- Next to `*` / `table.*` only columns and aliased columns are supported. An expression (literal, arithmetic, function) or a nested path without alias is rejected with a `java.sql.SQLException`; so is an unknown qualifier (`SELECT x.* FROM people p`).
- Which table a column name belongs to follows one rule for every clause, see [Column names](index.md#column-names). Two items that resolve to the same column are one column: `SELECT p.name, name FROM people p` and `SELECT p.name, p.name`. In a join `name` is read from the merged row and is another column than `p.name`, so `SELECT p.name, name` with a join is rejected as ambiguous.
- The value of a nested path label (`address.city`) is available for reading only: `MongoDbResultSet.getDocument` and `insertRow` / `updateRow` / `deleteRow` do not contain it.
- A join addresses an unaliased table by its table name like an alias: `SELECT * FROM people JOIN orders ON people.id = orders.personId WHERE people.id = 1`, `SELECT people.*, orders.total ...` and the comma join with the condition in `WHERE` work like the aliased form, and the joined fields are part of the row in both forms.
- A `GROUP BY` key is labelled with its plain name (`GROUP BY p.age` gives the column `age`), also next to `count(*)`. An aggregate without alias is labelled with its text (`sum(p.age)`), also when the text contains a dot: the row holds it as one flat key (also in `MongoDbResultSet.getDocument` and the rows of `MongoSqlQueryHolder.run`).

### Unsupported parameter methods
`setNString`, `setCharacterStream`, `setNCharacterStream`, `setClob` and `setNClob` bind the text like `setString` (readers are read completely, or up to the given length). Parameter types without a SQL representation (`setBlob`, `setBinaryStream`, `setAsciiStream`, `setUnicodeStream`, `setRef`, `setRowId`, `setSQLXML`, `setArray`) throw a `java.sql.SQLFeatureNotSupportedException` instead of silently doing nothing. `execute(sql)` makes its result available through `getResultSet`.

### Metadata, URL and client info
`DatabaseMetaData` methods that read from the server (`getTables`, `getColumns`, `getSchemas`, `getPrimaryKeys`, `getIndexInfo`) throw a `java.sql.SQLException` (with the original exception as cause) when the server cannot be reached or the call fails. `DatabaseMetaData.getURL` returns the URL the connection was created with, without the `jdbc:` prefix. User name, password and credential bearing options (`authMechanismProperties` and every option whose name contains `password`, `secret` or `token`) are left out. The URL is rebuilt from the parsed connection string, so credentials never appear, also not with `#` in the password; an `@` in the database name or query is kept; unix socket hosts and `/ ? # % +` in the database name and `/ ? # % +` and space in the collection name stay percent encoded. Options that need credentials (for example `authMechanism=SCRAM-SHA-256`) may not parse when the returned URL is used on its own, because the credentials are dropped. `getURL` does no network or DNS lookup. For `mongodb+srv` URLs only the options written in the URL are shown, not the options that the DNS TXT record of the host adds when the connection is opened. `Connection.setClientInfo("ApplicationName", ...)` only changes the value returned by `getClientInfo`; the application name sent to the server is the one from the URL (`appName=...`) or the connection properties, so set it there.

### Column analysis of getColumns
`getColumns` derives the columns of a collection from a random sample of 1000 documents (property `dev.mongocamp.mongodb.jdbc.schemaSampleSize`, `0` analyses every document). Collections with at most that many documents are analysed completely; in larger collections a rarely used field may be missing. It runs no count query. For collections larger than the sample, the set of columns, `DATA_TYPE` / `TYPE_NAME` (the alphabetically first type found in the sample) and `ORDINAL_POSITION` may differ from call to call; `0` makes them deterministic.

### Metadata patterns
The pattern arguments of `getTables`, `getColumns` and `getSchemas` (`schemaPattern`, `tableNamePattern`, `columnNamePattern`) are JDBC search patterns, not regular expressions: `%` matches any sequence of characters, `_` any single character, and the whole name has to match, so a pattern without wildcards is an exact match. The escape character is the backslash (`getSearchStringEscape`): `\%` and `\_` stand for a literal `%` and `_` (a backslash before any other character, or at the end, is a literal backslash). Every other character, including regex characters such as `.`, `(` or `$`, is literal. `null` and the empty string match everything. The `schema` and `table` arguments of `getIndexInfo` and `getPrimaryKeys` are plain names: they are compared for equality, and `null` or the empty string returns the indexes and primary keys of all schemas or tables. Earlier versions applied the arguments as regular expressions (`getColumns`, `getIndexInfo` and `getSchemas` threw a `NullPointerException` for a `null` pattern or name; `getTables` accepted `null`).

### Result size
`setMaxRows(n)` is supported and limits the rows of all following queries of the statement (`0` means unlimited; an explicit smaller SQL `LIMIT` still wins).

### Fetch size and streaming

Without a fetch size (`setFetchSize(0)`, the default) a result set is loaded completely into memory. `setFetchSize(n)` with `n > 0` is the opt in to streaming: a `SELECT` is then read lazily with a server cursor in batches of `n` rows, so large collections do not have to fit into memory.

* Only a `SELECT` streams. `INSERT`, `UPDATE`, `DELETE`, DDL and metadata queries stay materialised, and an aggregate without `GROUP BY` over no rows still gives its one row.
* `executeQuery` waits for the first batch. An error or a timeout before the first row is thrown by `executeQuery`, a later one is thrown by `ResultSet.next()` (as `SQLException`, a timeout as `SQLTimeoutException`). `setQueryTimeout` applies to every batch; without `setQueryTimeout` each wait for a batch is the default client wait (10 seconds, `0` waits without limit). A timeout ends the result set: the cursor is cancelled and every further `next()` throws.
* The metadata of `SELECT *` is built from the rows of the first batch. A field that appears only in later rows is not a column; use an explicit select list, or no fetch size, for heterogeneous documents. An explicit select list is the same in both modes.
* `ResultSet.isLast()` and `isAfterLast()` look one row ahead and can wait for the next batch.
* A streaming result set holds a cursor on the server. Close the result set (try-with-resources) when you stop reading before the end. The cursor is also released when the statement runs another query, when the statement is closed and when the connection is closed.
* Closing a result set (or its statement or connection) from another thread ends a reader that waits for the next batch with `SQLException`. Cancelling the cursor is asynchronous: the server releases it a moment after `close()`.
* The registry of the connection holds open streaming result sets weakly. A result set that is neither read to the end nor closed and is garbage collected releases its server cursor only through the server's idle cursor timeout, so close result sets explicitly.
* `updateRow`, `insertRow` and `deleteRow` during streaming change the collection while the cursor is open: changed or inserted documents can show up in later batches.
* `ResultSet.getFetchSize()` returns the fetch size of a streaming result set and `1` for a materialised one.
* Use `setMaxRows` or `LIMIT` to bound the rows of a query.

### Prepared Statements
Parameters set with `setString` or `setObject(String)` are escaped as SQL string literals (a single quote is written as two single quotes), so a value can never end the literal and change the statement. A backslash is a normal character and is not doubled; the SQL parser cannot read a backslash directly in front of a quote, so such a value (for example `a\'b`) is rejected with a `SQLException` instead of being bound. A `?` inside a string literal, a quoted identifier or a comment (`--`, `/* */`) is not treated as a placeholder, and a `?` inside a bound value is not substituted again. Backtick quoted identifiers are skipped too, square bracket quoting is not (a `?` inside `[...]` is a placeholder, so array literals can contain parameters). `setObject` with an `Iterable`, a `java.util.Collection` (`List`, `Set`, ...), a `java.util.Map`, an array (`Array[String]`, `Array[Int]`, ...) or `Array[Byte]` is converted through JSON (as text only for `getString` and for `Array[Byte]`, see below; 3.3.7 bound the unquoted `toString` of a top-level `java.util.Collection`, `java.util.Map` or array, while a Java collection, map or array nested inside an `Iterable` was bound as its quoted `toString`). A `Document` (`org.mongodb.scala.Document`, immutable or mutable) is rendered as a JSON object exactly like a `Map` (ObjectId and dates inside become strings; 3.3.7 rendered it as an array of `{"_1":..,"_2":..}` pairs). The keys of a Java or Scala map and of a `Document` keep their insertion order. A `Map` (Java or Scala, also mutable) is rendered as a JSON object (3.3.7 rendered a Scala `Map` as an array of key/value pairs and a `java.util.Map` as its `toString`). Collections, maps and arrays (also primitive arrays) nested inside such a value, at any depth and in any mix of Java and Scala types, render exactly like the equivalent nested Scala `Seq` or `Map` (a nested array is a nested JSON array, never a `toString`). A value that contains itself, is nested deeper than 100 levels, or a map (Java or Scala) with two keys that render to the same text is rejected with a `java.sql.SQLException`.

A `Map`, `java.util.Map` or `Document` parameter is stored (`INSERT ... VALUES`, `UPDATE ... SET`) as an embedded document, and a `List`, `Set` or array (not `Array[Byte]`) as an array, at any depth. Such a parameter is not part of the SQL text: the statement keeps a named placeholder (`:mongocamp_p<index>`, the name is reserved) and the value is handed to the SQL layer as BSON, so a quote or a backslash in a value or key is stored unchanged. The value is converted through its JSON form: ObjectId and dates are strings, an integer in the `Int` range is `Int32` (also a `Long`), a larger integer is `Int64`, `BigDecimal("1.5")` is a `Double` and `BigDecimal("1.50")` a `Decimal128`, binary values and a nested `Array[Byte]` are an array of `Int32`. Use the DAO for exact BSON types. In a `WHERE` the parameter is compared with exact equality (`data = ?`, like `$eq`): the key order and the elements must match, and a key can never act as a query operator. The placeholder is supported as the value of a comparison, in `INSERT ... VALUES` and `UPDATE ... SET`; it is rejected on the left side of a comparison, in `LIMIT` and `OFFSET` and as an element of an array literal (`[?, 2]`; pass the whole array as one parameter). `setObject` rejects a key that starts with `$` or contains a `.` (at any level, also inside a list, `Option` or case class) with a `java.sql.SQLException`, because a `$` key is an operator in a filter and MongoDB before 5.0 refuses dots in field names. The text returned by `getString` is the JSON text of the value. `setObject` writes only the known number types (`Byte`, `Short`, `Int`, `Long`, `Float`, `Double`, `BigDecimal`, `BigInteger`, `BigInt`, `AtomicInteger`, `AtomicLong`, `Decimal128`) and `Boolean` unquoted into the SQL text, every other `Number` is quoted like any other object. (`LongAdder`, `DoubleAdder` and custom `Number` types are therefore stored as strings). `IN (?)` with a `List` compares the whole array (`$in: [[1, 2]]`), the list is not expanded into the elements. A rejected `setObject` call leaves no value bound for that index. `NaN` and the infinities are not representable in JSON: as a top-level parameter they are stored as the strings `"NaN"` and `"Infinity"` (the sign of `-Infinity` is lost), inside a `Map` or `List` they become BSON `null`.

### Batches
`addBatch(sql)` and `addBatch()` (the prepared SQL with the current parameters, rendered at the call, so the parameters can be changed and reused for the next entry) collect statements, `executeBatch()` runs them in order and returns one update count per entry, exactly the number `executeUpdate` gives for the same statement (modified documents for an `UPDATE`, deleted for a `DELETE`, inserted rows for an `INSERT`, so a multi-row `VALUES` insert counts its rows and an `UPDATE` of an unchanged document counts 0). Consecutive `INSERT`s into the same collection are sent as one ordered `insertMany` (one server round trip), every other entry runs as its own statement.

* A `SELECT` entry (or an entry that does not parse) is rejected by `executeBatch` with a `java.sql.BatchUpdateException` before anything runs; `addBatch` does not check the text.
* If an entry fails (for example a duplicate key), `executeBatch` throws a `BatchUpdateException` whose `getUpdateCounts` holds the counts of the completed entries, and `Statement.EXECUTE_FAILED` for a multi-row entry of which only some rows were inserted. A failing entry of which no row was inserted (a single-row insert, or a multi-row insert failing on its first row) is not in the array, so its length equals the index of that entry. Entries before the failure stay, later entries are not executed. Inserts are not atomic across a failure. A failure that is not a write error (timeout, network) during an insert group does not say how many rows arrived, so the counts may understate what was inserted.
* The batch is cleared after `executeBatch`, also on failure; `clearBatch()` clears it explicitly. An empty batch returns an empty array.
* `executeBatch` closes an open streaming result set of the statement, like every query of the statement.
* Batch entries are parsed without the parse cache.

### Parse cache
Parsed SQL statements are cached by their SQL text (property `dev.mongocamp.mongodb.sql.parseCacheSize`, default 256, 0 or a negative value turns the cache off, an invalid value falls back to 256). Only texts up to 16 KB (16 * 1024 characters) are cached. The cache only helps identical SQL text: a prepared statement renders its scalar parameter values into the text, so a changing scalar value is a new text and is parsed again (Map, Document and List parameters are bound as placeholders and keep the text the same). Parse errors are not cached.

### String literals and LIKE
The SQL text, including bound parameters, follows the rules in [String literals and LIKE](index.md#string-literals-and-like): `LIKE ?` needs a parameter bound to a string, the pattern is anchored and case-insensitive, and a bound string with regex characters is matched literally.
