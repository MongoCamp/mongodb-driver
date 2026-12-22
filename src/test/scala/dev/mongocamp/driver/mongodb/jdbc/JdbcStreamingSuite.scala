package dev.mongocamp.driver.mongodb.jdbc

import dev.mongocamp.driver.mongodb._
import dev.mongocamp.driver.mongodb.database.DatabaseProvider
import dev.mongocamp.driver.mongodb.jdbc.resultSet.MongoDbResultSet
import dev.mongocamp.driver.mongodb.jdbc.statement.MongoPreparedStatement
import dev.mongocamp.driver.mongodb.sql.MongoSqlQueryHolder
import dev.mongocamp.driver.mongodb.sql.RunOptions
import dev.mongocamp.driver.mongodb.test.TestDatabase
import java.sql.ResultSet
import java.sql.SQLException
import java.sql.SQLTimeoutException
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import org.mongodb.scala.bson.collection.immutable.Document
import org.mongodb.scala.Observable
import org.mongodb.scala.Observer
import org.mongodb.scala.Subscription
import scala.collection.mutable.ArrayBuffer
import scala.concurrent.duration.Duration

/** Stub subscription: records the cancel (`unsubscribe`), `onRequest` reacts to the demand. */
private class StubSubscription(onRequest: Long => Unit = _ => ()) extends Subscription {
  private val cancelled = new AtomicBoolean(false)

  override def request(n: Long): Unit = onRequest(n)

  override def unsubscribe(): Unit = cancelled.set(true)

  override def isUnsubscribed: Boolean = cancelled.get()
}

/** Stub observable, `emit` decides what a subscriber gets (documents, an error, nothing at all, a stall after a batch). With `autoSubscribe = false`
  * `onSubscribe` is only delivered by `signalSubscribe()`. The observer stays reachable, so a test can push more signals later.
  */
private class StubObservable(emit: Observer[Document] => Unit, autoSubscribe: Boolean = true, val subscription: StubSubscription = new StubSubscription)
    extends Observable[Document] {
  @volatile var observer: Observer[Document] = null

  override def subscribe(o: Observer[? >: Document]): Unit = {
    observer = o.asInstanceOf[Observer[Document]]
    if (autoSubscribe) observer.onSubscribe(subscription)
    emit(observer)
  }

  def signalSubscribe(): Unit = observer.onSubscribe(subscription)
}

class JdbcStreamingSuite extends BaseJdbcSuite {

  private val rows       = "stream_rows"
  private val hetero     = "stream_hetero"
  private val rowCount   = 2000
  private val fetchBatch = 10

  override def beforeAll(): Unit = {
    super.beforeAll()
    val dao = TestDatabase.provider.dao(rows)
    dao.drop().result()
    dao
      .insertMany(
        (1 to rowCount).map(
          i => Document("i" -> i, "g" -> (i % 7))
        )
      )
      .result()
    val heteroDao = TestDatabase.provider.dao(hetero)
    heteroDao.drop().result()
    // the first batch (10 documents) has the fields a and b, the later documents also have c
    val first = (1 to fetchBatch).map(
      i => Document("seq" -> i, "a" -> i, "b" -> s"b$i")
    )
    val later = (1 to 30).map(
      i => Document("seq" -> (fetchBatch + i), "a" -> i, "b" -> s"b$i", "c" -> i)
    )
    heteroDao.insertMany(first ++ later).result()
  }

  override def afterAll(): Unit = {
    TestDatabase.provider.dao(rows).drop().result()
    TestDatabase.provider.dao(hetero).drop().result()
    super.afterAll()
  }

  private def mongoConnection: MongoJdbcConnection = connection.asInstanceOf[MongoJdbcConnection]

  // a connection of its own (own client), so closing it does not affect the other tests
  private def ownConnection(): MongoJdbcConnection = new MongoJdbcConnection(DatabaseProvider(TestDatabase.provider.config))

  private def statement(fetchSize: Int, conn: MongoJdbcConnection = mongoConnection): java.sql.Statement = {
    val stmt = conn.createStatement()
    stmt.setFetchSize(fetchSize)
    stmt
  }

  private val shortGrace = Duration(200, TimeUnit.MILLISECONDS)

