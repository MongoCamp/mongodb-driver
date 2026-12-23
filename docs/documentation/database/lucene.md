# Lucene Query

MongoCamp Mongo Driver support the usage of [Lucene Query](https://lucene.apache.org/) to search in the MongoDb.

## Usage
### Explicit Usage
The LuceneConverter has the methods to parse a String to and `Query` and a other to the document conversion.

<<< @/../src/test/scala/dev/mongocamp/driver/mongodb/lucene/LuceneSearchSuite.scala#lucene-parser-with-explicit

### Implicit Usage
Like the Map to Bson conversion there is also an implicit method to convert `Query` to find Bson. 

<<< @/../src/test/scala/dev/mongocamp/driver/mongodb/lucene/LuceneSearchSuite.scala#lucene-parser-with-implicit

### Parse String to Query
We have an individual parser to parse an string to Lucene Query, because the default Lucene Analyser is case-insensitive and convert all search data into lower case. So the best way to seach in MongoDb with Lucene Query is to use this code. 

<<< @/../src/test/scala/dev/mongocamp/driver/mongodb/lucene/LuceneSearchSuite.scala#lucene-parser

### Analyzer and Tokenizer
`LuceneQueryConverter.parse` uses the `MongoCampLuceneAnalyzer` with its default settings. The analyzer gets a factory for the tokenizer as parameter, so the way a search value is split into terms is never chosen silently.

| Parameter          | Default                                                   | Description                                                       |
|--------------------|-----------------------------------------------------------|-------------------------------------------------------------------|
| `stopWords`        | `CharArraySet.EMPTY_SET`                                  | Terms that are removed from the query.                            |
| `tokenizerFactory` | `MongoCampLuceneAnalyzer.defaultTokenizerFactory`         | Creates the Lucene `Tokenizer` that splits the values to terms.   |

The default factory creates a `MongoCampTokenizer` with a `maxTokenLength` of 1000. It splits values only at whitespace, tokens longer than `maxTokenLength` are split into chunks of `maxTokenLength` characters.

To use another tokenizer, create the analyzer with a factory for it, parse the query with the `MongoCampLuceneQueryParser` and convert the result with `LuceneQueryConverter.toDocument`. The `MongoCampLuceneQueryParser` is a Lucene `QueryParser` that allows leading wildcards and searches quoted values as exact value.

<<< @/../src/test/scala/dev/mongocamp/driver/mongodb/lucene/LuceneSearchSuite.scala#lucene-parser-with-tokenizer

The analyzer is thread safe. Lucene creates the token stream components for each thread, so the analyzer calls the factory for each thread and every thread uses its own tokenizer.

::: warning
The factory must create a new `Tokenizer` on each call. A `Tokenizer` instance can not be shared, if the factory returns an instance a second time the analyzer throws an `IllegalStateException`.
:::

### Exact Values
A quoted value is searched as exact value, `name:"Latasha Mcmillan"` finds only documents with exactly this name. The quoted value is not split into terms, so the search is case-sensitive and whitespace is kept as it is. Quotes inside the value are escaped with a backslash (`name:"Hallo \"Welt\""`).

<<< @/../src/test/scala/dev/mongocamp/driver/mongodb/lucene/LuceneSearchSuite.scala#lucene-exact-value

A quoted value with `*` is searched as wildcard query, `name:"Latasha *millan"` finds `Latasha Mcmillan`. A `?` in a quoted value is no wildcard, so `name:"Wie geht's?"` is searched as exact value. A `*` in a quoted value is always a wildcard, also if it is escaped (see [Escaped Characters](#escaped-characters)).

If the query is parsed by another parser, like the Lucene `QueryParser`, quoted values are phrase queries. They are searched as exact value too, but the terms of the phrase are joined by a single space.

### Values
With the default tokenizer values are split only at whitespace, so values like email addresses (`email:john.doe@example.com`) or dates with time zone offset (`registered:20140419T224427000\+0200`) are searched as one value. Leading and trailing single quotes are removed (`'value'` matches `value`).

Wildcard and prefix queries are converted to regular expressions. `*` and `?` are used as wildcards, all other regular expression characters like `.` or `+` are escaped.

Like in Lucene the wildcard value has to match the whole value. The search is case-insensitive and `*` matches line breaks too.

| Query               | Search                                 |
|---------------------|----------------------------------------|
| `name:John*`        | `name` starts with `John`              |
| `name:*Dowe`        | `name` ends with `Dowe`                |
| `name:"*John Dowe*"`| `name` contains `John Dowe`            |
| `name:J?hn`         | `name` is `J` + one character + `hn`   |

### Boolean Semantics
Clauses are mapped by their kind, independent of their order, like Lucene evaluates them.

| Query                  | Meaning                                                                 |
|------------------------|-------------------------------------------------------------------------|
| `a:x AND b:y`          | both match                                                              |
| `a:x OR b:y`           | at least one matches                                                    |
| `NOT a:x`, `-a:x`      | `a` is not `x`                                                          |
| `a:x -c:z`, `-c:z a:x` | `a` is `x` and `c` is not `z` (the order does not matter)               |
| `a:x AND b:y OR c:z`   | Lucene reads this as `+a +b c`: `a` is `x` and `b` is `y`, the optional `c:z` is ignored |
| `+a:x b:y`             | `a` is `x`; the optional `b:y` does not restrict the result             |
| `a:x OR b:y -c:z`      | (`a` is `x` or `b` is `y`) and `c` is not `z`                           |
| `-(a:x AND b:y)`       | not (`a` is `x` and `b` is `y`)                                         |
| `-status:deleted`      | purely negative: all documents except the matches                       |
| `*:* -status:deleted`  | all documents except the matches (same as the purely negative query)    |

Optional clauses only count when their group has no required (`+`, `AND`) clause. Then at least one of them has to match. To combine a user query with a restriction of your application, combine the filters on the BSON level (`Filters.and(userFilter, appFilter)`) instead of concatenating query strings.

Difference from Lucene: Lucene returns no documents for a purely negative query or group. The converter treats a group with only `-` or `NOT` clauses as "all documents except the matches", also for nested groups (`a:x OR (-b:y)` is `a = x OR b != y`).

### Value Type Inference
The converter does not know the type of a field, so it infers the type of every term from its text. The first matching rule wins:

1. Number: the text is converted to a number only if it is written the way the number prints. `42` is a number, `1.5` is a decimal number. `01234` or `1.50` are not numbers, because they do not print the same way.
2. Boolean: exactly `true` or `false` (lowercase).
3. Date: the text is parsed as ISO date (`2020-01`, `2020-01-31`, `2020-01-31T10:15:30`, with optional offset or `Z`) and, if that fails, with the compact patterns like `yyyyMMdd'T'HHmmssSSSZ`, `yyyyMMdd'T'HHmm` or `yyyy-MM-dd'T'HH:mm:ss.SSS`.
4. Otherwise the value stays a string.

Pitfalls:
- Short forms are dates. `v:2020-01` is a date (the first day of the month), and a value with leading zeros like `zip:01234` is not a number, but a date in the year 1234. Use `searchWithValueAndString` (below) for such fields.
- Dates without time zone offset (and without `Z`) are interpreted in the default time zone of the JVM (`user.timezone`). The same query finds a different instant on servers with a different time zone. Add an offset (`2020-01-01T00:00:00Z`) for a reproducible query.
- Quoting does not prevent the inference: `zip:"01234"` is converted like `zip:01234`. Quotes only keep the value from being split into terms.
- The same rules apply to the bounds of ranges.

`LuceneQueryConverter.toDocument(query, searchWithValueAndString = true)` searches the inferred value and the original text: `zip:01234` becomes `$or: [{zip: {$eq: <date 1234>}}, {zip: {$eq: "01234"}}]` and finds a string field `"01234"` too. A negated term (`-zip:01234`) becomes an `$and` of two `$ne`. A text that stays a string produces no alternative.

### Supported Queries
The converter supports term, quoted/phrase, range (also open ranges and comparisons), exists, prefix, wildcard and boolean queries and the match all query (`*:*`, which matches every document, while `-*:*` matches none). A boost (`name:John^2`) is ignored, because a filter has no score, the wrapped query is converted. All other query types (for example fuzzy `name:John~` and regular expression `name:/jo.n/` queries) can not be converted, the conversion throws an `IllegalArgumentException` that names the query type. Earlier versions ignored such queries, so the filter matched every document.

### Field Names
Field names are used as MongoDB keys. Dotted names like `address.city:Berlin` are allowed. Field names that are empty or contain an empty segment or a segment starting with `$` (`$where:x`, `a.$expr:x`, `a..b:x`) are not allowed, the conversion throws an `IllegalArgumentException`. The check is applied to every field a query uses, so an invalid default field throws as soon as a query uses it.

### Ranges and Comparisons
Ranges and comparison operators work for numbers and dates. Open ranges use `*` as bound, `[` and `]` include the bound, `{` and `}` exclude it.

| Query                              | MongoDB                               |
|------------------------------------|---------------------------------------|
| `age:[5 TO 50]`                    | `{"age": {"$gte": 5, "$lte": 50}}`    |
| `age:{5 TO 50}`                    | `{"age": {"$gt": 5, "$lt": 50}}`      |
| `age:[5 TO *]`                     | `{"age": {"$gte": 5}}`                |
| `age:[* TO 5]`                     | `{"age": {"$lte": 5}}`                |
| `age:>=5`, `age:>5`                | `$gte`, `$gt`                         |
| `age:<=5`, `age:<5`                | `$lte`, `$lt`                         |

The colons of a date with time have to be escaped in a comparison (`created:>=2018-01-01T00\:00\:00Z`). A quoted value like `age:">=5"` is an exact value, not a comparison.

### Existing Fields
`_exists_:field` and `field:*` find the documents that have the field, `-_exists_:field` and `-field:*` the documents without the field. Both are converted to `$exists`, so they work for all types of fields, also for numbers, dates and `_id`.

### Escaped Characters
Characters with a special meaning in the Lucene syntax (`\ + - ! ( ) { } [ ] ^ " ~ * ? : / & |`) are escaped with a backslash. An escaped character is always the literal character, so `name:*Mary\-Jane*` finds `Mary-Jane Smith` and `name:*100\**` finds `100*` but not `1000`. A backslash is escaped with a second backslash (`path:*C\\temp*` finds `C\temp`).

| Query                       | Search                                                  |
|-----------------------------|---------------------------------------------------------|
| `name:*Mary\-Jane*`         | `name` contains `Mary-Jane`                             |
| `mail:*a\+b@example.com*`   | `mail` contains `a+b@example.com`                       |
| `name:Mary\-Ja*`            | `name` starts with `Mary-Ja`                            |
| `name:*a\?b*`               | `name` contains `a?b`, the `?` is no wildcard            |
| `name:100\*`                | `name` is `100*`, the `*` is no wildcard                 |

The Lucene `QueryParser` keeps the escape characters only in wildcard values like `*Mary\-Jane*`, the `LuceneQueryConverter` interprets them like Lucene does. In prefix values (`Mary\-Ja*`), values without wildcard and quoted values the parser removes the escape characters before the value is converted.

::: warning
In a quoted value the escape characters are removed by the Lucene `QueryParser`, so `\*` and `*` can not be distinguished. A `*` in a quoted value is always a wildcard, `name:"100\**"` finds `100*` and `1000`. To search a literal `*` use an unquoted value with escaped characters, like `name:*100\**`.
:::

The following search cases are tests in `LuceneEscapeSearchSuite`.

<<< @/../src/test/scala/dev/mongocamp/driver/mongodb/lucene/LuceneEscapeSearchSuite.scala#lucene-escape-search-cases

::: tip
A wildcard at the beginning of the value can not use an index of the field, so the search is slow on large collections.
:::

Date values are parsed as ISO date (`2014-04-19T22:44:27+02:00`) or in the basic format (`20140419T224427000+0200`). Date values without time zone offset are interpreted in the default time zone of the JVM (`TimeZone.getDefault`), date values with `Z` as UTC.

An all-digit value with a leading zero (`plz:01067`, also quoted) is text, it is not converted to a number or a date. Plain numbers (`0`, `0.5`) are still converted to numbers.

## Options
`LuceneQueryConverter.toDocument(query, options)` takes `LuceneQueryOptions`. Without them nothing changes, every option is off by default.

| Option | Effect |
|---|---|
| `searchWithValueAndString` | A value that is converted (`123`, `true`, a date) is also searched as text. |
| `caseSensitive` | Wildcards and prefixes match the case. A prefix (`name:Jo*`) uses the bounds of an index then. |
| `numberWildcards` | Patterns of number characters also match numbers by their decimal text: `n:1*` finds `10` and `"1a"`. They can not use an index. |
| `objectIdWildcards` | Patterns of hex characters on `_id` also match an ObjectId by its hex text (`_id:6ad7*`). A prefix uses the index on `_id`. |
| `exactQuotedValues` | A quoted value is the exact text: `*` is no wildcard, and a value that is converted is also searched as text (`note:"2024-06-15"`). |
| `fullDatesOnly` | Only a date with a four-digit year, month and day is a date. `2014-04`, `2014-W16-7` or `T10:00` stay text. |
| `wholeDayUpperBound` | A day without a time as inclusive upper bound contains the whole day (`d:[* TO 2024-06-15]`). |
| `timeZone` | The time zone of dates without `Z` or an offset, by default the one of the JVM. |

```scala
val options = LuceneQueryOptions(caseSensitive = true, timeZone = TimeZone.getTimeZone("UTC"))
val filter  = LuceneQueryConverter.toDocument(LuceneQueryConverter.parse("name:Jo*", "name"), options)
```

## Search Cases
The following search cases show the behavior of the lucene queries in MongoDB. Every search case is a test in `LuceneSearchCasesSuite`, so the cases are always up to date.

The search cases search in these documents, the default field of the queries is `nickname`.

<<< @/../src/test/scala/dev/mongocamp/driver/mongodb/lucene/LuceneSearchCasesSuite.scala#lucene-search-cases-data

Every search case has the query, the names of the found documents and a description.

<<< @/../src/test/scala/dev/mongocamp/driver/mongodb/lucene/LuceneSearchCasesSuite.scala#lucene-search-cases

## Read More
[Lucene Cheatsheet](https://www.lucenetutorial.com/lucene-query-syntax.html)