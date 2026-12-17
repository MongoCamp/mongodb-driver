# SQL Support

Since Version 2.7.1 the driver supports [SQL queries](queryholder.md) on MongoDB. The SQL queries are converted to MongoDB queries and could executed on the MongoDB database. 

The driver also supports a [JDBC driver](jdbc-driver.md) to use the SQL queries in your application and migrate your database with liquibase for example.

## Supported statements

| Statement | Supported | Note |
|---|---|---|
| `SELECT` | yes | see the features below |
| `INSERT` | yes | |
| `UPDATE` | yes | |
| `DELETE` | yes | |
| `TRUNCATE TABLE` | yes | executed as a `DELETE` without condition |
| `CREATE INDEX` | yes | including `UNIQUE` and multiple columns |
| `DROP TABLE` | yes | |
| `DROP INDEX` | yes | the collection must be part of the name, e.g. `DROP INDEX people.idx_name` |
| `SHOW TABLES` | yes | |
| `SHOW DATABASES` / `SHOW SCHEMAS` | yes | |
| `CREATE TABLE`, `ALTER TABLE` | yes | handled by the query holder, not covered by the SQL test suites |
| `EXECUTE` | partly | only `current_schema` |
| `DROP DATABASE` | no | is parsed, but not executed |
| Subselects | no | |

Other statement types throw a `SqlCommandNotSupportedException`.

## Supported SELECT features

* `WHERE` with `AND` / `OR` and comparison operators
* `IN` / `NOT IN`
* `BETWEEN` / `NOT BETWEEN`
* `IS NULL` / `IS NOT NULL`
* `JOIN` (converted to a `$lookup`), tables with or without alias, also the comma join with the condition in `WHERE`
* `GROUP BY` and `HAVING`
* `ORDER BY`
* `LIMIT` and `OFFSET`
* `DISTINCT`
* aggregate functions like `count(*)` and `sum(...)`
* `*`, `table.*` and aliases in one select list (later item wins, `*` expands every table of the FROM clause, see [JDBC driver](jdbc-driver.md#column-lists-table-and-aliases))

## Column names

One rule finds the column of a name in every clause: the select list, `ON`, `WHERE`, `GROUP BY`, aggregate arguments (`sum(age)`), `HAVING` and `ORDER BY`.

* A qualified column `t.col` is read from the table or alias `t`. Once a table has an alias, its table name is no qualifier any more: `SELECT people.name FROM people p` and `... FROM people p JOIN orders o ON p.id = o.pid WHERE orders.total > 1` throw `unknown table or alias`.
* A dotted name whose first part is no table or alias of the FROM clause is a nested field: `address.city`, `p.address.city`.
* A column without qualifier belongs to the only table of the FROM clause, with or without alias (`SELECT name FROM people p WHERE age > 30 ORDER BY name`). In a join it is read from the merged row of all tables in FROM order: a field that exists in several tables has the value of the later table, like `*`. The driver knows no schema and cannot report such a column as ambiguous, so qualify a column whose name exists in more than one table.
* In `ON` one side is a column of the joined table, the other a qualified column of an earlier table, in either order.
* A `GROUP BY` key is matched by the column it resolves to: after `GROUP BY p.age` the key can be selected, sorted and filtered as `p.age` or `age` (`ORDER BY p.age`, `HAVING p.age > 30`). Keys with the same plain name from different tables (`GROUP BY p.age, o.age`) stay separate keys; select them with aliases (`SELECT p.age AS pa, o.age AS oa`), without aliases both are labelled `age` and the query is rejected as ambiguous.

## String literals and LIKE

* **Quotes:** a doubled single quote decodes to one quote (`'it''s'` is `it's`), in `WHERE`, `INSERT`, `UPDATE` and `LIKE` patterns. This is the only escape in a plain literal.
* **Backslash:** a backslash is an ordinary character (the SQL parser has no backslash escape): `name = 'a\b'` compares with the three characters `a`, `\`, `b`, and `'a\'` is the literal `a\` (the quote after the backslash closes it). A quote that continues the literal after a backslash cannot be parsed: `'a\'b'` throws a `SQLException` ("The given SQL is not parsable"), and `'a\''` (an unterminated literal after the backslash) throws a `SQLException` as well, with the parser's `TokenMgrException` as cause (earlier versions let the `TokenMgrException` escape from `MongoSqlQueryHolder`; JDBC already reported it as `SQLException`).
* **`'null'`:** `WHERE x = 'null'` compares with the string `null`. It does not match a `null` or a missing field; use `x IS NULL` for those (earlier versions turned the literal into a Mongo `null`).
* **Literal patterns only:** the right-hand side of `LIKE` has to be a string literal (or a `?` parameter bound to a string). `col LIKE other_col`, a number, a function call or a parameter bound to a non-string throws an `IllegalArgumentException` ("LIKE requires a string literal on the right-hand side ...", a `SQLException` through JDBC). There is no fallback to another evaluation.
* **Anchored match:** the pattern has to match the whole value (`'a%'` matches `ab`, not `xab`; `'a'` matches only `a`). `%` is any sequence, `_` exactly one character, every other character is literal.
* **Case and line breaks:** matching is always case-insensitive and `.` (from `_` and `%`) also matches line breaks, because the query uses the regex options `is`.
* **Several `%`:** consecutive `%` collapse to one (`'a%%b'` is `'a%b'`, `'%%'` is `'%'`).
* **`NOT LIKE`, `ILIKE`, `NOT ILIKE`:** `NOT LIKE` negates the match. `ILIKE` is parsed and behaves exactly like `LIKE` (which is already case-insensitive).
* **`ESCAPE`:** `LIKE 'a!%b' ESCAPE '!'` takes a single character literal; the escape character followed by `%`, `_` or itself is that literal character, anything else throws an `IllegalArgumentException`. Without `ESCAPE` a backslash in a pattern is a normal character.
* **Shared translation:** the SQL `LIKE` and the JDBC `DatabaseMetaData` patterns (`getTables`, `getColumns`, `getSchemas`) use the same pattern translation, but the metadata methods compare in Java, with the backslash as fixed escape character and a case-sensitive match.
