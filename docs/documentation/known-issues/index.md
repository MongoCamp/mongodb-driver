# Known Issues

* [Json Converter](json-converter.md)
* [SQL Parameters](sql-parameters.md)

## Sync and memory

`MongoSyncOperation` loads both collections completely into memory to compute the difference, so it is meant for small to medium collections.
Only the transfer is batched: documents that need to be copied are written with one `bulkWrite` per batch of `batchSize` documents. With `_id` as id column they are written as loaded; a custom id column, the second `TwoWay` pass and (first pass) documents that exist on both sides with different content are read again with a `$in` filter per batch. A document deleted on the left side after the load is still written, see [Sync](../sync.md#batches). A batch has at most
`batchSize` documents (config `dev.mongocamp.mongodb.sync.batchSize`, default 1000), which avoids oversized filters.
