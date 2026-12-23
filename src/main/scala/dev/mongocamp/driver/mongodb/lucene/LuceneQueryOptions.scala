package dev.mongocamp.driver.mongodb.lucene

import java.util.TimeZone

/** How [[LuceneQueryConverter]] converts a query. The defaults are the behaviour without options.
  *
  * @param searchWithValueAndString
  *   a value that is converted (`123`, `true`, a date) is also searched as text
  * @param caseSensitive
  *   wildcards and prefixes match the case, a prefix (`name:Jo*`) can use the bounds of an index then
  * @param numberWildcards
  *   wildcards and prefixes of number characters also match numbers by their decimal text: `n:1*` finds `10` and `"1a"`. They cannot use an index.
  * @param objectIdWildcards
  *   wildcards and prefixes of hex characters on `_id` also match an ObjectId by its hex text (`_id:6ad7*`)
  * @param exactQuotedValues
  *   a quoted value is the exact text: `*` is no wildcard, and a value that is converted is also searched as text (`note:"2024-06-15"`)
  * @param fullDatesOnly
  *   only a date with a four-digit year, month and day is a date, partial forms (`2014-04`, `2014-W16-7`, `T10:00`) stay text
  * @param wholeDayUpperBound
  *   a day without a time as inclusive upper bound contains the whole day (`d:[* TO 2024-06-15]`)
  * @param timeZone
  *   the time zone of dates without `Z` or an offset
  */
final case class LuceneQueryOptions(
    searchWithValueAndString: Boolean = false,
    caseSensitive: Boolean = false,
    numberWildcards: Boolean = false,
    objectIdWildcards: Boolean = false,
    exactQuotedValues: Boolean = false,
    fullDatesOnly: Boolean = false,
    wholeDayUpperBound: Boolean = false,
    timeZone: TimeZone = TimeZone.getDefault
)