  // every query of the statement subscribes to the observable the factory returns; the client wait grace is short
  private def stubbedStatementWith(fetchSize: Int, conn: MongoJdbcConnection = mongoConnection)(next: () => Observable[Document]): MongoPreparedStatement = {
    val stmt = new MongoPreparedStatement(conn) {
      override private[jdbc] def runQuery(queryHolder: MongoSqlQueryHolder, maxRows: Int, maxTime: Duration, options: RunOptions): Observable[Document] = next()
    }
    stmt.setFetchSize(fetchSize)
    stmt.clientWaitGrace = shortGrace
    stmt
  }

  private def stubbedStatement(fetchSize: Int, stub: Observable[Document]): MongoPreparedStatement = stubbedStatementWith(fetchSize)(
    () => stub
  )

  // waits (without a time limit of its own) until the thread blocks in a wait
  private def awaitBlocked(thread: Thread): Unit =
    while (thread.isAlive && thread.getState != Thread.State.WAITING && thread.getState != Thread.State.TIMED_WAITING) Thread.`yield`()

  private def stalledBatch(): StubObservable = new StubObservable(batchOf(fetchBatch))

  private def mongoResultSet(rs: ResultSet): MongoDbResultSet = rs.asInstanceOf[MongoDbResultSet]

  private def labels(rs: ResultSet): List[String] = (1 to rs.getMetaData.getColumnCount).map(rs.getMetaData.getColumnLabel).toList

  private def readAll(rs: ResultSet): Vector[List[String]] = {
    val columns = labels(rs)
    val result  = ArrayBuffer[List[String]]()
    while (rs.next())
      result += columns.map(
        c => String.valueOf(rs.getObject(c))
      )
    result.toVector
  }

  private def batchOf(n: Int): Observer[Document] => Unit = observer =>
    (1 to n).foreach(
      i => observer.onNext(Document("i" -> i))
    )

  // RED: the fetch size is ignored, the whole collection is loaded by the first next()
  test("setFetchSize(10) reads lazily: at most two batches after the first next(), all rows in the end") {
    val rs = mongoResultSet(statement(fetchBatch).executeQuery(s"select i from $rows order by i"))
    assert(rs.next())
    assert(rs.fetchedRows <= 2 * fetchBatch, s"fetched ${rs.fetchedRows}")
    assertEquals(rs.getRow, 1)
    var expected = 1
    while (rs.next()) {
      expected += 1
      assertEquals(rs.getRow, expected)
    }
    assertEquals(expected, rowCount)
    assertEquals(rs.fetchedRows, rowCount)
    rs.close()
  }

  // characterization: without a fetch size the result is loaded completely
  test("characterization: setFetchSize(0) loads everything with the first next()") {
    val rs = mongoResultSet(statement(0).executeQuery(s"select i from $rows order by i"))
    assert(rs.next())
    assertEquals(rs.fetchedRows, rowCount)
    rs.close()
  }

  // characterization: the streaming result must give the same positions as the materialised one
  test("characterization: isBeforeFirst, isFirst, isLast, isAfterLast and getRow are equal for streaming and materialised results (0, 1, 5 rows)") {
    def table(fetchSize: Int, n: Int): List[(Boolean, Boolean, Boolean, Boolean, Boolean, Int)] = {
      val rs                          = statement(fetchSize).executeQuery(s"select i from $rows where i <= $n order by i")
      val steps                       = ArrayBuffer[(Boolean, Boolean, Boolean, Boolean, Boolean, Int)]()
      def record(next: Boolean): Unit = steps += ((next, rs.isBeforeFirst, rs.isFirst, rs.isLast, rs.isAfterLast, rs.getRow))
      record(next = false)
      (0 to n).foreach(
        _ => record(rs.next())
      )
      rs.close()
      steps.toList
    }
    List(0, 1, 5).foreach(
      n => assertEquals(table(2, n), table(0, n), s"rows: $n")
    )
  }

  // characterization: closing the result set cancels the source
  test("characterization: close() of the result set sets isCancelled") {
    val rs = mongoResultSet(statement(fetchBatch).executeQuery(s"select i from $rows"))
    assert(!rs.isCancelled)
    rs.close()
    assert(rs.isCancelled)
    assert(rs.isClosed)
  }

  // RED: the statement does not know its result set
  test("close() of the statement closes its open result set") {
    val stmt = statement(fetchBatch)
    val rs   = mongoResultSet(stmt.executeQuery(s"select i from $rows"))
    stmt.close()
    assert(rs.isCancelled)
    assert(rs.isClosed)
  }

