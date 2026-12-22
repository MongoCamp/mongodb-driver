package dev.mongocamp.driver.mongodb.jdbc

import dev.mongocamp.driver.mongodb._
import dev.mongocamp.driver.mongodb.test.TestDatabase
import java.sql.ResultSet
import org.mongodb.scala.Document
import scala.collection.mutable.ArrayBuffer

class SelectJDBCSuite extends BaseJdbcSuite {

  private def countRows(rs: ResultSet): Int = {
    var count = 0
    while (rs.next()) count += 1
    count
  }

  test("setMaxRows limits the result set") {
    val stmt = connection.createStatement()
    stmt.setMaxRows(3)
    assertEquals(countRows(stmt.executeQuery("select * from people")), 3)
  }

  test("WHERE 1=0 is a schema probe: no row and the metadata of the selected columns") {
    val rs = connection.createStatement().executeQuery("select name, age from people where 1=0")
    assertEquals(rs.getMetaData.getColumnCount, 2)
    assertEquals((1 to 2).map(rs.getMetaData.getColumnLabel).toList, List("name", "age"))
    assertEquals(countRows(rs), 0)
  }

  test("setMaxRows(0) means unlimited") {
    val stmt = connection.createStatement()
    stmt.setMaxRows(0)
    assertEquals(countRows(stmt.executeQuery("select * from people where age < 30")), 99)
  }

  test("maxRows does not raise an explicit smaller LIMIT") {
    val stmt = connection.createStatement()
    stmt.setMaxRows(10)
    assertEquals(countRows(stmt.executeQuery("select * from people order by id asc limit 2")), 2)
  }

  test("characterization: negative setMaxRows and setFetchSize throw SQLException") {
    val stmt = connection.createStatement()
    intercept[java.sql.SQLException](stmt.setMaxRows(-1))
    intercept[java.sql.SQLException](stmt.setFetchSize(-1))
    assertEquals(stmt.getMaxRows, 0)
  }

  test("characterization: setMaxRows bounds GROUP BY results") {
    val stmt = connection.createStatement()
    stmt.setMaxRows(2)
    assertEquals(countRows(stmt.executeQuery("select age, count(*) as cnt from people group by age")), 2)
  }

  test("characterization: setMaxRows bounds the rows after OFFSET") {
    val stmt = connection.createStatement()
    stmt.setMaxRows(3)
    assertEquals(countRows(stmt.executeQuery("select * from people order by id asc limit 50 offset 10")), 3)
    stmt.setMaxRows(0)
    assertEquals(countRows(stmt.executeQuery("select * from people order by id asc limit 50 offset 10")), 50)
  }

  test("getMaxRows returns the configured value") {
    val stmt = connection.createStatement()
    assertEquals(stmt.getMaxRows, 0)
    stmt.setMaxRows(7)
    assertEquals(stmt.getMaxRows, 7)
  }

  test("getFetchSize returns the configured value") {
    val stmt = connection.createStatement()
    stmt.setFetchSize(25)
    assertEquals(stmt.getFetchSize, 25)
  }

  test("LIKE with prepared statement parameter containing a quote") {
    val insert = connection.createStatement()
    insert.executeUpdate("delete from like_quote_jdbc where name like 'O%'")
    insert.executeUpdate("insert into like_quote_jdbc (name) values ('O''Neil Jr')")
    val ps = connection.prepareStatement("select * from like_quote_jdbc where name like ?")
    ps.setString(1, "O'Neil%")
    val result = ps.executeQuery()
    var count  = 0
    while (result.next()) count += 1
    assertEquals(count, 1)
    connection.createStatement().executeUpdate("delete from like_quote_jdbc where name like 'O%'")
  }

  test("execute simple select") {
    val stmt        = connection.createStatement()
    val result      = stmt.executeQuery("select id, guid, name, age, balance from people where age < 30 order by id asc")
    var i           = 0
    val arrayBuffer = ArrayBuffer[ResultSet]()
    while (result.next()) {
      assertEquals(result.getLong(1), result.getLong("id"))
      assertEquals(result.getString(2), result.getString("guid"))
      assertEquals(result.getString(3), result.getString("name"))
      assertEquals(result.getInt(4), result.getInt("age"))
      assertEquals(result.getDouble(5), result.getDouble("balance"))
      i += 1
      arrayBuffer += result
    }
    assertEquals(arrayBuffer.size, 99)
    assertEquals(i, 99)
  }

  test("execute prepared statement") {
    val preparedStatement = connection.prepareStatement("select * from `mongocamp-unit-test`.people where age < ? order by id asc")
    preparedStatement.setLong(1, 30)
    val result      = preparedStatement.executeQuery()
    var i           = 0
    val arrayBuffer = ArrayBuffer[ResultSet]()
    while (result.next()) {
      i += 1
      arrayBuffer += result
    }
    assertEquals(arrayBuffer.size, 99)
    assertEquals(i, 99)
  }

  test("count on empty table") {
    val stmt   = connection.createStatement()
    val result = stmt.executeQuery("select count(*) as tmp, sum(age) from empty;")
    var i      = 0
    while (result.next()) {
      assertEquals(result.getInt("tmp"), 0)
      assertEquals(result.getInt("sum(age)"), 0)
      i += 1
    }
    assertEquals(i, 1)
  }

  test("select distinct") {
    val stmt   = connection.createStatement()
    val result = stmt.executeQuery("select distinct(favoriteFruit), count(*) from `mongocamp-unit-test`.people order by count(*) desc;")
    result.next()
    assertEquals(result.getString("favoriteFruit"), "strawberry")
    assertEquals(result.getInt("count(*)"), 71)
    assertEquals(result.getString(1), "strawberry")
    assertEquals(result.getInt(2), 71)
  }

  private def columnLabels(rs: ResultSet): List[String] = {
    val md = rs.getMetaData
    (1 to md.getColumnCount).map(md.getColumnLabel).toList
  }

  test("select * keeps the _id column") {
    val stmt = connection.createStatement()
    val rs   = stmt.executeQuery("select * from people where id = 1")
    assert(rs.next())
    assert(columnLabels(rs).contains("_id"), columnLabels(rs).toString)
    assert(rs.getString("_id") != null)
  }

  test("select * with a prepared _id parameter returns the _id column") {
    val collection = TestDatabase.provider.dao("jdbc_task4_ids")
    collection.drop().result()
    collection.insertOne(Document("_id" -> "doc-1", "name" -> "one")).result()
    val ps = connection.prepareStatement("select * from jdbc_task4_ids where _id = ?")
    ps.setString(1, "doc-1")
    val rs = ps.executeQuery()
    assert(rs.next())
    assert(columnLabels(rs).contains("_id"), columnLabels(rs).toString)
    assertEquals(rs.getString("_id"), "doc-1")
    assert(!rs.next())
    collection.drop().result()
  }

