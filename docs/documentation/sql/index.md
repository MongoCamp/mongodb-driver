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
* `JOIN` (converted to a `$lookup`), tables with or without alias, also the comma join with the condition in `WHERE` (`FROM a, b WHERE a.id = b.aid`, several comma joins, operands in either order)
* `GROUP BY` and `HAVING`
* `ORDER BY`
* `LIMIT` and `OFFSET`
* `DISTINCT` (groups by the selected columns, so `SELECT DISTINCT fruit, count(*)` counts per value)
* aggregate functions like `count(*)`, `sum(...)`, `avg(...)`, `min(...)` and `max(...)`, with and without `GROUP BY`, also with `DISTINCT` (`count(DISTINCT account)`). The argument is a column. `count(*)` and `count(1)` count rows, `count(x)` counts the rows where `x` is not `NULL` or missing, and `DISTINCT` uses each distinct non-`NULL` value once (the distinct values of one group are collected in one document, so very many distinct values per group can hit the 16 MB document limit or the `$group` memory limit). Other functions and expressions (`lower(name)`, `sum(age) + 1`, `CASE`) and plain columns that are no group key are rejected in `HAVING` of any query with `GROUP BY`, `DISTINCT` or aggregate functions and in `ORDER BY` of a query with `GROUP BY` or `DISTINCT`. An aggregate query without `GROUP BY` and `DISTINCT` returns at most one row, so its whole `ORDER BY` (plain columns, positions, expressions, other functions) is ignored; its `HAVING` is validated as above. `HAVING` is evaluated like `WHERE` (MongoDB `$match`): a comparison with a `NULL` aggregate, for example `HAVING max(age) <> 5` over an empty input, keeps the row, SQL would drop it. An aggregate may also appear only in `HAVING` or `ORDER BY`, and aggregates match case-insensitively (`ORDER BY SUM(age)` after `sum(age)`)
* `*`, `table.*` and aliases in one select list (later item wins, `*` expands every table of the FROM clause, see [JDBC driver](jdbc-driver.md#column-lists-table-and-aliases))

## Column names

One rule finds the column of a name in every clause: the select list, `ON`, the join conditions of a comma join, `WHERE`, `GROUP BY`, `DISTINCT`, aggregate arguments (`sum(age)`), `HAVING` and `ORDER BY`.

* A qualified column `t.col` is read from the table or alias `t`. Once a table has an alias, its table name is no qualifier any more: `SELECT people.name FROM people p` and `... FROM people p JOIN orders o ON p.id = o.pid WHERE orders.total > 1` throw `unknown table or alias`.
* The `WHERE` of `UPDATE` and `DELETE` resolves the qualifier like the target of `SET` (without the join rules of `SELECT`): `UPDATE t SET a = 1 WHERE t.a = 0` and `DELETE FROM t g WHERE g.a = 0` filter on `a`, quotes are removed, the table name after an alias is rejected, and `WHERE address.city = 'x'` stays a nested path (on a table named like `address` the first part is dropped: write `a.address.city` with an alias or `address.address.city`). `UPDATE` and `DELETE` with a `JOIN`, `USING`, several tables, `FROM`, `LIMIT` or `ORDER BY` are rejected. Quotes of qualifiers, columns, aliases and joined tables are removed in `SELECT` too.
* A dotted name whose first part is no table or alias of the FROM clause is a nested field: `address.city`, `p.address.city`.
* A column without qualifier belongs to the only table of the FROM clause, with or without alias (`SELECT name FROM people p WHERE age > 30 ORDER BY name`). In a join it is read from the merged row of all tables in FROM order: a field that exists in several tables has the value of the later table, like `*`. The driver knows no schema and cannot report such a column as ambiguous, so qualify a column whose name exists in more than one table.
* In `ON` one side is a column of the joined table, the other a qualified column of an earlier table, in either order. A comma join takes every `a.x = b.y` of the `WHERE` clause (combined with `AND`) that compares the joined table with an earlier table as its condition; without one it is a cross join. Any other comparison in `WHERE` compares a column with a value: `WHERE name = nickname` compares with the text `nickname`.
* `ORDER BY` and `HAVING` look for a select alias first: `SELECT name AS n ... ORDER BY n`, `SELECT name AS age ... ORDER BY age` sorts by the name, `SELECT age, count(*) AS cnt ... GROUP BY age HAVING cnt > 1 ORDER BY cnt DESC`.
* A `GROUP BY` key is matched by the column it resolves to: after `GROUP BY p.age` the key can be selected, sorted and filtered as `p.age` or `age` (`ORDER BY p.age`, `HAVING p.age > 30`). Keys with the same plain name from different tables (`GROUP BY p.age, o.age`) stay separate keys; select them with aliases (`SELECT p.age AS pa, o.age AS oa`), without aliases both are labelled `age` and the query is rejected as ambiguous.
* With `GROUP BY`, `DISTINCT` or an aggregate function every selected column is a group key or inside an aggregate function, as in standard SQL: `SELECT name, max(age) FROM people` is rejected (`column 'name' must be in GROUP BY or inside an aggregate function`), and so are `*` and any other expression such as a literal (`SELECT 1, count(*)`). With `DISTINCT` the selected columns are the keys. `DISTINCT` with `GROUP BY` works as in standard SQL: the rows are grouped by every `GROUP BY` column (also one that is not selected) and the aggregates are computed per group, then rows that are equal in all selected columns, aggregate values included, are returned once (`SELECT DISTINCT age, count(*) FROM people GROUP BY age, gender`).
* A grouped row holds the group keys in `_id` (as before); after `DISTINCT` with `GROUP BY` and aggregates `_id` holds the selected output fields instead. A key whose plain name is not unique, contains a dot or is `_id` is stored there under a generated name (`_mongocamp_group_<n>`, `_mongocamp_aggregate_<n>`). `_id` is not a column of the JDBC result unless it is selected.
* With `DISTINCT`, `ORDER BY` must name a selected column, alias or aggregate, as in standard SQL; any other column is rejected (`ORDER BY with DISTINCT needs a selected column`).

## INSERT and UPDATE

* The values of an `INSERT` row (and of `UPDATE ... SET (a, b) = (...)`) must match the columns in number, otherwise an `SQLException` is thrown (`INSERT has 3 columns but 2 values in row 2`) and nothing is inserted. A column listed twice (`INSERT`, `SET a = 1, a = 2`) is rejected. Column names are case sensitive.
* The target of `UPDATE ... SET` is a field path: `SET address.city = 'x'` writes the nested field and keeps the rest of `address` (the first part is dropped if it is the table name, or the alias when the table has one, ignoring the case: `SET t.address.city`; the table name after an alias is rejected; a schema prefix `db.t.col` is a nested path; on a table named like the first part, `UPDATE address SET address.city`, qualify the path with the alias (`UPDATE address a SET a.address.city`) or write `SET address.address.city`). Quotes per part are removed (`SET "address"."city"`); a dot inside quotes separates parts too (`"a.b"` is the path `a.b`), because the parser splits it. A part that is empty or starts with `$` and overlapping targets (`SET address = {...}, address.city = 'x'`) are rejected. A numeric part is an array index (`SET items."0".name`, quoted because the parser reads an unquoted `.0` as a number). `UPDATE ... SET` with `CONCAT` of columns (update pipeline) rejects every nested target, use two statements; a column of such a `CONCAT` with a numeric part after the first (`scores."0".type`) is rejected, it is no array index there. In the classic update a path through an array or a non-document is an error of the server in the classic update.
* The columns of `INSERT` are field paths too: `INSERT INTO t (address.city, name) VALUES ('x', 'n')` stores `{address: {city: 'x'}, name: 'n'}`; columns with a shared prefix merge into one sub-document and the column order is kept. The qualifier (table name or alias) and the quotes are dropped like in `SET`; a dot inside quotes separates parts too (`"a.b"` is the path `a.b`), because the parser splits it, and a schema prefix (`db.t.col`) is a nested path. The table name after an alias and a part that is empty or starts with `$` are rejected. A column listed twice after resolving or overlapping columns (`address`, `address.city`) are rejected; a quoted number part (`items."0".name`) is stored as the field `0`. A doubled quote inside quotes stands for one quote (`"x""y"` is the field `x"y`, ``` `x``y` ``` is `` x`y ``); this applies to column, table and alias names, so `INSERT INTO "x""y"` and `SELECT * FROM "x""y"` address the collection `x"y`. A doubled quote in a `JOIN` table is unescaped like in `FROM`; the parser splits a dot inside quotes in table names, columns and `ORDER BY`, so `"db.t"` is the collection `t` of the database `db` like the unquoted `db.t`, and a quoted alias with a dot cannot be referenced in `ORDER BY` or `HAVING`. A double-quoted value (`VALUES ("abc")`, `SET a = "abc"`, `WHERE a = "abc"`) is text without the quotes and is not converted to a number or boolean. For an unaliased base table both the table name and the schema-qualified name are qualifiers (`people.name`, `db.people.name`). An `AS` label that starts with `$` is rejected. Limitation: a quoted name with a dot inside the quotes and a doubled quote (``` `a``.b` ```, `"a."".b"`) is split at the dot by the parser and the doubled quote is not unescaped there.
* `INSERT ... SELECT` and a subquery in `UPDATE ... SET` are not supported.
* `||` and `CONCAT(...)` of string, number and boolean literals (and scalar parameters) store the concatenated text; a number keeps its text (`1.50`) and a `NULL` argument gives `NULL` (like MySQL, PostgreSQL's `CONCAT` would skip it). Document, array and date arguments are rejected.
* `||` and `CONCAT(...)` of literals on the right side of a comparison in `WHERE` and `HAVING` (also as `LIKE` pattern, in `IN` and `BETWEEN`) are evaluated the same way (`WHERE name = 'a' || 'b'` finds `ab`). Scalar parameters (`setString`, `setInt`, ...) are literals and work; an unbound `?`, document/array parameters, dates (`setDate`, `setTimestamp`) and columns are rejected. A `NULL` argument is rejected too (use `IS NULL`), otherwise `code = ? || '-x'` with a null parameter would match every document without the field. A concatenation on the left side of a comparison is rejected. A double quoted `"abc"` is a column name: `name = "abc"` compares with the text `abc`, `"a" || 'b'` is rejected as a column. A value in parentheses (`a = (5)`, `IN ((1), 2)`) is accepted.
* Columns are allowed only in `UPDATE ... SET`. Such a statement runs as an update pipeline (MongoDB 4.2 or newer): the columns are read from the document as it was before the update, converted to text, and a missing or `null` field gives `null`. An array, document or binary field is an error of the server; the update is not atomic, documents updated before the error stay updated. `SET a = b` stores the text `b`, `SET a = b || ''` reads the field `b`.

## String literals and LIKE

* **Quotes:** a doubled single quote decodes to one quote (`'it''s'` is `it's`), in `WHERE`, `INSERT`, `UPDATE` and `LIKE` patterns. This is the only escape in a plain literal.
* **Backslash:** a backslash is an ordinary character (the SQL parser has no backslash escape): `name = 'a\b'` compares with the three characters `a`, `\`, `b`, and `'a\'` is the literal `a\` (the quote after the backslash closes it). A quote that continues the literal after a backslash cannot be parsed: `'a\'b'` throws a `SQLException` ("The given SQL is not parsable"), and `'a\''` (an unterminated literal after the backslash) throws a `SQLException` as well, with the parser's `TokenMgrException` as cause (earlier versions let the `TokenMgrException` escape from `MongoSqlQueryHolder`; JDBC already reported it as `SQLException`).
* **`'null'`:** `WHERE x = 'null'` compares with the string `null`. It does not match a `null` or a missing field; use `x IS NULL` for those (earlier versions turned the literal into a Mongo `null`).
* **Literal patterns only:** the right-hand side of `LIKE` has to be a string literal (or a `?` parameter bound to a string). `col LIKE other_col`, a number, a function call or a parameter bound to a non-string throws an `IllegalArgumentException` ("LIKE requires a string literal on the right-hand side ...", a `SQLException` through JDBC). There is no fallback to another evaluation.
* **Anchored match:** the pattern has to match the whole value (`'a%'` matches `ab`, not `xab`; `'a'` matches only `a`). `%` is any sequence, `_` exactly one character, every other character is literal.
* **Case and line breaks:** matching is always case-insensitive and `.` (from `_` and `%`) also matches line breaks, because the query uses the regex options `is`.
* **Several `%`:** consecutive `%` collapse to one (`'a%%b'` is `'a%b'`, `'%%'` is `'%'`).
* **Untrusted patterns:** a pattern with several `%` separated by literals (`'%a%a%a%a%b'`) can still make the server regex backtrack for a long time. For `LIKE ?` with end-user input, limit the number of `%` (or the pattern length) before binding, and set a query timeout: the JDBC query timeout (`Statement.setQueryTimeout`) is sent to the server as `maxTimeMS`, so the server stops the query (see [Query timeout](jdbc-driver.md#query-timeout)); with `MongoSqlQueryHolder` pass `maxTime` to `run`.
* **`NOT LIKE`, `ILIKE`, `NOT ILIKE`:** `NOT LIKE` negates the match. `ILIKE` is parsed and behaves exactly like `LIKE` (which is already case-insensitive).
* **`ESCAPE`:** `LIKE 'a!%b' ESCAPE '!'` takes a single character literal; the escape character followed by `%`, `_` or itself is that literal character, anything else throws an `IllegalArgumentException`. Without `ESCAPE` a backslash in a pattern is a normal character.
* **Shared translation:** the SQL `LIKE` and the JDBC `DatabaseMetaData` patterns (`getTables`, `getColumns`, `getSchemas`) use the same pattern translation, but the metadata methods compare in Java, with the backslash as fixed escape character and a case-sensitive match. A backslash before any other character than `%`, `_` or a backslash, or at the end of a metadata pattern, is a literal backslash.
