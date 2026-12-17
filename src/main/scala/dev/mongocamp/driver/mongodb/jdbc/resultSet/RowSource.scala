package dev.mongocamp.driver.mongodb.jdbc.resultSet

import org.mongodb.scala.bson.collection.immutable.Document

/** Forward only source of the rows of a result set. */
private[jdbc] trait RowSource {
  def hasNext: Boolean
  def next(): Document
  def close(): Unit

  /** Number of rows loaded (fetched from the server or held in memory) so far. */
  def fetched: Int

  /** The rows the metadata is built from. */
  def metadataRows: Iterable[Document]
}

/** The rows of an already loaded result, read by an iterator over a `Vector` (no index lookups, O(1) per row). */
private[jdbc] class ListRowSource(private[jdbc] val all: Vector[Document]) extends RowSource {
  private val iterator = all.iterator

  override def hasNext: Boolean = iterator.hasNext

  override def next(): Document = iterator.next()

  override def close(): Unit = ()

  override def fetched: Int = all.size

  override def metadataRows: Iterable[Document] = all
}