  test("characterization: select _id as docId returns the document id under the alias") {
    val stmt = connection.createStatement()
    val idRs = stmt.executeQuery("select _id from people where id = 1")
    assert(idRs.next())
    val documentId = idRs.getString("_id")
    val rs         = stmt.executeQuery("select _id as docId from people where id = 1")
    assert(rs.next())
    assertEquals(rs.getString("docId"), documentId)
    assertEquals(columnLabels(rs), List("docId"))
  }

  test("select p.* keeps the _id column") {
    val stmt = connection.createStatement()
    val rs   = stmt.executeQuery("select p.* from people p where p.id = 1")
    assert(rs.next())
    assert(rs.getString("_id") != null)
    assert(rs.getString("name") != null)
  }

  test("characterization: select name hides the _id column") {
    val stmt = connection.createStatement()
    val rs   = stmt.executeQuery("select name from people where id = 1")
    assert(rs.next())
    assert(!columnLabels(rs).contains("_id"), columnLabels(rs).toString)
  }

  test("characterization: select _id, name keeps the _id column") {
    val stmt = connection.createStatement()
    val rs   = stmt.executeQuery("select _id, name from people where id = 1")
    assert(rs.next())
    assert(columnLabels(rs).contains("_id"), columnLabels(rs).toString)
    assert(rs.getString("_id") != null)
  }

  test("characterization: LIKE with a bound string parameter behaves like a literal (anchored, wildcards)") {
    val ps = connection.prepareStatement("select name from people where name like ?")
    ps.setString(1, "Massey%")
    assertEquals(countRows(ps.executeQuery()), 1)
    ps.setString(1, "Massey")
    assertEquals(countRows(ps.executeQuery()), 0)
  }

  test("LIKE with a non-string bound parameter or a column is rejected naming LIKE and the string literal requirement") {
    val ps = connection.prepareStatement("select name from people where name like ?")
    ps.setObject(1, 5)
    val e1 = intercept[java.sql.SQLException](ps.executeQuery())
    assert(e1.getMessage.contains("LIKE") && e1.getMessage.contains("string literal"), e1.getMessage)
    val e2 = intercept[java.sql.SQLException](connection.createStatement().executeQuery("select name from people where name like email"))
    assert(e2.getMessage.contains("LIKE") && e2.getMessage.contains("string literal"), e2.getMessage)
  }

  test("characterization: LIKE with a bound string containing regex metacharacters matches literally") {
    val ps = connection.prepareStatement("select name from people where name like ?")
    List(".*", "(a|b)%", "^M", "M.ssey%", "[M]assey%").foreach {
      pattern =>
        ps.setString(1, pattern)
        assertEquals(countRows(ps.executeQuery()), 0, pattern)
    }
    ps.setString(1, "Mass_y%")
    assertEquals(countRows(ps.executeQuery()), 1)
  }

  test("a lexer error in the SQL (unterminated literal after a backslash) is reported as SQLException") {
    val sql = "select name from people where name = 'a\\''"
    intercept[java.sql.SQLException](connection.createStatement().executeQuery(sql))
    intercept[java.sql.SQLException](connection.createStatement().executeUpdate(sql))
    intercept[java.sql.SQLException](connection.createStatement().execute(sql))
    val ps = connection.prepareStatement("select name from people where name = ?")
    ps.setString(1, "a\\'")
    intercept[java.sql.SQLException](ps.executeQuery())
  }

  test("a comparison of two bound parameters is a constant condition") {
    def count(sql: String, bind: java.sql.PreparedStatement => Unit): Int = {
      val ps = connection.prepareStatement(sql)
      bind(ps)
      val rs = ps.executeQuery()
      var n  = 0
      while (rs.next()) n += 1
      n
    }
    val all = {
      val rs = connection.createStatement().executeQuery("select name, age from people")
      var n  = 0
      while (rs.next()) n += 1
      n
    }
    assert(all > 0)
    val sql = "select name, age from people where ? = ?"
    assertEquals(count(sql, ps => { ps.setInt(1, 1); ps.setInt(2, 0) }), 0)
    assertEquals(count(sql, ps => { ps.setInt(1, 1); ps.setInt(2, 1) }), all)
    assertEquals(count(sql, ps => { ps.setLong(1, -1L); ps.setLong(2, -1L) }), all)
  }

  // --- ResultSetMetaData column count vs labels (Task 11) ---

  private def assertConsistent(rs: ResultSet): List[String] = {
    val md     = rs.getMetaData
    val labels = columnLabels(rs)
    assertEquals(labels.size, md.getColumnCount)
    assertEquals(labels.distinct.size, labels.size, labels.toString)
    (1 to md.getColumnCount).foreach {
      i =>
        assertEquals(md.getColumnName(i), labels(i - 1))
        md.getColumnType(i)
        md.getColumnTypeName(i)
        assertEquals(rs.findColumn(labels(i - 1)), i)
    }
    labels
  }

  private def assertRowAgrees(rs: ResultSet, labels: List[String]): Unit = {
    labels.zipWithIndex.foreach {
      case (label, i) =>
        val byIndex     = rs.getObject(i + 1)
        val nullByIndex = rs.wasNull()
        val byLabel     = rs.getObject(label)
        assertEquals(byIndex, byLabel, label)
        assertEquals(nullByIndex, rs.wasNull(), label)
    }
  }

  private def withOrders[T](body: => T): T = {
    val dao = TestDatabase.provider.dao("t11_orders")
    dao.drop().result()
    dao.insertOne(Document("oid" -> 77, "pid" -> 1, "total" -> 10, "note" -> "first")).result()
    try body
    finally dao.drop().result()
  }

  private val personFieldCount = 18

  test("select p.*, o.total: column count equals the labels and p.* holds only the fields of p") {
    withOrders {
      val rs = connection.createStatement().executeQuery("select p.*, o.total from people p join t11_orders o on p.id = o.pid where p.id = 1")
      assert(rs.next())
      val labels = assertConsistent(rs)
      assertEquals(labels.size, personFieldCount + 1)
      assert(labels.contains("total") && labels.contains("name") && !labels.contains("oid"), labels.toString)
      assertRowAgrees(rs, labels)
      assertEquals(rs.getInt("total"), 10)
      assertEquals(rs.getString("name"), "Bowen Leon")
    }
  }

  test("select o.* returns only the columns of the joined collection") {
    withOrders {
      val rs = connection.createStatement().executeQuery("select o.* from people p join t11_orders o on p.id = o.pid where p.id = 1")
      assert(rs.next())
      val labels = assertConsistent(rs)
      assertEquals(labels.sorted, List("_id", "note", "oid", "pid", "total"))
      assertRowAgrees(rs, labels)
    }
  }

  test("select *, name as n: the alias is a column, count equals the labels") {
    val rs = connection.createStatement().executeQuery("select *, name as n from people where id = 1")
    assert(rs.next())
    val labels = assertConsistent(rs)
    assertEquals(labels.size, personFieldCount + 1)
    assert(labels.contains("n"), labels.toString)
    assertEquals(rs.getString("n"), "Bowen Leon")
    assertEquals(rs.getString(labels.indexOf("n") + 1), "Bowen Leon")
    assertRowAgrees(rs, labels)
  }

