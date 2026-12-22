package dev.mongocamp.driver.mongodb.pagination

import com.typesafe.scalalogging.LazyLogging
import dev.mongocamp.driver.mongodb._
import dev.mongocamp.driver.mongodb.dao.BasePersonSuite
import dev.mongocamp.driver.mongodb.exception.MongoCampPaginationException
import dev.mongocamp.driver.mongodb.model.Person
import dev.mongocamp.driver.mongodb.test.TestDatabase._
import dev.mongocamp.driver.mongodb.Aggregate._
import dev.mongocamp.driver.MongoImplicits
import org.mongodb.scala.bson.conversions.Bson
import org.mongodb.scala.model.Aggregates.filter
import org.mongodb.scala.model.Aggregates.sort
import org.mongodb.scala.model.Filters.and
import org.mongodb.scala.model.Filters.equal
import scala.collection.mutable.ArrayBuffer
import scala.concurrent.duration._
import scala.concurrent.Await
import scala.concurrent.ExecutionContext.Implicits.global
import scala.concurrent.Future

class PaginationIterationSuite extends BasePersonSuite with MongoImplicits with LazyLogging {

  test("support with Filter") {
    val paginationFemale = MongoPaginatedFilter(PersonDAO, Map("gender" -> "female"), sortByKey("name"))

    val pageFemale = paginationFemale.paginate(1, 10)

    assertEquals(pageFemale.paginationInfo.allCount, 98L)

    var i           = 0
    val personArray = new ArrayBuffer[Person]()
    // #region foreach-with-rows
    paginationFemale.foreach(5) {
      person =>
        {
          logger.trace(person.toString)
          personArray += person
          i = i + 1
        }
    }
    assertEquals(i, 98)
    // #endregion foreach-with-rows
  }

  test("support with aggregation") {
    val filterStage: Bson = filter(and(equal("gender", "female"), notNullFilter("balance")))

    val sortStage: Bson = sort(sortByKey("age"))

    val pipeline = List(filterStage, sortStage)

    val pagination = MongoPaginatedAggregation(PersonDAO, pipeline, allowDiskUse = true)

    val page = pagination.paginate(1, 10)

    assertEquals(page.paginationInfo.allCount, 98L)

    // #region foreach-default-rows
    var i = 0
    pagination.foreach {
      element =>
        {
          logger.trace(element.toJson())
          i = i + 1
        }
    }
    assertEquals(i, 98)
    // #endregion foreach-default-rows
  }

  private val femaleFilterStage: Bson = filter(equal("gender", "female"))

  private def filterWithoutCount: MongoPaginatedFilter[Person] =
    new MongoPaginatedFilter(PersonDAO, Map("gender" -> "female")) {
      override def countResult: Long = fail("count called")
    }

  private def aggregationWithoutCount: MongoPaginatedAggregation[Person] =
    new MongoPaginatedAggregation(PersonDAO, List(femaleFilterStage)) {
      override def countResult: Long = fail("count called")
    }

  // bounded wait so a hanging implementation cannot block the JVM
  private def bounded[T](body: => T): T = Await.result(Future(body), 30.seconds)

  test("foreach makes no count query (filter)") {
    var i = 0
    filterWithoutCount.foreach(5)(
      _ => i = i + 1
    )
    assertEquals(i, 98)
  }

  test("foreach makes no count query (aggregation)") {
    var i = 0
    aggregationWithoutCount.foreach(5)(
      _ => i = i + 1
    )
    assertEquals(i, 98)
  }

  test("foreach visits every document once") {
    val ids = new ArrayBuffer[Long]()
    MongoPaginatedFilter(PersonDAO).foreach(7)(
      person => ids += person.id
    )
    assertEquals(ids.size.toLong, PersonDAO.count().result())
    assertEquals(ids.distinct.size, ids.size)
  }

  test("foreach visits every document once (aggregation)") {
    val docs = new ArrayBuffer[String]()
    MongoPaginatedAggregation(PersonDAO, List(sort(sortByKey("age")))).foreach(7)(
      d => docs += d.toJson()
    )
    assertEquals(docs.size.toLong, PersonDAO.count().result())
    assertEquals(docs.distinct.size, docs.size)
  }

