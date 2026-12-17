# SQL Converter to Mongo Query

The MongoSqlQueryHolder provides a way to convert a SQL query to a Mongo query and execute it on a Mongo database.

## Usage

Initialize the query holder with the SQL query you want to analyse or execute.

<<< @/../src/test/scala/dev/mongocamp/driver/mongodb/sql/SelectSqlSuite.scala#initialize-query-holder

In most cases you simply want to run the query and get the result as a `Seq[Document]`. 
::: tip
`run` returns an `Observable[Document]`; use `.resultList()` (extension method from `import dev.mongocamp.driver.mongodb._`) to get a `Seq[Document]`.
:::
<<< @/../src/test/scala/dev/mongocamp/driver/mongodb/sql/SelectSqlSuite.scala#query-holder-run

You can also get the information about the collection and the keys that are used in the query.

<<< @/../src/test/scala/dev/mongocamp/driver/mongodb/sql/SelectSqlSuite.scala#extract-collection
<<< @/../src/test/scala/dev/mongocamp/driver/mongodb/sql/SelectSqlSuite.scala#select-keys

In some cases you need the information about the function calls in the query, for example in your own [jdbc driver](jdbc-driver.md) implementation. Because the difference of MongoDb and SQL for example a sql `select count(*) from empty-collection` is a list documents with one element and the MongoDb has no document in it.

<<< @/../src/test/scala/dev/mongocamp/driver/mongodb/sql/SelectSqlSuite.scala#has-function-call


## Details

### run

The signature is `run(provider: DatabaseProvider, allowDiskUsage: Boolean = true, maxRows: Int = 0): Observable[Document]`. `allowDiskUsage` is passed on to aggregation pipelines, `maxRows` greater than 0 limits the rows of a `SELECT`. The overload `run(provider, allowDiskUsage, maxRows, maxTime: Duration)` gives every server operation of the statement the operation timeout `maxTime`: the driver sends it as `maxTimeMS` and the server stops the operation when it is exceeded (`com.mongodb.MongoOperationTimeoutException`). `Duration.Inf` or zero means no limit.

### getCollection

`getCollection` returns the collection name. If the SQL statement contains a schema (database), the format is `database:collection`, otherwise it is just the collection name.

### Errors

| Situation | Exception |
|---|---|
| SQL can't be parsed | `java.sql.SQLException` |
| More than one statement in the SQL string | `IllegalArgumentException` ("only one statement is supported") |
| Statement type is not supported (see [supported statements](index.md#supported-statements)) | `SqlCommandNotSupportedException` |

## LIKE

`LIKE` is translated to an anchored, case-insensitive regular expression that has to match the whole value: `%` matches any sequence of characters (consecutive `%` collapse to one), `_` matches exactly one character and all other characters, including regex metacharacters like `.` or `(`, are matched literally. `NOT LIKE` negates the match. `LIKE ... ESCAPE 'c'` is supported with a single character: the escape character followed by `%`, `_` or itself stands for that literal character (`name LIKE 'a!%b' ESCAPE '!'` matches `a%b`). An `ESCAPE` that is not a single character string literal, an escape character followed by any other character, or a pattern ending with the escape character throws an `IllegalArgumentException` (a `SQLException` through JDBC). The right side has to be a string literal or a parameter bound to a string, otherwise an `IllegalArgumentException` is thrown. See [String literals and LIKE](index.md#string-literals-and-like) for all literal rules.