  test("select p.*, p.name as n: the alias is applied") {
    val rs = connection.createStatement().executeQuery("select p.*, p.name as n from people p where p.id = 1")
    assert(rs.next())
    val labels = assertConsistent(rs)
    assertEquals(labels.size, personFieldCount + 1)
    assertEquals(rs.getString("n"), "Bowen Leon")
    assertRowAgrees(rs, labels)
  }

  test("an alias colliding with an expanded column is one column holding the aliased value") {
    val rs = connection.createStatement().executeQuery("select p.*, p.age as name from people p where p.id = 1")
    assert(rs.next())
    val labels = assertConsistent(rs)
    assertEquals(labels.size, personFieldCount)
    assertEquals(rs.getInt("name"), 25)
    assertRowAgrees(rs, labels)
  }

  test("rows missing a selected field return NULL by index and by label") {
    val dao = TestDatabase.provider.dao("t11_rows")
    dao.drop().result()
    dao.insertMany(List(Document("a" -> 1, "b" -> 2), Document("a" -> 3))).result()
    try {
      val rs = connection.createStatement().executeQuery("select r.*, r.b as bb, r.zzz as zz from t11_rows r order by a")
      assert(rs.next())
      val labels = assertConsistent(rs)
      assertEquals(labels.sorted, List("_id", "a", "b", "bb", "zz"))
      assertRowAgrees(rs, labels)
      assertEquals(rs.getInt("bb"), 2)
      assert(rs.next())
      assertRowAgrees(rs, labels)
      assertEquals(rs.getInt("a"), 3)
      assertEquals(rs.getString("bb"), null)
      assert(rs.wasNull())
      assertEquals(rs.getString(labels.indexOf("zz") + 1), null)
      assert(rs.wasNull())
      assertEquals(rs.getString(labels.indexOf("b") + 1), null)
      assert(rs.wasNull())
    }
    finally dao.drop().result()
  }

  test("a qualified column has the plain column name as label and its value") {
    val rs = connection.createStatement().executeQuery("select p.name, p.age from people p where p.id = 1")
    assert(rs.next())
    val labels = assertConsistent(rs)
    assertEquals(labels, List("name", "age"))
    assertEquals(rs.getString(1), "Bowen Leon")
    assertEquals(rs.getInt("age"), 25)
    assertRowAgrees(rs, labels)
  }

  // --- fix round 1 ---

  test("two columns with the same label are ambiguous") {
    withOrders {
      val e =
        intercept[java.sql.SQLException](connection.createStatement().executeQuery("select p.name, o.name from people p join t11_orders o on p.id = o.pid"))
      assert(e.getMessage.contains("ambiguous column 'name', use an alias"), e.getMessage)
    }
  }

  test("an alias before * is overwritten by the field of * and sits at the position of the alias") {
    val rs = connection.createStatement().executeQuery("select name as age, * from people where id = 1")
    assert(rs.next())
    val labels = assertConsistent(rs)
    assertEquals(labels.size, personFieldCount)
    assertEquals(labels.head, "age")
    assertEquals(rs.getInt("age"), 25)
    assertRowAgrees(rs, labels)
  }

  test("a colliding alias after p.* sits at the position of the alias") {
    val rs = connection.createStatement().executeQuery("select p.*, p.age as name from people p where p.id = 1")
    assert(rs.next())
    val labels = assertConsistent(rs)
    assertEquals(labels.last, "name")
    assertEquals(labels.size, personFieldCount)
  }

  test("select * of a joined table has one column per field and no alias documents") {
    withOrders {
      val rs = connection.createStatement().executeQuery("select * from people p join t11_orders o on p.id = o.pid where p.id = 1")
      assert(rs.next())
      val labels = assertConsistent(rs)
      assertEquals(labels.size, personFieldCount + 4)
      assert(!labels.contains("p") && !labels.contains("o"), labels.toString)
      assertRowAgrees(rs, labels)
      assertEquals(rs.getInt("total"), 10)
    }
  }

  test("select * of a self join has no alias documents as columns") {
    val rs = connection.createStatement().executeQuery("select * from people p1 join people p2 on p1.id = p2.id where p1.id = 1")
    assert(rs.next())
    val labels = assertConsistent(rs)
    assertEquals(labels.size, personFieldCount)
    assertRowAgrees(rs, labels)
  }

  test("a column qualified with the unaliased table name has the plain label and value") {
    val rs = connection.createStatement().executeQuery("select people.name from people where id = 1")
    assert(rs.next())
    assertEquals(assertConsistent(rs), List("name"))
    assertEquals(rs.getString("name"), "Bowen Leon")
    assertEquals(rs.getString(1), "Bowen Leon")
  }

  test("an expression next to t.* and an unknown qualifier are SQLExceptions") {
    intercept[java.sql.SQLException](connection.createStatement().executeQuery("select p.*, 1 as one from people p"))
    val e = intercept[java.sql.SQLException](connection.createStatement().executeQuery("select x.* from people p"))
    assert(e.getMessage.contains("unknown table or alias x"), e.getMessage)
  }

  test("select address.city is labelled with the path and its value is read") {
    val dao = TestDatabase.provider.dao("t11_nested")
    dao.drop().result()
    dao.insertOne(Document("n" -> 1, "address" -> Document("city" -> "Wien"))).result()
    try {
      val rs = connection.createStatement().executeQuery("select address.city from t11_nested")
      assert(rs.next())
      assertEquals(assertConsistent(rs), List("address.city"))
      assertEquals(rs.getString("address.city"), "Wien")
      assertEquals(rs.getString(1), "Wien")
      assert(!rs.wasNull())
    }
    finally dao.drop().result()
  }

  test("GROUP BY, DISTINCT and count(*): labels match the output and the column count") {
    List(
      "select age, count(*) as cnt from people group by age",
      "select age, count(*) from people group by age",
      "select distinct age from people",
      "select count(*) from people",
      "select count(*) as c from people"
    ).foreach {
      sql =>
        val rs = connection.createStatement().executeQuery(sql)
        assert(rs.next(), sql)
        val labels = assertConsistent(rs)
        labels.foreach(
          label => assert(rs.getObject(label) != null, s"$sql: $label")
        )
        assertRowAgrees(rs, labels)
    }
  }

  // --- fix round 2 ---

  test("join with unaliased tables: results and metadata") {
    withOrders {
      List(
        ("select * from people join t11_orders on people.id = t11_orders.pid where people.id = 1", personFieldCount + 4),
        ("select people.* from people join t11_orders on people.id = t11_orders.pid where people.id = 1", personFieldCount),
        ("select t11_orders.* from people join t11_orders on people.id = t11_orders.pid where people.id = 1", 5),
        ("select people.name, t11_orders.total from people join t11_orders on people.id = t11_orders.pid where people.id = 1", 2),
        ("select people.name, t11_orders.total from people, t11_orders where people.id = t11_orders.pid and people.id = 1", 2)
      ).foreach {
        case (sql, count) =>
          val rs = connection.createStatement().executeQuery(sql)
          assert(rs.next(), sql)
          val labels = assertConsistent(rs)
          assertEquals(labels.size, count, sql)
          assertRowAgrees(rs, labels)
          assert(!rs.next(), sql)
      }
    }
  }