  // RED: the statement does not know its previous result set
  test("a second executeQuery of the statement cancels the first stream") {
    val stmt   = statement(fetchBatch)
    val first  = mongoResultSet(stmt.executeQuery(s"select i from $rows"))
    val second = mongoResultSet(stmt.executeQuery(s"select i from $rows"))
    assert(first.isCancelled)
    assert(!second.isCancelled)
    second.close()
  }

  // RED: the connection has no registry of its open streams; the next() check is characterization (passes already)
  test("connection.close() cancels all open streams, next() throws SQLException") {
    val conn   = ownConnection()
    val first  = mongoResultSet(statement(fetchBatch, conn).executeQuery(s"select i from $rows"))
    val second = mongoResultSet(statement(fetchBatch, conn).executeQuery(s"select i from $rows"))
    assert(first.next())
    conn.close()
    assert(first.isCancelled)
    assert(second.isCancelled)
    intercept[SQLException](first.next())
    intercept[SQLException](second.next())
  }

  // characterization: an error before the first element is thrown by executeQuery
  test("characterization: an error before the first element is thrown by executeQuery") {
    val stub = new StubObservable(_.onError(new RuntimeException("boom before")))
    val e    = intercept[SQLException](stubbedStatement(fetchBatch, stub).executeQuery(s"select i from $rows"))
    assert(e.getMessage.contains("boom before"), e.getMessage)
  }

  // RED: today the error is thrown by executeQuery (the result is read completely there)
  test("an error after the first batch is thrown by next() as SQLException") {
    val stub = new StubObservable(
      observer => {
        batchOf(fetchBatch)(observer)
        observer.onError(new RuntimeException("boom after"))
      }
    )
    val rs   = stubbedStatement(fetchBatch, stub).executeQuery(s"select i from $rows")
    var read = 0
    val e    = intercept[SQLException] {
      while (rs.next()) read += 1
    }
    assert(read >= 1 && read <= fetchBatch, s"read $read")
    assert(e.getMessage.contains("boom after"), e.getMessage)
  }

  // characterization: the first element never arrives, the query timeout ends the wait (the wait is the timeout, no time assertion)
  test("characterization: a stub that never emits throws SQLTimeoutException from executeQuery") {
    val stmt = stubbedStatement(
      fetchBatch,
      new StubObservable(
        _ => ()
      )
    )
    stmt.setQueryTimeout(1)
    intercept[SQLTimeoutException](stmt.executeQuery(s"select i from $rows"))
  }

  // RED: today executeQuery waits for the completion and throws the timeout itself
  test("a stub that emits one batch and then stalls throws SQLTimeoutException from next()") {
    val stmt = stubbedStatement(fetchBatch, new StubObservable(batchOf(fetchBatch)))
    stmt.setQueryTimeout(1)
    val rs   = stmt.executeQuery(s"select i from $rows")
    var read = 0
    intercept[SQLTimeoutException] {
      while (rs.next()) read += 1
    }
    assert(read >= 1 && read <= fetchBatch, s"read $read")
  }

  // characterization: an aggregate without GROUP BY over no rows is one row, also with a fetch size
  test("characterization: SELECT count(*) over no rows gives one row with a fetch size") {
    val rs = statement(fetchBatch).executeQuery(s"select count(*) as c from $rows where i > ${rowCount + 1000}")
    assert(rs.next())
    assertEquals(rs.getInt("c"), 0)
    assert(!rs.next())
    rs.close()
  }

  // RED: today the metadata is built from all rows (c is a column), streaming builds it from the first batch only
  test("SELECT * builds the metadata from the first batch only when streaming") {
    val streaming = statement(fetchBatch).executeQuery(s"select * from $hetero order by seq")
    val columns   = labels(streaming)
    assert(columns.contains("a") && columns.contains("b"), columns.toString)
    assert(!columns.contains("c"), columns.toString)
    streaming.close()
  }

  // characterization: materialised results keep the union of all rows; an explicit select list is the same in both modes
  test("characterization: materialised SELECT * has the union of all rows, an explicit select list is unchanged when streaming") {
    assert(labels(statement(0).executeQuery(s"select * from $hetero order by seq")).contains("c"))
    val explicit = statement(fetchBatch).executeQuery(s"select a, c from $hetero order by seq")
    assertEquals(labels(explicit), List("a", "c"))
    explicit.close()
  }

