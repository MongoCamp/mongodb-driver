# Pagination

In many cases you want to have the possibility to paginate over the response of your query result. MongoCamp MongoDB Driver support the pagination over Aggregation and Filter Response. As well there is an comfort methode to have an foreach over the whole Response, but with pagination to have a lower memory footprint.  

## Aggregation Pagination

::: warning
The Pagination over an aggregation pipeline supports only the response of `Document`, also if you use an case class MongoDAO you will got an `Document` back. 
:::
 
<<< @/../src/test/scala/dev/mongocamp/driver/mongodb/pagination/PaginationAggregationSuite.scala#aggregation-pagination

## Find Pagination

<<< @/../src/test/scala/dev/mongocamp/driver/mongodb/pagination/PaginationFilterSuite.scala#filter-pagination

### Known total count

If you already know the total count, pass it to `paginate(page, rows, knownCount)` and no count query is executed. This works for the aggregation pagination too. The caller is responsible for the count being current. An own implementation of `MongoPagination` that does not override this method still counts on every page.

<<< @/../src/test/scala/dev/mongocamp/driver/mongodb/pagination/PaginationFilterSuite.scala#known-count-pagination

## Default rows

The default page size is read from the config key `dev.mongocamp.mongodb.pagination.rows`. The default value is `100`.

```hocon
dev.mongocamp.mongodb.pagination.rows = 100
```

* `foreach` without a row argument uses this value as batch size.
* `foreach(rows)` streams all documents over one cursor with `rows` as batch size, without a count query. The callback runs on the calling thread.
* `foreach(rows)` with `rows < 1` throws a `MongoCampPaginationException`.
* `paginate(page, rows)` with `rows <= 0` or `page <= 0` throws a `MongoCampPaginationException`, as does a skip above `Int.MaxValue`.

`MongoPaginatedAggregation.paginate` loads the page and the total count with two queries. The queries are not a snapshot: documents that change between them can make the total differ from the page.

## Foreach over Pagination result

### With default row count
<<< @/../src/test/scala/dev/mongocamp/driver/mongodb/pagination/PaginationIterationSuite.scala#foreach-default-rows

### With specific row count
<<< @/../src/test/scala/dev/mongocamp/driver/mongodb/pagination/PaginationIterationSuite.scala#foreach-with-rows