  test("GROUP BY a qualified key: label is the plain name and the invariant holds") {
    List(
      "select p.age, count(*) as cnt from people p group by p.age",
      "select p.age, count(*) from people p group by p.age",
      "select people.age, count(*) as cnt from people group by people.age"
    ).foreach {
      sql =>
        val rs = connection.createStatement().executeQuery(sql)
        assert(rs.next(), sql)
        val labels = assertConsistent(rs)
        assertEquals(labels.head, "age", sql)
        assertEquals(labels.size, 2, sql)
        labels.foreach(
          label => assert(rs.getObject(label) != null, s"$sql: $label")
        )
        assertRowAgrees(rs, labels)
        var count = 1
        while (rs.next()) count += 1
        assertEquals(count, 21, sql)
    }
  }

  // --- fix round 3 ---

  private def firstRow(sql: String): (ResultSet, List[String]) = {
    val rs = connection.createStatement().executeQuery(sql)
    assert(rs.next(), sql)
    val labels = assertConsistent(rs)
    assertRowAgrees(rs, labels)
    (rs, labels)
  }

  test("unqualified columns read their value with an aliased FROM clause, also next to *") {
    val (rs1, l1) = firstRow("select *, name as n from people p where p.id = 1")
    assertEquals(l1.size, personFieldCount + 1)
    assertEquals(rs1.getString("n"), "Bowen Leon")
    assertEquals(rs1.getString(l1.indexOf("n") + 1), "Bowen Leon")
    val (rs2, _) = firstRow("select name as nm, * from people p where p.id = 1")
    assertEquals(rs2.getString("nm"), "Bowen Leon")
    val (rs3, _) = firstRow("select name from people p where p.id = 1")
    assertEquals(rs3.getString(1), "Bowen Leon")
    assertEquals(rs3.getString("name"), "Bowen Leon")
    val (rs4, _) = firstRow("select name as n, age from people p where p.id = 1")
    assertEquals(rs4.getString("n"), "Bowen Leon")
    assertEquals(rs4.getInt("age"), 25)
  }

  test("unqualified columns read their value with a join") {
    withOrders {
      val (rs1, _) = firstRow("select *, total as t from people join t11_orders on people.id = t11_orders.pid where people.id = 1")
      assertEquals(rs1.getInt("t"), 10)
      val (rs2, l2) = firstRow("select name, total from people p join t11_orders o on p.id = o.pid where p.id = 1")
      assertEquals(l2, List("name", "total"))
      assertEquals(rs2.getString("name"), "Bowen Leon")
      assertEquals(rs2.getInt("total"), 10)
    }
  }

  test("p.name and name are one column holding the value") {
    val (rs, labels) = firstRow("select p.name, name from people p where p.id = 1")
    assertEquals(labels, List("name"))
    assertEquals(rs.getString(1), "Bowen Leon")
  }

  test("select p.name, p.name yields one column") {
    val (rs, labels) = firstRow("select p.name, p.name from people p where p.id = 1")
    assertEquals(labels, List("name"))
    assertEquals(rs.getString(1), "Bowen Leon")
  }

  test("the table name is rejected as qualifier once the table has an alias") {
    intercept[java.sql.SQLException](connection.createStatement().executeQuery("select people.name from people p"))
  }

  // --- fix round 4: one column resolver for every clause ---

  private val r4Orders = "t11r4_jorders"
  private val r4Join   = s"from people p join $r4Orders o on p.id = o.pid"

  private def withR4Orders[T](body: => T): T = {
    val dao = TestDatabase.provider.dao(r4Orders)
    dao.drop().result()
    List((1, 1, 10, 5), (2, 1, 20, 5), (3, 2, 30, 6), (4, 3, 40, 6)).foreach {
      case (oid, pid, total, age) => dao.insertOne(Document("oid" -> oid, "pid" -> pid, "total" -> total, "age" -> age)).result()
    }
    try body
    finally dao.drop().result()
  }

  // all rows as longs by label; checks the metadata invariant on every row
  private def longRows(sql: String, labels: String*): List[List[Long]] = {
    val rs     = connection.createStatement().executeQuery(sql)
    val result = ArrayBuffer[List[Long]]()
    while (rs.next()) {
      val all = assertConsistent(rs)
      assertRowAgrees(rs, all)
      assertEquals(labels.toList.filterNot(all.contains), List.empty, s"$sql: $all")
      result += labels.toList.map(rs.getLong)
    }
    result.toList
  }

  test("unqualified WHERE, ORDER BY, GROUP BY, HAVING and aggregates on an aliased table") {
    assertEquals(longRows("select id from people p where age > 30 order by id", "id"), longRows("select id from people where age > 30 order by id", "id"))
    val grouped = longRows("select age, count(*) as cnt, sum(age) as s from people group by age order by age", "age", "cnt", "s")
    assertEquals(grouped.size, 21)
    assertEquals(longRows("select age, count(*) as cnt, sum(age) as s from people p group by age order by age", "age", "cnt", "s"), grouped)
    assertEquals(
      longRows("select p.age, count(*) as cnt, sum(p.age) as s from people p group by p.age order by p.age desc", "age", "cnt", "s"),
      grouped.reverse
    )
    assertEquals(
      longRows("select p.age, sum(p.age) from people p group by p.age order by p.age", "age", "sum(p.age)"),
      grouped.map(
        r => List(r.head, r(2))
      )
    )
    assertEquals(
      longRows("select p.age, count(*) as cnt from people p group by p.age having p.age > 30 order by p.age", "age", "cnt"),
      grouped.filter(_.head > 30).map(_.take(2))
    )
  }

  test("a join: unqualified columns, aggregates and GROUP BY keys with the same plain name") {
    withR4Orders {
      assertEquals(longRows(s"select o.oid $r4Join where total > 15 order by total desc", "oid"), List(List(4L), List(3L), List(2L)))
      assertEquals(
        longRows(s"select pid, count(*) as cnt, sum(total) as s $r4Join group by pid order by pid", "pid", "cnt", "s"),
        List(List(1L, 2L, 30L), List(2L, 1L, 30L), List(3L, 1L, 40L))
      )
      assertEquals(
        longRows(s"select p.age as pa, o.age as oa, count(*) as cnt $r4Join group by p.age, o.age order by p.age", "pa", "oa", "cnt"),
        List(List(24L, 6L, 1L), List(25L, 5L, 2L), List(40L, 6L, 1L))
      )
      intercept[java.sql.SQLException](connection.createStatement().executeQuery(s"select p.age, o.age, count(*) $r4Join group by p.age, o.age"))
      intercept[java.sql.SQLException](
        connection.createStatement().executeQuery(s"select o.oid from people p join $r4Orders o on p.id = o.pid where $r4Orders.total > 1")
      )
    }
  }

  // --- fix round 5 ---

  private val r5Items = "t11r5_jitems"

