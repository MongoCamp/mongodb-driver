package dev.mongocamp.driver.mongodb.database

import dev.mongocamp.driver.mongodb._
import java.util.Date
import org.mongodb.scala.bson.Document

case class CollectionStatus(
  ns: String,
  collectionType: String,
  scaleFactor: Int,
  size: Double,
  count: Long,
  storageSize: Double,
  avgObjSize: Long,
  nindexes: Int,
  indexSizes: Map[String, Long],
  totalIndexSize: Long,
  ok: Int,
  fetched: Date,
  map: Map[String, Any]
)

object CollectionStatus {
  def apply(document: Document): CollectionStatus = {
    val map = document.asPlainMap
    CollectionStatus(
      map.getOrElse("ns", "-").toString,
      map.getOrElse("type", "Standard").toString,
      intValue(map, "scaleFactor"),
      doubleValue(map, "size"),
      longValue(map, "count"),
      doubleValue(map, "storageSize"),
      longValue(map, "avgObjSize"),
      intValue(map, "nindexes"),
      indexSizes(map),
      longValue(map, "totalIndexSize"),
      intValue(map, "ok"),
      new Date(),
      map
    )
  }

  def intValue(map: Map[String, Any], key: String): Int =
    map.getOrElse(key, 0) match {
      case n: Number => n.intValue()
      case _         => 0
    }

  def longValue(map: Map[String, Any], key: String): Long =
    map.getOrElse(key, 0) match {
      case n: Number => n.longValue()
      case _         => 0L
    }

  def doubleValue(map: Map[String, Any], key: String): Double =
    map.getOrElse(key, 0) match {
      case n: Number => n.doubleValue()
      case _         => 0.0
    }

  private def indexSizes(map: Map[String, Any]): Map[String, Long] =
    map.getOrElse("indexSizes", Map()) match {
      case m: scala.collection.Map[_, _] =>
        m.collect {
          case (k: String, n: Number) => k -> n.longValue()
        }.toMap
      case _ => Map.empty
    }
}
