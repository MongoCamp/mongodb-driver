# Known Issues

* [Json Converter](json-converter.md)

## Sync and memory

`MongoSyncOperation` loads both collections completely into memory to compute the difference, so it is meant for small to medium collections.
Only the transfer is batched: documents that need to be copied are read with a `$in` filter and written with one `bulkWrite` per batch of
`batchSize` documents (config `dev.mongocamp.mongodb.sync.batchSize`, default 1000), which avoids oversized filters.
A streaming diff based on `_id` and a hash projection is planned as a follow-up.