  private def withR5Items[T](body: => T): T = {
    val dao = TestDatabase.provider.dao(r5Items)
    dao.drop().result()
    List(("a", 5, 1, 1, 1), ("a", 7, 1, 2, 3), ("b", 1, 2, 3, 3)).foreach {
      case (account, discount, grp, iid, oid) =>
        dao.insertOne(Document("account" -> account, "discount" -> discount, "grp" -> grp, "iid" -> iid, "oid" -> oid)).result()
    }
    try body
    finally dao.drop().result()
  }

  private def stringRows(sql: String, label: String): List[String] = {
    val rs     = connection.createStatement().executeQuery(sql)
    val result = ArrayBuffer[String]()
    while (rs.next()) {
      assertRowAgrees(rs, assertConsistent(rs))
      result += rs.getString(label)
    }
    result.toList
  }

  test("DISTINCT, ORDER BY a select alias and HAVING an alias") {
    val names = stringRows("select name from people where id <= 3 order by name", "name")
    assertEquals(stringRows("select distinct p.name from people p where p.id <= 3 order by p.name", "name"), names)
    assertEquals(stringRows("select distinct name from people p where p.id <= 3 order by name desc", "name"), names.reverse)
    assertEquals(stringRows("select name as age from people where id <= 3 order by age", "age"), names)
    val grouped = longRows("select age, count(*) as cnt from people group by age order by age", "age", "cnt")
    assertEquals(
      longRows("select age, count(*) as cnt from people group by age order by cnt desc, age", "age", "cnt"),
      grouped.sortBy(
        r => (-r(1), r.head)
      )
    )
    assertEquals(longRows("select age, count(*) as cnt from people group by age having cnt > 10 order by age", "age", "cnt"), grouped.filter(_(1) > 10))
  }

  test("HAVING without GROUP BY returns no row when it filters the group, non-aggregate functions are rejected") {
    val noRow = connection.createStatement().executeQuery("select count(*) as cnt from people having count(*) > 1000000")
    assert(!noRow.next())
    val row = connection.createStatement().executeQuery("select count(*) as cnt from people having count(*) > 1")
    assert(row.next())
    assertEquals(row.getLong("cnt"), 200L)
    val sortedNames = stringRows("select name, count(*) as cnt from people group by name order by lower(name)", "name")
    assert(sortedNames.nonEmpty)
    assertEquals(sortedNames.map(_.toLowerCase), sortedNames.map(_.toLowerCase).sorted)
    val having = intercept[java.sql.SQLException] {
      connection.createStatement().executeQuery("select name, count(*) as cnt from people group by name having lower(name) = 'x'")
    }
    assert(having.getCause.isInstanceOf[IllegalArgumentException], having.getCause)
    assert(having.getMessage.contains("not an aggregate function"), having.getMessage)
  }

  private val emptyAggregates = "t11r5_jempty"

  test("HAVING without GROUP BY over an empty input is decided by the empty aggregate") {
    val dao = TestDatabase.provider.dao(emptyAggregates)
    dao.drop().result()
    try {
      def rows(having: String): Int =
        countRows(connection.createStatement().executeQuery(s"select count(*) as cnt, sum(age) as s from $emptyAggregates $having"))
      assertEquals(rows(""), 1)
      assertEquals(rows("having count(*) = 0"), 1)
      assertEquals(rows("having count(*) >= 0"), 1)
      assertEquals(rows("having count(*) > 0"), 0)
      assertEquals(rows("having sum(age) is null"), 1)
      assertEquals(rows("having sum(age) > 0"), 0)
      val rs = connection.createStatement().executeQuery(s"select count(*) as cnt, sum(age) as s from $emptyAggregates having count(*) = 0")
      assert(rs.next())
      assertEquals(rs.getLong("cnt"), 0L)
      assertEquals(rs.getLong("s"), 0L)
      assert(rs.wasNull())
    }
    finally dao.drop().result()
  }

  test("HAVING without GROUP BY over an empty input follows the MongoDB NULL semantics of WHERE") {
    val dao = TestDatabase.provider.dao(emptyAggregates)
    dao.drop().result()
    try {
      def rows(having: String): Int =
        countRows(connection.createStatement().executeQuery(s"select count(*) as cnt, max(age) as m from $emptyAggregates having $having"))
      // SQL would drop the group (NULL <> 5 is unknown), the $match of MongoDB keeps it: pinned, see migration-4.0.md
      assertEquals(rows("max(age) <> 5"), 1)
      assertEquals(rows("max(age) = 5"), 0)
    }
    finally dao.drop().result()
  }

  test("HAVING without GROUP BY over an empty input with DISTINCT aggregates") {
    val dao = TestDatabase.provider.dao(emptyAggregates)
    dao.drop().result()
    try {
      def rows(having: String): Int =
        countRows(connection.createStatement().executeQuery(s"select count(distinct age) as c, sum(distinct age) as s from $emptyAggregates having $having"))
      assertEquals(rows("count(distinct age) = 0"), 1)
      assertEquals(rows("count(distinct age) > 0"), 0)
      assertEquals(rows("sum(distinct age) is null"), 1)
      assertEquals(rows("sum(distinct age) > 0"), 0)
    }
    finally dao.drop().result()
  }

  test("ORDER BY expressions over group keys or aggregates work with GROUP BY") {
    val ages = longRows("select age, count(*) as cnt from people group by age order by age + 1 desc", "age", "cnt").map(_.head)
    assert(ages.size > 1)
    assertEquals(ages, ages.sorted.reverse)
    val sums = longRows("select age, sum(age) as s from people group by age order by sum(age) + 1 desc", "age", "s").map(_(1))
    assert(sums.size > 1)
    assertEquals(sums, sums.sorted.reverse)
  }

  test("ORDER BY and HAVING expressions that are no group key or aggregate are rejected with GROUP BY") {
    List(
      ("select age, count(*) as cnt from people group by age order by case when age > 1 then 1 else 2 end", "is not supported in ORDER BY"),
      ("select age, count(*) as cnt from people group by age having sum(age) + 1 > 3", "is not supported in ORDER BY or HAVING"),
      ("select age, count(*) as cnt from people group by age order by name", "is not supported in ORDER BY or HAVING"),
      ("select age, count(*) as cnt from people group by age having name = 'x'", "is not supported in ORDER BY or HAVING"),
      ("select age, count(*) as cnt from people group by age order by lower(name)", "not in GROUP BY")
    ).foreach {
      case (sql, message) =>
        val error = intercept[java.sql.SQLException](connection.createStatement().executeQuery(sql))
        assert(error.getMessage.contains(message), s"$sql: ${error.getMessage}")
    }
  }

  test("stdDevPop, stdDevSamp and addToSet are valid group accumulators in any case") {
    List("stdDevPop(age)", "STDDEVPOP(age)", "stdDevSamp(age)", "STDDEVSAMP(age)").foreach {
      f =>
        val rs = connection.createStatement().executeQuery(s"select age, $f as sd from people where age < 25 group by age order by age")
        assert(rs.next(), f)
        rs.getDouble("sd")
    }
    val rs = connection.createStatement().executeQuery("select age, addToSet(name) as names from people where age < 25 group by age order by age")
    assert(rs.next())
    assert(rs.getObject("names") != null)
  }