  // characterization: the rows are the same, streaming only changes how they are read
  test("characterization: 20 queries give equal rows materialised and streaming") {
    val queries = List(
      "select * from people order by id asc",
      "select id, guid, name, age, balance from people where age < 30 order by id asc",
      "select id, name from people where age < 30 order by id asc limit 10 offset 5",
      "select age, count(*) as cnt from people group by age order by age asc",
      "select count(*) as c from people",
      "select distinct age from people order by age asc",
      "select id, name from people where name like 'A%' order by id asc",
      "select id, name from people where age between 20 and 30 order by id asc",
      "select id from people where age in (20, 21, 22) order by id asc",
      "select max(age) as m, min(age) as n from people",
      "select sum(age) as s, avg(age) as a from people",
      "select id, name from people order by name desc, id asc limit 25",
      "select id from people where age > 1000",
      "select count(*) as tmp, sum(age) from empty",
      "select id, age from people where age is not null order by id asc",
      "select id from people where active = true order by id asc",
      "select id, name from people where id >= 100 and id < 130 order by id asc",
      "select age, count(*) as cnt from people group by age having count(*) > 5 order by age asc",
      "select id from people where age >= 30 or age < 20 order by id asc",
      "select id, balance from people order by balance desc, id asc limit 15"
    )
    assertEquals(queries.size, 20)
    queries.foreach {
      sql =>
        val materialised = statement(0).executeQuery(sql)
        val expected     = readAll(materialised)
        materialised.close()
        val streaming = statement(7).executeQuery(sql)
        val actual    = readAll(streaming)
        streaming.close()
        assertEquals(actual, expected, sql)
    }
  }

  // RED for the streaming half: the result set always returns 1 today
  test("getFetchSize of the result set is 1 materialised and the fetch size when streaming") {
    val materialised = statement(0).executeQuery(s"select i from $rows")
    assertEquals(materialised.getFetchSize, 1)
    materialised.close()
    val streaming = statement(fetchBatch).executeQuery(s"select i from $rows")
    assertEquals(streaming.getFetchSize, fetchBatch)
    streaming.close()
  }

  // characterization: the seam of the query only decides which observable is read, the materialised path keeps working with it
  test("characterization: the runQuery seam feeds the materialised path with a stub observable") {
    val stmt = stubbedStatement(
      0,
      new StubObservable(
        observer => {
          batchOf(3)(observer)
          observer.onComplete()
        }
      )
    )
    val rs = stmt.executeQuery(s"select i from $rows")
    assertEquals(readAll(rs), Vector(List("1"), List("2"), List("3")))
  }

  // ---- review findings ----

  // a reader on another thread that waits for the next batch, ended by close() from the test thread; the outcome of the reader
  private def blockedReader(rs: ResultSet, interrupt: Boolean, stop: () => Unit = null): (Option[Throwable], Boolean) = {
    val ready       = new CountDownLatch(1)
    val outcome     = new AtomicReference[Option[Throwable]](None)
    val interrupted = new AtomicBoolean(false)
    val reader      = new Thread(
      () => {
        try {
          var count = 0
          while (rs.next()) {
            count += 1
            if (count == fetchBatch) ready.countDown()
          }
        }
        catch { case e: Throwable => outcome.set(Some(e)) }
        interrupted.set(Thread.interrupted())
      }
    )
    reader.setDaemon(true)
    reader.start()
    ready.await()
    awaitBlocked(reader)
    if (interrupt) reader.interrupt() else if (stop != null) stop() else rs.close()
    // the join is only a guard against a hang
    reader.join(30000)
    if (reader.isAlive) {
      reader.interrupt()
      fail("the reader still waits after the close")
    }
    (outcome.get(), interrupted.get())
  }

  // RED (finding 1): close() from another thread does not wake the reader, which waits without a limit
  test("close() from another thread ends a reader that waits for the next batch with SQLException") {
    val stmt = stubbedStatement(fetchBatch, stalledBatch())
    stmt.setQueryTimeout(0)
    val (outcome, _) = blockedReader(stmt.executeQuery(s"select i from $rows"), interrupt = false)
    assert(outcome.exists(_.isInstanceOf[SQLException]), outcome.toString)
  }

