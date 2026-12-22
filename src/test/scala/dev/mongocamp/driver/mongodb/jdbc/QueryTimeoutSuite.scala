package dev.mongocamp.driver.mongodb.jdbc

import com.mongodb.event.CommandFailedEvent
import com.mongodb.event.CommandListener
import com.mongodb.event.CommandStartedEvent
import com.mongodb.event.CommandSucceededEvent
import dev.mongocamp.driver.mongodb._
import dev.mongocamp.driver.mongodb.database.DatabaseProvider
import dev.mongocamp.driver.mongodb.test.TestDatabase
import java.sql.SQLException
import java.sql.SQLTimeoutException
import java.util.concurrent.ConcurrentLinkedQueue
import org.mongodb.scala.Document
import scala.jdk.CollectionConverters._

class QueryTimeoutSuite extends BaseJdbcSuite {

  private val table = "qt_rows"

  // the commands sent by a connection of its own, with the maxTimeMS of each (None when absent)
  private val commands = new ConcurrentLinkedQueue[(String, Option[Long])]()
  private val listener = new CommandListener {
    override def commandStarted(event: CommandStartedEvent): Unit = {
      val command = event.getCommand
      val maxTime = Option(command.get("maxTimeMS")).map(_.asNumber().longValue())
      commands.add(event.getCommandName -> maxTime)
    }
    override def commandSucceeded(event: CommandSucceededEvent): Unit = {}
    override def commandFailed(event: CommandFailedEvent): Unit       = {}
  }
  private lazy val listenedProvider   = DatabaseProvider(TestDatabase.provider.config.copy(commandListener = List(listener)))
  private lazy val listenedConnection = new MongoJdbcConnection(listenedProvider)

  override def beforeAll(): Unit = {
    super.beforeAll()
    val dao = TestDatabase.provider.dao(table)
    dao.drop().result()
    dao
      .insertMany(
        (1 to 400).map(
          i => Document("i" -> i, "g" -> (i % 2))
        )
      )
      .result()
  }

  override def afterAll(): Unit = {
    listenedConnection.close()
    TestDatabase.provider.dao(table).drop().result()
    super.afterAll()
  }

  private def sentCommands(body: => Unit): List[(String, Option[Long])] = {
    commands.clear()
    body
    commands.asScala.toList.filter(
      c => Set("aggregate", "getMore", "insert", "update", "delete").contains(c._1)
    )
  }

  test("a query timeout is sent to the server as maxTimeMS for select, insert, update and delete") {
    val statement = listenedConnection.createStatement()
    statement.setQueryTimeout(5)
    val sent = sentCommands {
      statement.executeQuery(s"select i from $table where i < 3")
      statement.executeUpdate(s"insert into $table (i, g) values (1000, 0)")
      statement.executeUpdate(s"update $table set g = 5 where i = 1000")
      statement.executeUpdate(s"delete from $table where i = 1000")
    }
    assertEquals(sent.map(_._1).filterNot(_ == "getMore"), List("aggregate", "insert", "update", "delete"))
    sent.foreach {
      case (name, maxTime) =>
        assert(
          maxTime.exists(
            t => t > 0 && t <= 5000
          ),
          s"$name: $maxTime"
        )
    }
  }

  test("query timeout 0 means no limit: no maxTimeMS and no client timeout") {
    val statement = listenedConnection.createStatement()
    statement.setQueryTimeout(0)
    val sent = sentCommands {
      val rs = statement.executeQuery(s"select count(*) as c from $table")
      assert(rs.next())
      assertEquals(rs.getLong("c"), 400L)
    }
    assert(sent.nonEmpty)
    sent.foreach {
      case (name, maxTime) => assertEquals(maxTime, None, name)
    }
  }

  test("without setQueryTimeout there is no server limit (as in 3.3.7): no maxTimeMS, the client waits 10 seconds") {
    val statement = listenedConnection.createStatement()
    assertEquals(statement.getQueryTimeout, 10)
    val sent = sentCommands {
      val rs = statement.executeQuery(s"select _id, i, g from $table where i < 3")
      assert(rs.next())
      rs.updateInt("g", 7)
      rs.updateRow()
    }
    assertEquals(sent.map(_._1).filterNot(_ == "getMore"), List("aggregate", "update"))
    sent.foreach {
      case (name, maxTime) => assertEquals(maxTime, None, name)
    }
  }

  test("a negative query timeout is rejected") {
    intercept[SQLException](connection.createStatement().setQueryTimeout(-1))
  }

  test("a query that exceeds the timeout is stopped on the server and throws SQLTimeoutException") {
    val statement = connection.createStatement()
    statement.setQueryTimeout(1)
    val started = System.nanoTime()
    // a three-way cross join over 400 rows: 64 million rows, far longer than one second
    val e = intercept[SQLTimeoutException](statement.executeQuery(s"select count(*) as c from $table a, $table b, $table c"))
    assert((System.nanoTime() - started) / 1000000L < 10000L, "returned in time")
    assert(e.getCause != null, "keeps the driver exception as cause")
    // the server stopped the operation: no aggregate on the collection is still running
    val namespace    = s"${TestDatabase.provider.DefaultDatabaseName}.$table"
    def running: Int = {
      val current = TestDatabase.provider.client
        .getDatabase("admin")
        .runCommand(Document("currentOp" -> 1, "active" -> true, "ns" -> namespace))
        .result()
      current.get("inprog").map(_.asArray().size()).getOrElse(0)
    }
    var left    = running
    val waitEnd = System.currentTimeMillis() + 3000
    while (left > 0 && System.currentTimeMillis() < waitEnd) {
      Thread.sleep(100)
      left = running
    }
    if (left > 0) {
      TestDatabase.provider.client
        .getDatabase("admin")
        .runCommand(Document("currentOp" -> 1, "active" -> true, "ns" -> namespace))
        .result()
        .get("inprog")
        .foreach(
          _.asArray().asScala.foreach(
            op => TestDatabase.provider.client.getDatabase("admin").runCommand(Document("killOp" -> 1, "op" -> op.asDocument().get("opid"))).result()
          )
        )
    }
    assertEquals(left, 0, "the server still runs the query")
  }

}
