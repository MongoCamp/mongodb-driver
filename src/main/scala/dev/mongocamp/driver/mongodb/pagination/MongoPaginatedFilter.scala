package dev.mongocamp.driver.mongodb.pagination

import dev.mongocamp.driver.mongodb._
import dev.mongocamp.driver.mongodb.exception.MongoCampPaginationException
import java.util.concurrent.TimeUnit
import org.mongodb.scala.bson.conversions.Bson
import org.mongodb.scala.Observable
import scala.concurrent.duration.Duration

object MongoPaginatedFilter {
  def apply[A <: Any](dao: MongoDAO[A], filter: Bson, sort: Bson, projection: Bson, maxWait: Int): MongoPaginatedFilter[A] =
    MongoPaginatedFilter(dao, filter, sort, projection, Duration(maxWait, TimeUnit.SECONDS))
}

case class MongoPaginatedFilter[A <: Any](
  dao: MongoDAO[A],
  filter: Bson = Map(),
  sort: Bson = Map(),
  projection: Bson = Map(),
  maxWait: Duration = DefaultMaxWaitDuration
) extends MongoPagination[A] {

  def paginate(page: Int, rows: Int): PaginationResult[A] = loadPage(page, rows, countResult)

  override def paginate(page: Int, rows: Int, knownCount: Long): PaginationResult[A] = {
    if (knownCount < 0) {
      throw MongoCampPaginationException("knownCount must not be negative.")
    }
    loadPage(page, rows, knownCount)
  }

  private def loadPage(page: Int, rows: Int, totalCount: => Long): PaginationResult[A] = {
    if (rows <= 0) {
      throw MongoCampPaginationException("rows per page must be greater than 0.")
    }
    if (page <= 0) {
      throw MongoCampPaginationException("page must be greater than 0.")
    }
    val skipLong = (page - 1).toLong * rows
    if (skipLong > Int.MaxValue) {
      throw MongoCampPaginationException("page and rows exceed the supported skip range.")
    }
    val count        = totalCount
    val allPages     = Math.ceil(count.toDouble / rows).toInt
    val responseList = dao.find(filter, sort, projection, rows, skipLong.toInt).resultList(maxWait)
    PaginationResult(responseList, PaginationInfo(count, rows, page, allPages))
  }

  def countResult: Long = dao.count(filter).result(maxWait)

  override protected def cursor(rows: Int): Observable[A] = dao.findCursor(filter, sort, projection, rows)

}