  // RED (finding 10): the interrupt flag is cleared by the wait
  test("an interrupt of the reader ends the wait with SQLException and keeps the interrupt flag") {
    val stmt = stubbedStatement(fetchBatch, stalledBatch())
    stmt.setQueryTimeout(0)
    val (outcome, flag) = blockedReader(stmt.executeQuery(s"select i from $rows"), interrupt = true)
    assert(outcome.exists(_.isInstanceOf[SQLException]), outcome.toString)
    assert(flag, "interrupt flag was cleared")
  }

  // RED (finding 2): the timeout does not cancel the subscription and a later next() waits again and can return rows
  test("a timeout from next() is terminal: the subscription is cancelled, later rows are not returned") {
    val stub = stalledBatch()
    val stmt = stubbedStatement(fetchBatch, stub)
    stmt.setQueryTimeout(1)
    val rs = stmt.executeQuery(s"select i from $rows")
    intercept[SQLTimeoutException](while (rs.next()) ())
    assert(stub.subscription.isUnsubscribed)
    stub.observer.onNext(Document("i" -> 99))
    intercept[SQLException](rs.next())
    intercept[SQLException](rs.next())
  }

  // characterization (finding 2): the constructor closes the source when the wait for the first batch times out
  test("a timeout before the first row cancels the subscription") {
    val stub = new StubObservable(
      _ => ()
    )
    val stmt = stubbedStatement(fetchBatch, stub)
    stmt.setQueryTimeout(1)
    intercept[SQLTimeoutException](stmt.executeQuery(s"select i from $rows"))
    assert(stub.subscription.isUnsubscribed)
  }

  // characterization (finding 3): every way to end a result unsubscribes
  test("characterization: rs.close(), stmt.close(), a second query and an error before the first row unsubscribe") {
    val viaResultSet = stalledBatch()
    stubbedStatement(fetchBatch, viaResultSet).executeQuery(s"select i from $rows").close()
    assert(viaResultSet.subscription.isUnsubscribed, "rs.close")

    val viaStatement = stalledBatch()
    val stmt         = stubbedStatement(fetchBatch, viaStatement)
    stmt.executeQuery(s"select i from $rows")
    stmt.close()
    assert(viaStatement.subscription.isUnsubscribed, "stmt.close")

    val created = ArrayBuffer[StubObservable]()
    val again   = stubbedStatementWith(fetchBatch) {
      () =>
        val stub = stalledBatch()
        created += stub
        stub
    }
    again.executeQuery(s"select i from $rows")
    again.executeQuery(s"select i from $rows")
    assert(created.head.subscription.isUnsubscribed, "second query")
    assert(!created.last.subscription.isUnsubscribed)
    created.last.subscription.unsubscribe()

    val failing = new StubObservable(_.onError(new RuntimeException("boom")))
    intercept[SQLException](stubbedStatement(fetchBatch, failing).executeQuery(s"select i from $rows"))
    assert(failing.subscription.isUnsubscribed, "error before the first row")
  }

  // characterization (finding 3): the registry of the connection unsubscribes
  test("characterization: connection.close() unsubscribes the open streams") {
    val conn = ownConnection()
    val stub = stalledBatch()
    stubbedStatementWith(fetchBatch, conn)(
      () => stub
    ).executeQuery(s"select i from $rows")
    conn.close()
    assert(stub.subscription.isUnsubscribed)
  }

  // characterization (finding 3): the one synthesised row of an empty aggregate ends the stream
  test("characterization: the synthesised row of an empty aggregate unsubscribes the stream") {
    val stub = new StubObservable(_.onComplete())
    val rs   = stubbedStatement(fetchBatch, stub).executeQuery(s"select count(*) as c from $rows")
    assert(stub.subscription.isUnsubscribed)
    assert(rs.next())
    assertEquals(rs.getInt("c"), 0)
  }

  // characterization (finding 3): onSubscribe after close() is unsubscribed immediately
  test("characterization: a subscription that arrives after close() is unsubscribed immediately") {
    val stub = new StubObservable(batchOf(fetchBatch), autoSubscribe = false)
    val rs   = stubbedStatement(fetchBatch, stub).executeQuery(s"select i from $rows")
    rs.close()
    assert(!stub.subscription.isUnsubscribed)
    stub.signalSubscribe()
    assert(stub.subscription.isUnsubscribed)
  }

