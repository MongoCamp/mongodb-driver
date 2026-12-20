# CRUD Functions

## Info

[MongoDAO](index.md) CRUD Collection functions.

## Create

```scala
def insertOne(value: A): Observable[InsertOneResult]
def insertOne(value: A, options: InsertOneOptions): Observable[InsertOneResult]

def insertMany(values: Seq[A]): Observable[InsertManyResult]
def insertMany(values: Seq[A], options: InsertManyOptions): Observable[InsertManyResult]
```

## Update

Methods that need the `_id` of the value (`replaceOne(value)`, `deleteOne(value)`, and `CrudObserver.deleteValue(value)` which delegates to `deleteOne`) throw an `IllegalArgumentException` if it is missing.

```scala
// Replace by _id (reads _id from the value itself)
def replaceOne(value: A): Observable[UpdateResult]
def replaceOne(value: A, options: ReplaceOptions): Observable[UpdateResult]

// Replace with explicit filter
def replaceOne(filter: Bson, value: A): Observable[UpdateResult]
def replaceOne(filter: Bson, value: A, options: ReplaceOptions): Observable[UpdateResult]

// Field-level updates
def updateOne(filter: Bson, update: Bson): Observable[UpdateResult]
def updateOne(filter: Bson, update: Bson, options: UpdateOptions): Observable[UpdateResult]

def updateMany(filter: Bson, update: Bson): Observable[UpdateResult]
def updateMany(filter: Bson, update: Bson, options: UpdateOptions): Observable[UpdateResult]
```

## Delete

```scala
def deleteOne(value: A): Observable[DeleteResult]
def deleteOne(filter: Bson): Observable[DeleteResult]
def deleteOne(filter: Bson, options: DeleteOptions): Observable[DeleteResult]

def deleteMany(filter: Bson): Observable[DeleteResult]
def deleteMany(filter: Bson, options: DeleteOptions): Observable[DeleteResult]

def deleteAll(): Observable[DeleteResult]
def deleteAll(options: DeleteOptions): Observable[DeleteResult]
```

## Atomic Find-and-Modify

For atomic read-modify-write semantics see the dedicated [Find-and-Modify](find-and-modify.md) page.

```scala
def findOneAndUpdate(filter: Bson, update: Bson): SingleObservable[A]
def findOneAndUpdate(filter: Bson, update: Bson, options: FindOneAndUpdateOptions): SingleObservable[A]

def findOneAndDelete(filter: Bson): SingleObservable[A]
def findOneAndDelete(filter: Bson, options: FindOneAndDeleteOptions): SingleObservable[A]

def findOneAndReplace(filter: Bson, replacement: A): SingleObservable[A]
def findOneAndReplace(filter: Bson, replacement: A, options: FindOneAndReplaceOptions): SingleObservable[A]

def upsertOne(filter: Bson, value: A): Observable[UpdateResult]
```

## Bulk Write

```scala
def bulkWrite(requests: List[WriteModel[Document]], ordered: Boolean = true): SingleObservable[BulkWriteResult]
def bulkWrite(requests: List[WriteModel[Document]], options: BulkWriteOptions): SingleObservable[BulkWriteResult]

def bulkWriteMany(values: Seq[A], ordered: Boolean = true): SingleObservable[BulkWriteResult]
def bulkWriteMany(values: Seq[A], options: BulkWriteOptions): SingleObservable[BulkWriteResult]
```

## Import JSON Files

```scala
def importJsonFile(file: File): SingleObservable[BulkWriteResult]
def importJsonFile(url: URL): SingleObservable[BulkWriteResult]
def importJsonFile(uri: URI): SingleObservable[BulkWriteResult]
```

The file contains one JSON document per line (blank lines are skipped but counted in the reported line number).

