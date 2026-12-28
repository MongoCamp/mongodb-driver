package dev.mongocamp.driver.mongodb.pagination

import dev.mongocamp.driver.mongodb._
import dev.mongocamp.driver.mongodb.exception.MongoCampPaginationException
import java.util.concurrent.TimeUnit
import org.mongodb.scala.bson.conversions.Bson
import org.mongodb.scala.bson.Document
import org.mongodb.scala.Observable
import scala.concurrent.duration.Duration

object MongoPaginatedAggregation {
  def apply[A <: Any](dao: MongoDAO[A], aggregationPipeline: List[Bson], allowDiskUse: Boolean, maxWait: Int): MongoPaginatedAggregation[A] =
    MongoPaginatedAggregation(dao, aggregationPipeline, allowDiskUse, Duration(maxWait, TimeUnit.SECONDS))
}

case class MongoPaginatedAggregation[A <: Any](
  dao: MongoDAO[A],
  aggregationPipeline: List[Bson] = List(),
  allowDiskUse: Boolean = false,
  maxWait: Duration = DefaultMaxWaitDuration
) extends MongoPagination[Document] {

  private val AggregationKeyMetaDataTotal = "total"

  def paginate(page: Int, rows: Int): PaginationResult[Document] = loadPage(page, rows, countResult)

  override def paginate(page: Int, rows: Int, knownCount: Long): PaginationResult[Document] = {
    if (knownCount < 0) {
      throw MongoCampPaginationException("knownCount must not be negative.")
    }
    loadPage(page, rows, knownCount)
  }

  private def loadPage(page: Int, rows: Int, totalCount: => Long): PaginationResult[Document] = {
    if (rows <= 0) {
      throw MongoCampPaginationException("rows per page must be greater than 0.")
    }
    if (page <= 0) {
      throw MongoCampPaginationException("page must be greater than 0.")
    }

    val skip = (page - 1).toLong * rows
    if (skip > Int.MaxValue) {
      throw MongoCampPaginationException("page and rows exceed the supported skip range.")
    }

    // data and count are two queries, because one $facet result document has to fit in 16 MB. The queries are not a snapshot,
    // documents changed between them can make the count differ from the page.
    val dataPipeline = aggregationPipeline :+ (Map("$skip" -> skip): Bson) :+ (Map("$limit" -> rows): Bson)
    val list         = dao.Raw.findAggregated(dataPipeline, allowDiskUse).resultList(maxWait)
    val count        = totalCount

    val allPages = Math.ceil(count.toDouble / rows).toInt
    PaginationResult(list, PaginationInfo(count, rows, page, allPages))
  }

  override protected def cursor(rows: Int): Observable[Document] = dao.Raw.aggregateCursor(aggregationPipeline, allowDiskUse, rows)

  private[pagination] def countPipeline: Seq[Bson] = aggregationPipeline :+ (Map("$count" -> AggregationKeyMetaDataTotal): Bson)

  def countResult: Long =
    dao.Raw
      .findAggregated(countPipeline, allowDiskUse)
      .resultOption(maxWait)
      .map(_.get(AggregationKeyMetaDataTotal).map(_.asNumber().longValue()).getOrElse(0L))
      .getOrElse(0L)

}