  // characterization (finding 4): the real server with a query timeout (timeoutMode ITERATION) and a batch size
  test("characterization: setQueryTimeout(30) and setFetchSize(10) read all 2000 rows") {
    val stmt = statement(fetchBatch)
    stmt.setQueryTimeout(30)
    val rs = stmt.executeQuery(s"select i from $rows order by i")
    var n  = 0
    while (rs.next()) {
      n += 1
      assertEquals(rs.getInt("i"), n)
    }
    assertEquals(n, rowCount)
    rs.close()
  }

  // RED (finding 7): the statement parses first and does not reach the close of the previous stream
  test("a query that does not parse still closes the previous streaming result set") {
    val stub = stalledBatch()
    val stmt = stubbedStatement(fetchBatch, stub)
    val rs   = mongoResultSet(stmt.executeQuery(s"select i from $rows"))
    intercept[SQLException](stmt.executeQuery("not sql"))
    assert(rs.isCancelled)
    assert(stub.subscription.isUnsubscribed)
  }

  // characterization (finding 9): a publisher that delivers more than requested does not hang the reader
  test("characterization: a stub that delivers more than requested gives all rows") {
    val total                   = 45
    var remaining               = total
    var stubRef: StubObservable = null
    val subscription            = new StubSubscription(
      n => {
        val count = math.min(n + 5, remaining.toLong).toInt
        (1 to count).foreach(
          _ => stubRef.observer.onNext(Document("i" -> 1))
        )
        remaining -= count
        if (remaining == 0) stubRef.observer.onComplete()
      }
    )
    val stub = new StubObservable(_ => (), subscription = subscription)
    stubRef = stub
    val rs = stubbedStatement(fetchBatch, stub).executeQuery(s"select i from $rows")
    var n  = 0
    while (rs.next()) n += 1
    assertEquals(n, total)
  }

  test("MongoSqlQueryHolder.isSelect is true for a SELECT only") {
    assert(MongoSqlQueryHolder(s"select i from $rows").isSelect)
    assert(!MongoSqlQueryHolder(s"delete from $rows where i = -1").isSelect)
  }

  // review 4.0.0 M13c: the metadata stays first-batch based (documented), but a field that first appears after the first batch
  // is never "Column not found": null for rows without it, the value for rows with it
  test("M13c: a field that first appears after the first batch is readable by name on every row") {
    val name = "stream_late_field"
    val dao  = TestDatabase.provider.dao(name)
    dao.drop().result()
    dao
      .insertMany(
        (1 to 10).map(
          i => if (i > 8) Document("seq" -> i, "late_field" -> s"l$i") else Document("seq" -> i)
        )
      )
      .result()
    try {
      val rs     = statement(2).executeQuery(s"select * from $name order by seq")
      val values = ArrayBuffer[String]()
      while (rs.next()) values += rs.getString("late_field")
      assertEquals(values.toList, List.fill(8)(null: String) ++ List("l9", "l10"))
    }
    finally dao.drop().result()
  }

  test("an unknown column of a fully loaded SELECT * is a SQLException") {
    val name = "stream_typo_field"
    val dao  = TestDatabase.provider.dao(name)
    dao.drop().result()
    dao
      .insertMany(
        (1 to 3).map(
          i => Document("seq" -> i, "label" -> s"l$i")
        )
      )
      .result()
    try {
      val rs = statement(0).executeQuery(s"select * from $name order by seq")
      assert(rs.next())
      assertEquals(rs.getString("label"), "l1")
      intercept[java.sql.SQLException](rs.getString("lable"))
      intercept[java.sql.SQLException](rs.findColumn("lable"))
    }
    finally dao.drop().result()
  }

  // RED (Task 16): cancel() throws today
  test("cancel closes streaming result set") {
    val stmt = statement(fetchBatch)
    val rs   = stmt.executeQuery(s"select i from $rows")
    assert(rs.next())
    stmt.cancel()
    assert(rs.isClosed)
    intercept[SQLException](rs.next())
  }

  test("cancel from another thread ends a reader that waits for the next batch with SQLException") {
    val stmt = stubbedStatement(fetchBatch, stalledBatch())
    stmt.setQueryTimeout(0)
    val (outcome, _) = blockedReader(stmt.executeQuery(s"select i from $rows"), interrupt = false, stop = () => stmt.cancel())
    assert(outcome.exists(_.isInstanceOf[SQLException]), outcome.toString)
  }

  test("cancel without result is a no-op") {
    val stmt = statement(fetchBatch)
    stmt.cancel()
    stmt.close()
  }

}
