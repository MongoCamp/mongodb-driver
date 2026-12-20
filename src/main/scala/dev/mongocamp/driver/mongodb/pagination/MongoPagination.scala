package dev.mongocamp.driver.mongodb.pagination

import dev.mongocamp.driver.mongodb.database.ConfigHelper
import dev.mongocamp.driver.mongodb.exception.MongoCampPaginationException
import org.mongodb.scala.Observable

trait MongoPagination[A <: Any] extends ConfigHelper {
  def paginate(page: Int, rows: Int): PaginationResult[A]
  def countResult: Long

  def maxWait: scala.concurrent.duration.Duration

  protected def cursor(rows: Int): Observable[A]

  def foreach(a: A => Unit): Unit = {
    val rows = intConfig(configPath = "dev.mongocamp.mongodb.pagination", key = "rows")
    foreach(rows)(a)
  }

  /** Streams all documents over one cursor with `rows` as batch size, the callback runs on the calling thread. */
  def foreach(rows: Int)(a: A => Unit): Unit = {
    if (rows < 1) {
      throw MongoCampPaginationException("rows per page must be greater than 0.")
    }
    val iterator = new BlockingObservableIterator[A](cursor(rows), rows, maxWait)
    try iterator.foreach(a)
    finally iterator.close()
  }

}
