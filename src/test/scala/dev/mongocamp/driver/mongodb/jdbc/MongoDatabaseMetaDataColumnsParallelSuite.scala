package dev.mongocamp.driver.mongodb.jdbc

import dev.mongocamp.driver.mongodb._
import dev.mongocamp.driver.mongodb.database.DatabaseProvider.CollectionSeparator
import dev.mongocamp.driver.mongodb.test.TestDatabase
import java.sql.ResultSet
import org.mongodb.scala.bson.collection.immutable.Document

class MongoDatabaseMetaDataColumnsParallelSuite extends BaseJdbcSuite {

  private val schema = "mongocamp-unit-test"
  private val names  = (1 to 6)
    .map(
      i => f"colpar_$i%02d"
    )
    .toList

  private def dao(name: String) = TestDatabase.provider.dao(s"$schema$CollectionSeparator$name")

  private def jdbcConnection: MongoJdbcConnection = connection.asInstanceOf[MongoJdbcConnection]

  private def withCollections[A](body: => A): A = {
    names.foreach(
      n => dao(n).drop().result()
    )
    try {
      names.zipWithIndex.foreach {
        case (n, i) => dao(n).insertOne(Document(s"field_$i" -> i, "common" -> "x", "flag" -> true)).result()
      }
      body
    }
    finally {
      names.foreach(
        n => dao(n).drop().result()
      )
      jdbcConnection.invalidateColumnCache()
    }
  }

  private def rows(resultSet: ResultSet): List[(String, String, Int)] = {
    val buffer = scala.collection.mutable.ListBuffer[(String, String, Int)]()
    while (resultSet.next()) buffer += ((resultSet.getString("TABLE_NAME"), resultSet.getString("COLUMN_NAME"), resultSet.getInt("ORDINAL_POSITION")))
    buffer.toList
  }

  // the column cache is off by default
  private def withCache[A](body: => A): A = {
    jdbcConnection.columnCacheMillis = 60000L
    try body
    finally jdbcConnection.columnCacheMillis = 0L
  }

  private def columns = rows(connection.getMetaData.getColumns(null, schema, "colpar_%", null))

  test("getColumns of several collections lists every table in order with its own columns") {
    withCollections {
      val result = columns
      assertEquals(result.map(_._1).distinct, names)
      names.zipWithIndex.foreach {
        case (n, i) =>
          val ofTable = result.filter(_._1 == n).map(_._2)
          assertEquals(ofTable.toSet, Set("_id", s"field_$i", "common", "flag"))
      }
    }
  }

  test("getColumns returns the same rows when it is served from the cache") {
    withCollections {
      withCache {
        jdbcConnection.invalidateColumnCache()
        val first = columns
        assertEquals(jdbcConnection.columnCache.size(), names.size)
        // a change made behind the connection is not seen while the entry is cached
        dao(names.head).insertOne(Document("late_field" -> 1)).result()
        assertEquals(columns, first)
      }
    }
  }

  test("a statement of the connection that is not a query clears the column cache") {
    withCollections {
      withCache {
        jdbcConnection.invalidateColumnCache()
        columns
        assert(jdbcConnection.columnCache.size() > 0)
        val statement = connection.createStatement()
        try statement.executeUpdate(s"""INSERT INTO ${names.head} (late_field) VALUES (1)""")
        finally statement.close()
        assertEquals(jdbcConnection.columnCache.size(), 0)
        assert(
          columns.exists(
            c => c._1 == names.head && c._2 == "late_field"
          )
        )
      }
    }
  }

  test("insertRow, updateRow and deleteRow of a result set clear the column cache") {
    withCollections {
      withCache {
        val statement = connection.createStatement(ResultSet.TYPE_FORWARD_ONLY, ResultSet.CONCUR_UPDATABLE)
        try {
          val resultSet = statement.executeQuery(s"SELECT _id, common FROM ${names.head}")
          assert(resultSet.next())
          columns
          assert(jdbcConnection.columnCache.size() > 0)
          resultSet.updateString("common", "y")
          resultSet.updateRow()
          assertEquals(jdbcConnection.columnCache.size(), 0)
          columns
          resultSet.moveToInsertRow()
          resultSet.updateString("common", "z")
          resultSet.insertRow()
          assertEquals(jdbcConnection.columnCache.size(), 0)
          resultSet.moveToCurrentRow()
          columns
          resultSet.deleteRow()
          assertEquals(jdbcConnection.columnCache.size(), 0)
        }
        finally statement.close()
      }
    }
  }

  test("the column cache is off by default") {
    withCollections {
      assertEquals(jdbcConnection.columnCacheMillis, 0L)
      jdbcConnection.invalidateColumnCache()
      columns
      assertEquals(jdbcConnection.columnCache.size(), 0)
    }
  }

  test("an invalidation bumps the generation") {
    val before = jdbcConnection.columnCacheGeneration.get()
    jdbcConnection.invalidateColumnCache()
    assert(jdbcConnection.columnCacheGeneration.get() > before)
  }

  test("a cache time of 0 turns the column cache off") {
    withCollections {
      val before = jdbcConnection.columnCacheMillis
      jdbcConnection.columnCacheMillis = 0
      try {
        jdbcConnection.invalidateColumnCache()
        columns
        assertEquals(jdbcConnection.columnCache.size(), 0)
      }
      finally jdbcConnection.columnCacheMillis = before
    }
  }
}