- The import runs in two passes. Pass 1 runs in the call: it reads the whole file, parses every line and copies the validated content to a temporary snapshot. If a line is malformed, nothing is imported and an `IllegalArgumentException` with the line number is thrown (cause: the parse exception). The original file is not read after the call returns, so later changes of the file do not affect the import.
- Every line is parsed twice: once for the validation in pass 1 and once for the import in pass 2, and the file is copied to the snapshot. For large files this costs additional time and temporary disk space, which is the price for the all-or-nothing behaviour.
- Pass 2 runs when the returned observable is subscribed: it reads the snapshot and writes the documents in batches, one after the other. The batch size is `dev.mongocamp.mongodb.import.batchSize` (default 1000, see [Configuration](../database/config.md)). Reading and parsing run on threads of the shared I/O pool of the library (`mongocamp-gridfs-io-*`), never on a callback thread of the driver, and the observer of the import is signalled on these threads, only one batch of documents is parsed and held in memory at a time. The result is one merged `BulkWriteResult`. It holds one `BulkWriteInsert` per imported document, so the result itself grows with the file like before. The indices of `getInserts` are document indices of the file (blank lines are not counted), not line numbers.
- The snapshot is deleted when the observable terminates (completion, error or cancel). The observable can be subscribed once, a second subscription fails with an `IllegalStateException`. If it is never subscribed and never garbage collected, the snapshot stays in the temp directory until that directory is cleaned up; a dropped observable or subscription deletes it when it is garbage collected. To retry, call `importJsonFile` again.
- The observer is signalled on the I/O pool, with these exceptions: for an empty file (no documents) `onNext` and `onComplete` run synchronously on the thread that calls `subscribe`; the `onError` of a second subscription runs on the thread that calls `subscribe`; if the pool rejects the execution, `onError` runs on the thread of `request` (for a later batch on the callback thread of the driver).
- A NonFatal exception thrown by `onNext` is signalled as `onError` (once, `onComplete` does not follow) and the snapshot is already deleted, like in `GridFSStreamObservable`. An exception thrown by `onError` or `onComplete` is logged.
- A nonexistent file throws a `FileNotFoundException`.
- `importJsonFile(url)` and `importJsonFile(uri)` also accept `http(s):` and `jar:` URLs. Non-`file:` content is copied to a temporary file that is deleted when the call returns, even if the import fails (pass 1 has copied the validated content to the snapshot by then).
- An empty file (or a file with blank lines only) yields a successful, acknowledged `BulkWriteResult` with 0 inserted documents without a server call and without a snapshot. The observable can be subscribed once as well.
- A failure of a bulk write on the server (for example a duplicate key) in batch `k` fails the observable and leaves the batches before `k` written, because the batches are not wrapped in a transaction. Earlier versions wrote the whole file with one non-atomic bulk write, which could also leave a partial import. The `MongoBulkWriteException` is rebuilt: `getWriteResult` is the merge of the batches `1` to `k` (the partial result of batch `k` included) and the indices of `getWriteErrors` are document indices of the file. For other failures than a `MongoBulkWriteException` in batch `k` the batches before `k` are written too, but the number is not part of the exception. Cancelling the subscription or a failure cancels a running write, but a batch that was already sent can still land on the server.
- If the snapshot is changed on disk after the validation and a line no longer parses, the observable fails with an `IllegalStateException` (batches before it were written).

## Transaction Overloads

Every write method also accepts a `ClientSession` as the last argument so it can participate in a `withTransaction` block. See [Transactions](../database/transactions.md) for full details.

```scala
def insertOne(value: A, session: ClientSession): Observable[InsertOneResult]
def insertMany(values: Seq[A], session: ClientSession): Observable[InsertManyResult]
def replaceOne(filter: Bson, value: A, session: ClientSession): Observable[UpdateResult]
def updateOne(filter: Bson, update: Bson, session: ClientSession): Observable[UpdateResult]
def updateMany(filter: Bson, update: Bson, session: ClientSession): Observable[UpdateResult]
def deleteOne(filter: Bson, session: ClientSession): Observable[DeleteResult]
def deleteMany(filter: Bson, session: ClientSession): Observable[DeleteResult]
```