  test("comma joins, count by function name, max/min and plain columns next to aggregates") {
    withR4Orders {
      withR5Items {
        assertEquals(longRows(s"select o.oid from people p, $r4Orders o where o.pid = p.id order by o.oid", "oid"), List(1L, 2L, 3L, 4L).map(List(_)))
        assertEquals(
          longRows(s"select p.id, o.oid, i.iid from people p, $r4Orders o, $r5Items i where p.id = o.pid and i.oid = o.oid order by i.iid", "id", "oid", "iid"),
          List(List(1L, 1L, 1L), List(2L, 3L, 2L), List(2L, 3L, 3L))
        )
        intercept[java.sql.SQLException](connection.createStatement().executeQuery(s"select o.oid from people p, $r4Orders o where people.id = o.pid"))
        assertEquals(longRows(s"select sum(discount) as s, max(discount) as mx, min(discount) as mn from $r5Items", "s", "mx", "mn"), List(List(13L, 7L, 1L)))
        assertEquals(stringRows(s"select distinct account from $r5Items order by account", "account"), List("a", "b"))
        intercept[java.sql.SQLException](connection.createStatement().executeQuery("select name, max(age) from people p"))
      }
    }
  }

  test("GROUP BY _id and an aggregate label with a dot") {
    val rs    = connection.createStatement().executeQuery("select _id, count(*) as c from people group by _id")
    var count = 0
    while (rs.next()) {
      assertRowAgrees(rs, assertConsistent(rs))
      assertEquals(rs.getInt("c"), 1)
      assert(rs.getObject("_id") != null)
      count += 1
    }
    assertEquals(count, 200)
    val sums = longRows("select p.age, sum(p.age) from people p group by p.age order by p.age", "age", "sum(p.age)")
    assertEquals(sums.size, 21)
    val doc = {
      val r = connection.createStatement().executeQuery("select p.age, sum(p.age) from people p group by p.age order by p.age")
      assert(r.next())
      r.asInstanceOf[dev.mongocamp.driver.mongodb.jdbc.resultSet.MongoDbResultSet].getDocument
    }
    assert(doc.contains("sum(p.age)"), doc.toString)
  }

  test("DISTINCT with GROUP BY and an aggregate over an unselected key") {
    val perGroup = longRows("select age, gender, count(*) as c from people group by age, gender", "age", "c")
    assertEquals(
      longRows("select distinct age, count(*) as c from people group by age, gender order by age, c", "age", "c"),
      perGroup.distinct.sortBy(
        r => (r.head, r(1))
      )
    )
  }

  test("ORDER BY with DISTINCT on an unselected column is a SQLException") {
    val e = intercept[java.sql.SQLException](
      connection.createStatement().executeQuery("select distinct age, count(*) as c from people group by age, gender order by gender")
    )
    assert(e.getMessage.contains("ORDER BY with DISTINCT needs a selected column"), e.getMessage)
    assertEquals(
      longRows("select distinct age, count(*) as c from people group by age, gender order by age desc, c", "age", "c"),
      longRows("select age, gender, count(*) as c from people group by age, gender", "age", "c").distinct.sortBy(
        r => (-r.head, r(1))
      )
    )
  }

  // --- final-review fix wave ---

  test("DISTINCT inside aggregates counts and sums the distinct non-NULL values") {
    withR5Items {
      val dao = TestDatabase.provider.dao(r5Items)
      dao.insertOne(Document("account" -> org.mongodb.scala.bson.BsonNull(), "discount" -> 5, "grp" -> 2)).result()
      assertEquals(
        longRows(
          s"select count(distinct account) as ca, count(account) as cn, count(*) as c, sum(distinct discount) as sd from $r5Items",
          "ca",
          "cn",
          "c",
          "sd"
        ),
        List(List(2L, 3L, 4L, 13L))
      )
      assertEquals(
        longRows(s"select grp, count(distinct discount) as cd from $r5Items group by grp order by count(distinct discount) desc, grp", "grp", "cd"),
        List(List(1L, 2L), List(2L, 2L))
      )
    }
  }

  test("an empty result: no row with GROUP BY, one row with count 0 without GROUP BY, metadata from the select list") {
    assertEquals(longRows("select age, count(*) as c from people where age > 1000 group by age", "age", "c"), Nil)
    val rs = connection.createStatement().executeQuery("select count(*) as c, sum(age) as s from people where age > 1000")
    assert(rs.next())
    assertEquals(rs.getLong("c"), 0L)
    assert(!rs.wasNull())
    assertEquals(rs.getObject("s"), null)
    assert(!rs.next())
    val empty = connection.createStatement().executeQuery("select name, age as a from people where age > 1000")
    val md    = empty.getMetaData
    assertEquals((1 to md.getColumnCount).map(md.getColumnLabel).toList, List("name", "a"))
    assert(!empty.next())
  }

  test("an aggregate label with a dot is a flat key of getDocument") {
    val rs = connection.createStatement().executeQuery("select p.age, sum(p.age), count(*) as c from people p group by p.age order by p.age")
    assert(rs.next())
    val doc = rs.asInstanceOf[dev.mongocamp.driver.mongodb.jdbc.resultSet.MongoDbResultSet].getDocument
    assertEquals(doc.keys.toList.filterNot(_ == "_id").sorted, List("age", "c", "sum(p.age)"))
    assertEquals(rs.getLong("sum(p.age)"), rs.getLong("age") * rs.getLong("c"))
  }

  test("updateRow before next is a SQLException when a nested path is selected") {
    val rs = connection.createStatement().executeQuery("select _id, address.city from people")
    intercept[java.sql.SQLException](rs.updateRow())
  }

  test("the resolved value of a nested path label is neither in getDocument nor written by updateRow") {
    val dao = TestDatabase.provider.dao("t11_nested2")
    dao.drop().result()
    dao.insertOne(Document("n" -> 1, "address" -> Document("city" -> "Wien"))).result()
    try {
      val rs = connection.createStatement().executeQuery("select _id, n, address.city from t11_nested2")
      assert(rs.next())
      assertEquals(rs.getString("address.city"), "Wien")
      assert(!rs.asInstanceOf[dev.mongocamp.driver.mongodb.jdbc.resultSet.MongoDbResultSet].getDocument.contains("address.city"))
      rs.updateInt("n", 5)
      rs.updateRow()
      val stored = dao.find().resultList().head
      assertEquals(stored("n").asNumber().intValue(), 5)
      assert(!stored.contains("address.city"), stored.toString)
      assertEquals(stored("address").asDocument().getString("city").getValue, "Wien")
    }
    finally dao.drop().result()
  }

