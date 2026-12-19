# Known Issues - SQL Parameters

## Object and array parameters in INSERT, UPDATE and WHERE

`MongoPreparedStatement.setObject` renders a `Map`, a `java.util.Map` or a `Document` as a JSON object literal and a `List`, `Set` or array as a JSON array literal in the SQL text (see [JDBC driver](../sql/jdbc-driver.md)). The SQL layer does not convert an object literal to an embedded document yet:

| Statement | Parameter | Result |
| --- | --- | --- |
| `INSERT INTO c (name, data) VALUES (?, ?)` | `Map`, `Document` | `SQLException: not supported expression list` |
| `UPDATE c SET data = ? WHERE ...` | `Map`, `Document` | `SQLException: not supported value type` |
| `DELETE FROM c WHERE data = ?` | `Map`, `Document` | `SQLException: not supported value type` |

A `Map` and a `Document` fail the same way.

An array literal is accepted, but the value is stored as the text of the literal, not as an array: `setObject(2, List(1, 2, 3))` in an `INSERT`, `UPDATE SET` or `WHERE` is converted through `ArrayConstructor.toString`, so the document contains a string like `[1, 2, 3]`.

Workaround: use the DAO or the driver API for embedded documents and arrays, or write the value as `setString` JSON text and parse it in the application.
