# Collection Sync

`MongoSyncer` synchronizes collections between two MongoDB instances, for example from a remote database to a local [LocalServer](local-server.md).
Source and target are described by two [MongoConfig](database/config.md) paths in your `application.conf`.

## Setup

`MongoSyncer.fromPath` takes the config path of the source and of the target. Every collection to synchronize is registered with `addOperation` (one operation per collection name, a later one replaces an earlier one).
A `MongoSyncOperation` is defined by the collection name, a `SyncDirection` and the id column (`idColumnName`, default `_id`).

<<< @/../src/test/scala/dev/mongocamp/driver/mongodb/sync/TestSync.scala#syncer-setup{scala}

The syncer exposes `source` and `target` as `DatabaseProvider`, so you can access both databases directly.

## Sync directions

| SyncDirection    | Description                                      |
|------------------|--------------------------------------------------|
| `SourceToTarget` | Default. Documents of the source are synced to the target. |
| `TargetToSource` | Documents of the target are synced to the source. |
| `TwoWay`         | Documents are synced in both directions.         |

`MongoSyncOperation` also has a `syncStrategy` parameter, which currently only accepts `SyncStrategy.SyncAll`.

## Run a sync

`sync(collectionName)` runs the operation registered for the collection and returns a `List[MongoSyncResult]`. For an unknown collection name the result contains an empty `MongoSyncResult` for that name.
`syncAll()` runs all registered operations.
With `SyncDirection.TwoWay` an operation returns two `MongoSyncResult` entries, one per direction.

<<< @/../src/test/scala/dev/mongocamp/driver/mongodb/sync/SyncSuite.scala#sync-run{scala}

| Field            | Description                                                   |
|------------------|---------------------------------------------------------------|
| `collectionName` | Name of the synchronized collection.                          |
| `syncDate`       | Date of the sync run.                                         |
| `acknowleged`    | `true` if the sync finished successfully (spelled this way in the code). |
| `synced`         | Number of documents that were synchronized.                   |
| `countBefore`    | Document count of the collection before the sync.             |
| `countAfter`     | Document count of the collection after the sync.              |
| `syncTime`       | Duration of the sync.                                         |
| `exception`      | `Option[Exception]`, set if the sync failed.                  |

### Sync log

If `writeSyncLogOnMaster` is `true`, every `MongoSyncResult` is also written to the collection named by `syncLogTableName` (`mongo-sync-log` by default) in the source database.

## Terminate

Call `terminate()` when the syncer is no longer needed. It closes the connections of source and target.
Calling `sync` after `terminate()` throws a `MongoSyncException`.

<<< @/../src/test/scala/dev/mongocamp/driver/mongodb/sync/SyncSuite.scala#sync-terminate{scala}

## Configuration

Defaults are defined in the `reference.conf` of the library:

| Key                                           | Default            | Description                                              |
|-----------------------------------------------|--------------------|----------------------------------------------------------|
| `dev.mongocamp.mongodb.sync.maxWait`          | `600`              | Maximum wait time in seconds when loading the collections to compare. |
| `dev.mongocamp.mongodb.sync.syncColumnLastSync`   | `_lastSync`    | Field that stores the time of the last sync.             |
| `dev.mongocamp.mongodb.sync.syncColumnLastUpdate` | `_lastUpdate`  | Field that stores the time of the last update.           |
| `dev.mongocamp.mongodb.sync.writeSyncLogOnMaster` | `false`        | Write the sync results to the sync log collection.       |
| `dev.mongocamp.mongodb.sync.syncLogTableName` | `mongo-sync-log`   | Collection name of the sync log.                         |

Example `application.conf`:

<<< @/../src/test/resources/application.conf#sync_config{json}

## Notes

* After a sync the fields `_lastSync` and `_lastUpdate` (see configuration) are set in both collections when documents were synced.
* The comparison loads the documents of both collections into memory.
* The id column must contain `ObjectId` values. The default `idColumnName` is `_id`.