  test("insertRow after updating a nested path label stores the nested new value") {
    val dao = TestDatabase.provider.dao("t11_nested4")
    dao.drop().result()
    dao.insertOne(Document("n" -> 1, "address" -> Document("city" -> "Wien"))).result()
    try {
      val rs = connection.createStatement().executeQuery("select address.city from t11_nested4")
      assert(rs.next())
      rs.moveToInsertRow()
      rs.updateString("address.city", "Graz")
      rs.insertRow()
      val all = dao.find().resultList()
      assertEquals(all.size, 2)
      assert(all.forall(!_.contains("address.city")), all.toString)
      assertEquals(all.map(_("address").asDocument().getString("city").getValue).toSet, Set("Wien", "Graz"))
    }
    finally dao.drop().result()
  }

  test("updating a nested path label sets the nested field") {
    val dao = TestDatabase.provider.dao("t11_nested3")
    dao.drop().result()
    dao.insertOne(Document("n" -> 1, "address" -> Document("city" -> "Wien", "zip" -> "1010"))).result()
    try {
      val rs = connection.createStatement().executeQuery("select _id, address.city from t11_nested3")
      assert(rs.next())
      rs.updateString("address.city", "Graz")
      val selected = rs.asInstanceOf[dev.mongocamp.driver.mongodb.jdbc.resultSet.MongoDbResultSet].getDocument
      assert(!selected.contains("address.city"))
      assertEquals(selected("address").asDocument().getString("city").getValue, "Graz")
      rs.updateRow()
      val stored = dao.find().resultList().head
      assert(!stored.contains("address.city"), stored.toString)
      assertEquals(stored("address").asDocument().getString("city").getValue, "Graz")
      assertEquals(stored("address").asDocument().getString("zip").getValue, "1010")
    }
    finally dao.drop().result()
  }

  test("a close() during updateRow writes the update but does not hold the row again") {
    val dao = TestDatabase.provider.dao("t11_close_during_update")
    dao.drop().result()
    dao.insertOne(Document("n" -> 1)).result()
    try {
      val rs = connection
        .createStatement()
        .executeQuery("select _id, n from t11_close_during_update")
        .asInstanceOf[dev.mongocamp.driver.mongodb.jdbc.resultSet.MongoDbResultSet]
      assert(rs.next())
      rs.updateInt("n", 5)
      var calls = 0
      // the hook runs before and after the write: the second call closes like a concurrent Statement.close()
      rs.afterWrite = () => {
        calls += 1
        if (calls == 2) rs.close()
      }
      rs.updateRow()
      assert(rs.isClosed)
      assert(!rs.holdsUpdateState)
      assertEquals(dao.find().resultList().head("n").asInt32().getValue, 5)
    }
    finally dao.drop().result()
  }

  test("the ORDER BY of an aggregate query without GROUP BY is ignored") {
    List("select count(*) as cnt from people order by id, cnt", "select count(*) as cnt from people order by lower(name)").foreach {
      sql =>
        val rs = connection.createStatement().executeQuery(sql)
        assert(rs.next(), sql)
        assert(!rs.next(), sql)
    }
  }

  test("a plain column that is no group key in HAVING without GROUP BY is a SQLException") {
    List("select count(*) from people having name = 'x'", "select distinct age from people having name = 'x'").foreach {
      sql =>
        val e = intercept[java.sql.SQLException](connection.createStatement().executeQuery(sql))
        assert(e.getCause.isInstanceOf[IllegalArgumentException], sql)
    }
  }

  test("functions and arithmetic of the select list are columns of the ResultSet, by label") {
    val rs = connection
      .createStatement()
      .executeQuery("select lower(name) as n, upper(gender) || '!', age + 1 as next, coalesce(stringNumber, 'none') as sn from people where id = 1")
    val md = rs.getMetaData
    assertEquals((1 to md.getColumnCount).map(md.getColumnLabel).toList, List("n", "upper(gender) || '!'", "next", "sn"))
    assertEquals((1 to md.getColumnCount).map(md.getColumnName).toList, List("n", "upper(gender) || '!'", "next", "sn"))
    assert(rs.next())
    assertEquals(rs.getString("n"), "bowen leon")
    assertEquals(rs.getString("upper(gender) || '!'"), "MALE!")
    assertEquals(rs.getLong("next"), 26L)
    assertEquals(rs.getString("sn"), "none")
    assert(!rs.next())
  }

  test("an expression over aggregates of an empty collection is one row") {
    TestDatabase.provider.dao("jdbc_empty_calc").drop().result()
    val m = connection.createStatement().executeQuery("select coalesce(max(age), 0) as m from jdbc_empty_calc")
    assert(m.next())
    assertEquals(m.getLong("m"), 0L)
    assert(!m.next())
    val c = connection.createStatement().executeQuery("select count(*) * 2 as c, 1 as one from jdbc_empty_calc")
    assert(c.next())
    assertEquals(c.getLong("c"), 0L)
    val t = connection.createStatement().executeQuery("select concat('n=', count(*)) as t from jdbc_empty_calc")
    assert(t.next())
    assertEquals(t.getString("t"), "n=0")
  }

  test("literals and constant functions next to aggregates of an empty collection are one row with values") {
    TestDatabase.provider.dao("jdbc_empty_literal").drop().result()
    val one = connection.createStatement().executeQuery("select 1 as one, count(*) as c from jdbc_empty_literal")
    assert(one.next())
    assertEquals(one.getLong("one"), 1L)
    assertEquals(one.getLong("c"), 0L)
    assert(!one.next())
    val lower = connection.createStatement().executeQuery("select count(*) as c, lower('X') as l from jdbc_empty_literal")
    assert(lower.next())
    assertEquals(lower.getString("l"), "x")
  }

  // ---- review 4.0.0: M3 ----

  test("M3: JDBC returns the right rows for a chain of 300 OR terms") {
    val dao = TestDatabase.provider.dao("jdbc_or_chain")
    dao.drop().result()
    dao
      .insertMany(
        (1 to 400).map(
          i => Document("n" -> i)
        )
      )
      .result()
    val where = (1 to 300)
      .map(
        i => s"n = $i"
      )
      .mkString(" OR ")
    val rs = connection.createStatement().executeQuery(s"select n from jdbc_or_chain where $where")
    assertEquals(countRows(rs), 300)
    dao.drop().result()
  }

  test("M3: JDBC handles 20000 OR terms without an Error and rejects 20000 nested parentheses with an SQLException") {
    val dao = TestDatabase.provider.dao("jdbc_or_chain")
    dao.drop().result()
    dao
      .insertMany(
        (1 to 400).map(
          i => Document("n" -> i)
        )
      )
      .result()
    val deepOr = (1 to 20000)
      .map(
        i => s"n = $i"
      )
      .mkString(" OR ")
    val rs = connection.createStatement().executeQuery(s"select n from jdbc_or_chain where $deepOr")
    assertEquals(countRows(rs), 400)
    val deepParen = "(" * 20000 + "n = 1" + ")" * 20000
    intercept[java.sql.SQLException](connection.createStatement().executeQuery(s"select n from jdbc_or_chain where $deepParen"))
    dao.drop().result()
  }

