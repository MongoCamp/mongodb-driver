# Collection Sync

`MongoSyncer` synchronizes collections between two MongoDB instances, for example from a remote database to a local [LocalServer](local-server.md).
Source and target are described by two [MongoConfig](database/config.md) paths in your `application.conf`.

## Setup

`MongoSyncer.fromPath` takes the config path of the source and of the target. Every collection to synchronize is registered with `addOperation` (one operation per collection name, a later one replaces an earlier one).
A `MongoSyncOperation` is defined by the collection name, a `SyncDirection`, the id column (`idColumnName`, default `_id`) and the `batchSize` (see [Batches](#batches)).

<<< @/../src/test/scala/dev/mongocamp/driver/mongodb/sync/TestSync.scala#syncer-setup{scala}

The syncer exposes `source` and `target` as `DatabaseProvider`, so you can access both databases directly.

## Sync directions

| SyncDirection    | Description                                      |
|------------------|--------------------------------------------------|
| `SourceToTarget` | Default. Documents of the source are synced to the target. |
| `TargetToSource` | Documents of the target are synced to the source. |
| `TwoWay`         | Documents are synced in both directions.         |

Every new or changed document is written with `ReplaceOne` and `upsert`, so a changed document overwrites its counterpart completely. Deletions are never transferred.

The `syncStrategy` parameter of `MongoSyncOperation` is deprecated and has no effect: only `SyncStrategy.SyncAll` exists.

::: warning TwoWay
Both directions are copied one after the other, the last writer per direction wins and there is no conflict resolution. If a document was changed on both sides, the sync does not decide which version is correct, and a change made only in the target may be reverted by the following run.
:::

### Batches

Documents that need to be copied are written with one `bulkWrite` per batch of `batchSize` documents; whether a batch is read again with `$in` is described below. The default is the config `dev.mongocamp.mongodb.sync.batchSize` (`1000`), a value of 0 or less throws an `IllegalArgumentException`. This avoids oversized filters, but both collections are still loaded completely into memory, see [Sync and memory](known-issues/index.md#sync-and-memory).

After a successful run the transferred documents (only those) get `_lastSync` and `_lastUpdate` on both sides. If a batch fails, the earlier batches stay written and the returned `MongoSyncResult` is not acknowledged and holds the exception in `exception`. The ids of the completed batches are stamped on both sides (in chunks of `batchSize`) on a best effort basis: if a stamp call fails, the remaining ones are skipped and the stamp failure is added to the exception as suppressed exception, the documents that stay unstamped are transferred again by the next run. The same holds if the final stamp fails after all batches are written. A rerun only transfers the remaining documents and is safe, because documents are written with upsert.

With `_id` as id column, `SourceToTarget` and `TargetToSource` write the documents exactly as they were loaded for the comparison. The first pass of `TwoWay` writes documents that exist only on the left side as loaded; every document that exists on both sides with different content is read again with `$in`, so a change made on the left side after the load is not lost. A custom id column and the second pass of `TwoWay` read the left side again for every batch.

With the One-Way directions and for documents that are new in the first `TwoWay` pass, a change on the left side after the load is written in its loaded version and the changed version is transferred by the next run. A document that exists only on the left side and is deleted there after the load is written anyway and counted in `synced` (3.3.7 counted only the documents it read again). Deletions are never transferred, so it stays on the other side; with `TwoWay` the next run copies it back.

## Run a sync

`sync(collectionName)` runs the operation registered for the collection and returns a `List[MongoSyncResult]`. For an unknown collection name the result contains an empty `MongoSyncResult` for that name.
`syncAll()` runs all registered operations.
With `SyncDirection.TwoWay` an operation returns two `MongoSyncResult` entries, one per direction.

<<< @/../src/test/scala/dev/mongocamp/driver/mongodb/sync/SyncSuite.scala#sync-run{scala}

| Field            | Description                                                   |
|------------------|---------------------------------------------------------------|
| `collectionName` | Name of the synchronized collection.                          |
| `syncDate`       | Date of the sync run.                                         |
| `acknowledged`   | `true` if the sync finished successfully. The stored field in the sync log is spelled `acknowleged`. |
| `synced`         | Number of documents that were synchronized.                   |
| `countBefore`    | Document count of the collection before the sync.             |
| `countAfter`     | Document count of the collection after the sync.              |
| `syncTime`       | Duration of the sync.                                         |
| `exception`      | `Option[Exception]`, set if the sync failed.                  |

### Sync log

If `writeSyncLogOnMaster` is `true`, every `MongoSyncResult` is also written to the collection named by `syncLogTableName` (`mongo-sync-log` by default) in the source database.

An exception in a logged result is stored with its message and class name. When the log is read back through `MongoSyncResultDAO`, `exception` is a `StoredSyncException`: `className` holds the stored class name (`None` if the log entry only had a plain string), `getMessage` the stored message, which is `null` if none was stored and `""` if it was empty.

## Terminate

Call `terminate()` when the syncer is no longer needed. It closes the connections of source and target.
Calling `sync` after `terminate()` throws a `MongoSyncException`.

<<< @/../src/test/scala/dev/mongocamp/driver/mongodb/sync/SyncSuite.scala#sync-terminate{scala}

## Configuration

Defaults are defined in the `reference.conf` of the library:

| Key                                           | Default            | Description                                              |
|-----------------------------------------------|--------------------|----------------------------------------------------------|
| `dev.mongocamp.mongodb.sync.maxWait`          | `600`              | Maximum wait time in seconds when loading the collections to compare. |
| `dev.mongocamp.mongodb.sync.batchSize`        | `1000`             | Number of documents per batch, 0 or less throws an `IllegalArgumentException`. |
| `dev.mongocamp.mongodb.sync.syncColumnLastSync`   | `_lastSync`    | Field that stores the time of the last sync.             |
| `dev.mongocamp.mongodb.sync.syncColumnLastUpdate` | `_lastUpdate`  | Field that stores the time of the last update.           |
| `dev.mongocamp.mongodb.sync.writeSyncLogOnMaster` | `false`        | Write the sync results to the sync log collection.       |
| `dev.mongocamp.mongodb.sync.syncLogTableName` | `mongo-sync-log`   | Collection name of the sync log.                         |

Example `application.conf`:

<<< @/../src/test/resources/application.conf#sync_config{json}

## Notes

* After a sync the fields `_lastSync` and `_lastUpdate` (see configuration) are set on the transferred documents in both collections.
* The comparison loads the documents of both collections into memory, see [Sync and memory](known-issues/index.md#sync-and-memory).
* The id column can hold values of any BSON type (`ObjectId`, `String`, numbers, ...), the default `idColumnName` is `_id`. Numeric ids are compared by value as in MongoDB (`1`, `1L` and `1.0` are the same id, as are `0`, `0.0` and `-0.0`, and a Double and a Decimal128 `NaN` or `Infinity`). A document without a value in the id column fails the sync.
* With a custom `idColumnName`, documents are matched by that column and the counterpart keeps its own `_id`: the `_id` of the transferred document is not written, because it is immutable in MongoDB. A document that does not exist in the target yet is inserted with its source `_id`. The `_id` is ignored when comparing the documents. A `null` value in the id column fails the sync like a missing one.
