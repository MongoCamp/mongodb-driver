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

Every other statement throws a `SqlCommandNotSupportedException`.

## Supported SELECT features

* `WHERE` with `AND` / `OR` and comparison operators
* `IN` / `NOT IN`
* `BETWEEN` / `NOT BETWEEN`
* `IS NULL` / `IS NOT NULL`
* `JOIN` (converted to a `$lookup`)
* `GROUP BY` and `HAVING`
* `ORDER BY`
* `LIMIT` and `OFFSET`
* `DISTINCT`
* aggregate functions like `count(*)` and `sum(...)`