  test("JOIN USING works through executeQuery, NATURAL JOIN and several USING columns throw SQLException") {
    val dao = TestDatabase.provider.dao("t27_jdbc_orders")
    dao.drop().result()
    dao.insertOne(Document("id" -> 1, "total" -> 10)).result()
    dao.insertOne(Document("id" -> 2, "total" -> 20)).result()
    try {
      val rs = connection.createStatement().executeQuery("select o.total from people p join t27_jdbc_orders o using (id) where p.id = 1")
      assertEquals(countRows(rs), 1)
      List("select * from people p natural join t27_jdbc_orders o", "select * from people p join t27_jdbc_orders o using (id, name)").foreach {
        sql =>
          val e = intercept[java.sql.SQLFeatureNotSupportedException](connection.createStatement().executeQuery(sql))
          assert(e.getCause.isInstanceOf[dev.mongocamp.driver.mongodb.exception.SqlCommandNotSupportedException], String.valueOf(e.getCause))
      }
    }
    finally dao.drop().result()
  }

  test("LEFT JOIN keeps the base row without a match through executeQuery") {
    val dao = TestDatabase.provider.dao("t27b_jdbc_orders")
    dao.drop().result()
    dao.insertOne(Document("id" -> 1, "total" -> 10)).result()
    try {
      val rs = connection
        .createStatement()
        .executeQuery("select p.id, o.total from people p left join t27b_jdbc_orders o on p.id = o.id where p.id in (1, 2) order by p.id")
      assert(rs.next())
      assertEquals(rs.getInt("total"), 10)
      assert(rs.next())
      rs.getInt("total")
      assert(rs.wasNull())
      assert(!rs.next())
    }
    finally dao.drop().result()
  }

  test("a quoted alias with a dot returns the columns by label through JDBC") {
    val rs = connection.createStatement().executeQuery("select \"a.b\".name, \"a.b\".age from people \"a.b\" where \"a.b\".id = 1")
    assertEquals((1 to 2).map(rs.getMetaData.getColumnLabel).toList, List("name", "age"))
    assert(rs.next())
    assertEquals(rs.getString("name"), "Bowen Leon")
    assertEquals(rs.getString("age"), "25")
    assert(!rs.next())
  }

  test("an unquoted a.b.name with the alias a.b is the column of the alias") {
    val plain = connection.createStatement().executeQuery("select p.name from people p where p.id = 1")
    assert(plain.next())
    val expected = plain.getString(1)
    List("select a.b.name from people \"a.b\" where \"a.b\".id = 1", "select \"a.b\".name from people \"a.b\" where a.b.id = 1").foreach {
      sql =>
        val rs = connection.createStatement().executeQuery(sql)
        assertEquals(rs.getMetaData.getColumnLabel(1), "name")
        assert(rs.next(), sql)
        assertEquals(rs.getString(1), expected)
        assert(!rs.next(), sql)
    }
  }

  test("a quoted alias with a dot on a joined table returns the columns by label through JDBC") {
    val dao = TestDatabase.provider.dao("t28_jdbc_orders")
    dao.drop().result()
    dao.insertOne(Document("pid" -> 1, "total" -> 10)).result()
    try {
      val rs = connection
        .createStatement()
        .executeQuery("select \"a.b\".name, \"o.x\".total from people \"a.b\" join t28_jdbc_orders \"o.x\" on \"a.b\".id = \"o.x\".pid where \"a.b\".id = 1")
      assert(rs.next())
      assertEquals(rs.getString("name"), "Bowen Leon")
      assertEquals(rs.getString("total"), "10")
      assertEquals((1 to 2).map(rs.getMetaData.getColumnLabel).toList, List("name", "total"))
      assert(!rs.next())
    }
    finally dao.drop().result()
  }

  test("the column types of a LEFT JOIN come from the first row that has a value, also when the first row is unmatched") {
    val dao = TestDatabase.provider.dao("t29_jdbc_orders")
    dao.drop().result()
    // person 1 is unmatched (the joined columns are missing), person 2 matches an order with explicit nulls, person 3 the order with the values
    dao.insertOne(Document("pid" -> 2, "total" -> org.mongodb.scala.bson.BsonNull(), "note" -> org.mongodb.scala.bson.BsonNull())).result()
    dao.insertOne(Document("pid" -> 3, "total" -> 10, "note" -> "n")).result()
    try {
      val rs = connection
        .createStatement()
        .executeQuery("select p.id, o.total, o.note from people p left join t29_jdbc_orders o on p.id = o.pid where p.id in (1, 2, 3) order by p.id")
      val metaData = rs.getMetaData
      assertEquals((1 to 3).map(metaData.getColumnLabel).toList, List("id", "total", "note"))
      assertEquals(metaData.getColumnType(2), java.sql.Types.INTEGER)
      assertEquals(metaData.getColumnTypeName(2), "INTEGER")
      assertEquals(metaData.getColumnType(3), java.sql.Types.VARCHAR)
      assertEquals(metaData.getColumnClassName(3), classOf[java.lang.String].getName)
      // the first row is the unmatched one
      assert(rs.next())
      rs.getInt("total")
      assert(rs.wasNull())
      assert(rs.next())
      rs.getInt("total")
      assert(rs.wasNull())
      assert(rs.next())
      assertEquals(rs.getInt("total"), 10)
    }
    finally dao.drop().result()
  }

  test("M10 SELECT 1 is one row, the validation query of connection pools") {
    val rs = connection.createStatement().executeQuery("SELECT 1")
    assert(rs.next())
    assertEquals(rs.getInt(1), 1)
    assert(!rs.next())
  }

  test("M10 SELECT of literals without FROM is one row with the alias or the text as label") {
    val rs = connection.createStatement().executeQuery("SELECT 1 AS one, 'a' AS text, true AS flag, NULL AS nothing, -2.5 AS negative")
    assert(rs.next())
    assertEquals(rs.getInt("one"), 1)
    assertEquals(rs.getString("text"), "a")
    assertEquals(rs.getBoolean("flag"), true)
    assertEquals(rs.getObject("nothing"), null)
    assertEquals(rs.getDouble("negative"), -2.5)
    assert(!rs.next())
    assertEquals(connection.createStatement().executeQuery("SELECT 1").getMetaData.getColumnLabel(1), "1")
  }

  test("M10 any other SELECT without FROM is a SQLException, not an internal error") {
    List("SELECT NOW()", "SELECT 1 + 1", "SELECT 1 WHERE 1 = 1", "SELECT 1, 1").foreach {
      sql =>
        val e = intercept[java.sql.SQLException](connection.createStatement().executeQuery(sql))
        assert(!e.getMessage.contains("NullPointer"), e.getMessage)
    }
  }

  test("H3 a parameter bound with setNull in an equality is rejected instead of matching the documents without the field") {
    val statement = connection.prepareStatement("DELETE FROM people WHERE tenant = ?")
    statement.setNull(1, java.sql.Types.VARCHAR)
    val e = intercept[java.sql.SQLException](statement.executeUpdate())
    assert(e.getMessage.contains("IS NULL"), e.getMessage)
  }
}