  test("callback runs on the calling thread") {
    val caller  = Thread.currentThread()
    var foreign = 0
    MongoPaginatedFilter(PersonDAO, Map("gender" -> "female")).foreach(5) {
      _ => if (Thread.currentThread() ne caller) foreign = foreign + 1
    }
    assertEquals(foreign, 0)
  }

  test("nested DAO call inside foreach") {
    var counts = 0L
    bounded {
      MongoPaginatedFilter(PersonDAO, Map("gender" -> "female")).foreach(5) {
        _ => counts = PersonDAO.count().result()
      }
    }
    assertEquals(counts, PersonDAO.count().result())
  }

  test("exception in callback is rethrown") {
    var i = 0
    bounded {
      val e = intercept[IllegalStateException] {
        MongoPaginatedFilter(PersonDAO).foreach(5) {
          _ =>
            i = i + 1
            if (i == 3) throw new IllegalStateException("stop")
        }
      }
      assertEquals(e.getMessage, "stop")
    }
    assert(PersonDAO.count().result() > 0L)
  }

  test("configured rows below 1 is rejected") {
    val pagination = new MongoPaginatedFilter(PersonDAO) {
      override def intConfig(configPath: String, key: String, default: Int): Int = 0
    }
    intercept[MongoCampPaginationException](
      pagination.foreach(
        _ => ()
      )
    )
  }

  test("exception in callback cancels the cursor subscription") {
    val unsubscribed = new java.util.concurrent.atomic.AtomicBoolean(false)
    val pagination   = new MongoPaginatedFilter(PersonDAO) {
      override protected def cursor(rows: Int): org.mongodb.scala.Observable[Person] = {
        val source = super.cursor(rows)
        new org.mongodb.scala.Observable[Person] {
          override def subscribe(observer: org.mongodb.scala.Observer[? >: Person]): Unit =
            source.subscribe(new org.mongodb.scala.Observer[Person] {
              override def onSubscribe(s: org.mongodb.scala.Subscription): Unit =
                observer.onSubscribe(new org.mongodb.scala.Subscription {
                  override def request(n: Long): Unit  = s.request(n)
                  override def unsubscribe(): Unit     = { unsubscribed.set(true); s.unsubscribe() }
                  override def isUnsubscribed: Boolean = s.isUnsubscribed
                })
              override def onNext(result: Person): Unit = observer.onNext(result)
              override def onError(e: Throwable): Unit  = observer.onError(e)
              override def onComplete(): Unit           = observer.onComplete()
            })
        }
      }
    }
    var i = 0
    intercept[IllegalStateException] {
      pagination.foreach(5) {
        _ =>
          i = i + 1
          if (i == 3) throw new IllegalStateException("stop")
      }
    }
    assert(unsubscribed.get())
  }

  test("rows 0 is rejected") {
    intercept[MongoCampPaginationException](
      MongoPaginatedFilter(PersonDAO).foreach(0)(
        _ => ()
      )
    )
    intercept[MongoCampPaginationException](
      MongoPaginatedAggregation(PersonDAO, List(femaleFilterStage)).foreach(0)(
        _ => ()
      )
    )
  }

  test("paginate validates before counting") {
    val f = filterWithoutCount
    intercept[MongoCampPaginationException](f.paginate(0, 10))
    intercept[MongoCampPaginationException](f.paginate(1, 0))
    val a = aggregationWithoutCount
    intercept[MongoCampPaginationException](a.paginate(0, 10))
    intercept[MongoCampPaginationException](a.paginate(1, 0))
  }

  test("paginate with a skip over Int.MaxValue throws") {
    intercept[MongoCampPaginationException](MongoPaginatedFilter(PersonDAO).paginate(Int.MaxValue, 2))
    intercept[MongoCampPaginationException](MongoPaginatedAggregation(PersonDAO, List(femaleFilterStage)).paginate(Int.MaxValue, 2))
  }

}
