package dev.mongocamp.driver.mongodb.pagination

import com.mongodb.client.model.Facet
import dev.mongocamp.driver.mongodb._
import dev.mongocamp.driver.mongodb.exception.MongoCampPaginationException
import java.util.concurrent.TimeUnit
import org.mongodb.scala.bson.conversions.Bson
import org.mongodb.scala.bson.BsonArray
import org.mongodb.scala.bson.Document
import org.mongodb.scala.model.Aggregates
import org.mongodb.scala.Observable
import scala.concurrent.duration.Duration
import scala.jdk.CollectionConverters._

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

  private val AggregationKeyMetaData      = "metadata"
  private val AggregationKeyData          = "data"
  private val AggregationKeyMetaDataTotal = "total"

  def paginate(page: Int, rows: Int): PaginationResult[Document] = {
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

    val pipeline   = aggregationPipeline :+ facetStage(skip, rows)
    val dbResponse = dao.Raw.findAggregated(pipeline, allowDiskUse).result(maxWait)

    pageFrom(dbResponse, rows, page)
  }

  // a missing metadata or data entry (e.g. an empty facet result) is treated as "no documents" instead of failing
  private[pagination] def pageFrom(dbResponse: Document, rows: Int, page: Int): PaginationResult[Document] = {
    val count: Long = totalFrom(dbResponse.get(AggregationKeyMetaData).map(_.asArray()).getOrElse(new BsonArray()))

    val allPages = Math.ceil(count.toDouble / rows).toInt
    val list = dbResponse
      .get(AggregationKeyData)
      .map(_.asArray().asScala.map(_.asDocument()).map(Document(_)).toList)
      .getOrElse(List.empty)
    PaginationResult(list, PaginationInfo(count, rows, page, allPages))
  }

  private def facetStage(skip: Long, limit: Int): Bson = {
    val listOfMetaData: List[Bson] = List(Map("$count" -> AggregationKeyMetaDataTotal))
    val listOfPaging: List[Bson]   = List(Map("$skip" -> skip), Map("$limit" -> limit))
    Aggregates.facet(new Facet(AggregationKeyMetaData, listOfMetaData.asJava), new Facet(AggregationKeyData, listOfPaging.asJava))
  }

  override protected def cursor(rows: Int): Observable[Document] = dao.Raw.aggregateCursor(aggregationPipeline, allowDiskUse, rows)

  private[pagination] def countPipeline: Seq[Bson] = aggregationPipeline :+ (Map("$count" -> AggregationKeyMetaDataTotal): Bson)

  def countResult: Long =
    dao.Raw
      .findAggregated(countPipeline, allowDiskUse)
      .resultOption(maxWait)
      .map(_.get(AggregationKeyMetaDataTotal).map(_.asNumber().longValue()).getOrElse(0L))
      .getOrElse(0L)

  private def totalFrom(metadata: BsonArray): Long =
    metadata.asScala.headOption.map(_.asDocument().get(AggregationKeyMetaDataTotal).asNumber().longValue()).getOrElse(0L)

}
