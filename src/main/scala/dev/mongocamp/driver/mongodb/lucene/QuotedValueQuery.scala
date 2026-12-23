package dev.mongocamp.driver.mongodb.lucene

import org.apache.lucene.index.Term
import org.apache.lucene.search.TermQuery
import org.apache.lucene.search.WildcardQuery

/** The query of a quoted value, it keeps the text between the quotes for `exactQuotedValues` of the [[LuceneQueryOptions]]. */
private[lucene] trait QuotedValueQuery {
  def getTerm: Term
  def quotedValue: String
}

private[lucene] class QuotedTermQuery(term: Term) extends TermQuery(term) with QuotedValueQuery {
  override def quotedValue: String = term.text()
}

private[lucene] class QuotedWildcardQuery(term: Term, override val quotedValue: String) extends WildcardQuery(term) with QuotedValueQuery
