# Pagination

In many cases you want to have the possibility to paginate over the response of your query result. MongoCamp MongoDB Driver support the pagination over Aggregation and Filter Response. As well there is an comfort methode to have an foreach over the whole Response, but with pagination to have a lower memory footprint.  

## Aggregation Pagination

::: warning
The Pagination over an aggregation pipeline supports only the response of `Document`, also if you use an case class MongoDAO you will got an `Document` back. 
:::
 
<<< @/../src/test/scala/dev/mongocamp/driver/mongodb/pagination/PaginationAggregationSuite.scala#aggregation-pagination

## Find Pagination

<<< @/../src/test/scala/dev/mongocamp/driver/mongodb/pagination/PaginationFilterSuite.scala#filter-pagination

## Default rows

The default page size is read from the config key `dev.mongocamp.mongodb.pagination.rows`. The default value is `100`.

```hocon
dev.mongocamp.mongodb.pagination.rows = 100
```

* `foreach` without a row argument uses this value as page size.
* `foreach(rows)` with `rows < 1` loads everything in a single page.
* `paginate(page, rows)` with `rows <= 0` throws a `MongoCampPaginationException`.

## Foreach over Pagination result

### With default row count
<<< @/../src/test/scala/dev/mongocamp/driver/mongodb/pagination/PaginationIterationSuite.scala#foreach-default-rows

### With specific row count
<<< @/../src/test/scala/dev/mongocamp/driver/mongodb/pagination/PaginationIterationSuite.scala#foreach-with-rows
