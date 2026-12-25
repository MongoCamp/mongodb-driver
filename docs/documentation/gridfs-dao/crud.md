# CRUD Functions

The functions return `Observable`s of the MongoDB Scala driver. The examples use `.result()`, `.resultList()` and `.resultOption()` from `import dev.mongocamp.driver.mongodb._` to wait for the result.

## Create

You need a filename, a source of data and some kind of metadata.

Possible Metadata types:

* Document
* Map
* Scala Case Class

The metadata is optional and defaults to an empty `Document`. All functions return an `Observable[ObjectId]`. The optional parameter `chunkSizeBytes` sets the chunk size of the uploaded file and defaults to the chunk size of the bucket (255 KiB unless changed with `withChunkSizeBytes`).

::: info
Up to 4.0.2 the default chunk size was 256 KiB. Since 4.0.3 it is 255 KiB, the default of MongoDB, because the chunks then fit into smaller network buffers. Every file stores its own chunk size, so existing files are read as before.
:::

### From a file

```scala
def uploadFile(fileName: String, file: better.files.File, metadata: AnyRef = Document(), chunkSizeBytes: Int): Observable[ObjectId]
```

<<< @/../src/test/scala/dev/mongocamp/driver/mongodb/gridfs/GridFsExamplesSuite.scala#gridfs-upload{scala}

### From an InputStream

```scala
def insertOne(fileName: String, stream: java.io.InputStream, metadata: AnyRef = Document(), chunkSizeBytes: Int): Observable[ObjectId]
```

```scala
ImageFilesDAO.insertOne(filename, stream, metadata)
```

### From an Observable

```scala
def upload(fileName: String, source: Observable[ByteBuffer], metadata: AnyRef = Document(), chunkSizeBytes: Int): Observable[ObjectId]
```

`GridFSStreamObservable` wraps an `InputStream` as `Observable[ByteBuffer]`. Its `bufferSize` (default 64 KiB) must be greater than 0, otherwise an `IllegalArgumentException` is thrown when the observable is created. `isPublishing` is `true` while a subscription is active and `false` again after completion, failure or cancellation, so it is not a "completed" flag. The observable can be subscribed more than once: the lazy variant (created from a stream supplier) opens a fresh stream for every subscriber, the eager variant (created from an existing stream) signals `onError` to the second subscriber. The stream is read and `onNext` is called on a thread of the shared I/O pool (`mongocamp-gridfs-io-N`), not on the thread that calls `request(n)`, so `request(n)` returns immediately and never blocks on a slow stream. `onNext`, `onComplete` and `onError` run on the pool thread, and none of them starts before `onSubscribe` has returned. `onError` runs elsewhere in two cases: for the second subscriber of the eager variant it is called synchronously in `subscribe`, and when the pool rejects the execution it is called on the thread of `request` or `subscribe`, after `onSubscribe` has returned. A NonFatal exception thrown by `onNext` is signalled as `onError`; a fatal error thrown by `onNext` or `onComplete` does not reach the caller of `request` but the uncaught exception handler of the pool thread (the stream is closed, no `onError` follows). A fatal error thrown by `onSubscribe` cancels the subscription and is rethrown to the caller of `subscribe`. Errors while reading, also fatal ones, are signalled as `onError`. `isPublishing` and the closing of the stream change asynchronously after `request`. Thread locals, MDC and the context class loader of the caller are not transferred to the pool thread, which matters for the `InputStream` and a lazy `open()`.

`insertOne(..., stream, ...)` and `uploadFile` with a `chunkSizeBytes` <= 0 throw an `IllegalArgumentException` immediately, before an `Observable` is returned.

### Memory

An upload works in steps: about 2 MB (8 chunks with the default chunk size) are read from the source and stored, then the next part is read. All running uploads of the JVM together hold at most one eighth of the maximum heap in chunks; the system property `dev.mongocamp.mongodb.gridfs.uploadMemoryBytes` (bytes, read once) sets another limit. Uploads wait for each other when the limit is reached. `uploadFile` reserves the memory of a whole step at once and reads its chunks in one go, so it is the fastest way to store a file. `upload` and `insertOne` reserve chunk by chunk, because their source can be slow. A single buffer of a custom `Observable` is not part of the limit, so publish small buffers.

The document in `<bucket>.files` is written last, so a file is visible only when it is complete. When the source or the database fails, or when the subscription is cancelled, the chunks that are already stored are deleted. The original error is reported, an error of the cleanup is added to it as suppressed exception.

A new bucket gets the index `filename, uploadDate` on `<bucket>.files` and the unique index `files_id, n` on `<bucket>.chunks`. An existing index with the same keys is kept as it is.

## Find

The find functions return a `GridFSFindObservable`.

```scala
def find(filter: Bson = Document(), sort: Bson = Document(), limit: Int): GridFSFindObservable
def find(key: String, value: Any): GridFSFindObservable
def findById(oid: ObjectId): GridFSFindObservable
def findByMetadataValue(key: String, value: Any): GridFSFindObservable
```

The optional `limit` restricts the number of returned files, `0` (default) means no limit. `findByMetadataValue` prefixes the key with `metadata.` if it does not start with `metadata`.

<<< @/../src/test/scala/dev/mongocamp/driver/mongodb/gridfs/GridFsExamplesSuite.scala#gridfs-find{scala}

The conversion of a `GridFSFindObservable` to a `List[GridFSFile]` by assignment is only available with the opt-in `MongoImplicits`; without it use `.resultList()`.

## Download

```scala
def downloadToObservable(oid: ObjectId, chunksPerBatch: Int = 4): Observable[ByteBuffer]
def download(id: ObjectId, file: better.files.File): GridFSStreamObserver
def download(id: ObjectId, file: better.files.File, chunksPerBatch: Int): GridFSStreamObserver
def download(oid: ObjectId, outputStream: java.io.OutputStream): GridFSStreamObserver
def download(oid: ObjectId, outputStream: java.io.OutputStream, chunksPerBatch: Int): GridFSStreamObserver
def downloadFileResult(id: ObjectId, file: better.files.File): Long
def downloadFileResult(id: ObjectId, file: better.files.File, maxWait: Duration): Long
def downloadFileResult(id: ObjectId, file: better.files.File, maxWait: Duration, chunksPerBatch: Int): Long
def downloadStreamResult(id: ObjectId, outputStream: java.io.OutputStream): Long
def downloadStreamResult(id: ObjectId, outputStream: java.io.OutputStream, maxWait: Duration): Long
def downloadStreamResult(id: ObjectId, outputStream: java.io.OutputStream, maxWait: Duration, chunksPerBatch: Int): Long
```

Each of these functions first reads the document in `<bucket>.files` to get the length and the chunk size, see [Known file information](#known-file-information) to avoid that query.

`chunksPerBatch` is the number of chunks per response of the database. The default of 4 is about 1 MB with the default chunk size and keeps the memory of parallel downloads small. A file with a small chunk size needs many round trips then, a higher value makes its download faster.

For chunks larger than 255 KiB the number is reduced: a response has at most `chunksPerBatch` × 255 KiB, but at least one chunk. With the default, a file with 1 MB chunks is read one chunk at a time.

The memory of one download is small, the number of parallel downloads is not limited. Limit the parallel transfers in your application and set timeouts for stalled connections: a receiver that does not read on keeps its part of the memory. A download needs a multiple of the chunk size, so avoid chunks of many MB when many downloads run in parallel.

A missing chunk (also at the end of the file), a chunk of an unexpected size or a chunk too many ends the download with a `MongoGridFSException` that names the file and the chunk.

### Known file information

When the document in `<bucket>.files` was already read, pass its values as `GridFSFileInfo`. The download then queries only `<bucket>.chunks`, which makes the download of small files faster.

```scala
def downloadToObservable(file: GridFSFileInfo): Observable[ByteBuffer]
def downloadToObservable(file: GridFSFileInfo, chunksPerBatch: Int): Observable[ByteBuffer]
def downloadToObservable(oid: ObjectId, file: Option[GridFSFileInfo], chunksPerBatch: Int): Observable[ByteBuffer]
```

`download`, `downloadFileResult` and `downloadStreamResult` have the same variants with a `GridFSFileInfo` instead of the `ObjectId`. The variant with an `Option` loads the values itself for `None`. It throws an `IllegalArgumentException` when the `GridFSFileInfo` belongs to another id.

```scala
GridFSFileInfo.fromFile(file)                                     // a GridFSFile of a find function
GridFSFileInfo.fromDocument(document)                             // Option, a document of <bucket>.files
GridFSFileInfo.fromValues(id, length, chunkSize, fileName)        // Option, single values
```

`fromDocument` and `fromValues` return `None` when the id, the length or the chunk size is missing or invalid.

Every chunk is still checked, so wrong values or a file that was deleted in the meantime end the download with a `MongoGridFSException`. An empty file is not checked: with a length of 0 nothing is queried, so it is not noticed when that file was deleted.

::: warning
`download(oid: ObjectId): GridFSDownloadObservable` is deprecated since 4.0.2, use `downloadToObservable`. It reads the file with the MongoDB driver, which receives up to 16 MB per response of the database.
:::

`downloadFileResult` and `downloadStreamResult` block the calling thread until the download has finished and return the number of downloaded bytes. The variants without `maxWait` wait without limit; a stalled connection then blocks until it ends (as in 3.3.7), so pass `maxWait` to bound the wait. Stream errors (for example a failing `OutputStream`) are thrown as an exception, the download is cancelled at the first failing write (the subscription is cancelled, so the driver stops sending chunks), and a download that does not finish within `maxWait` throws a `TimeoutException`. On a timeout (or when the waiting thread is interrupted) the download is cancelled: no further write is admitted and the stream is closed, so the content is incomplete. A write that is already running is not interrupted, the stream is closed right after it. The `GridFSStreamObserver` returned by `download(...)` can be cancelled the same way with `cancel()`.

The `OutputStream` is written on a thread of the shared I/O pool (`mongocamp-gridfs-io-N`), not on the driver callback thread, so a slow `OutputStream` does not block the driver. One chunk is in flight at a time: the next chunk is requested after the write of the previous one has finished. The stream is always closed on a pool thread, after the write in flight has ended, never on the driver thread (also after `onComplete`, `onError` and `cancel()`). The pool is unbounded by default; the system property `dev.mongocamp.mongodb.gridfs.ioThreads` limits it (further transfers then wait for a free thread), but a limit can deadlock coupled streams (a download into a `PipedOutputStream` read by an upload) and callbacks that block on a GridFS result, so do not combine them. The pool threads are daemons: wait for `done` before the JVM exits, a queued close is lost otherwise. An upload (`GridFSStreamObservable`) closes its `InputStream` at once on cancel, as a task of its own on a pool thread (never on the cancelling driver thread), also while a read is blocked (the read then fails and is ignored, no `onNext`/`onError` follow), and before it signals `onError` after a read error. `GridFSStreamObservable` and `GridFSStreamObserver` compare by identity. This also holds when the download is cancelled or fails. `done` (and so `downloadStreamResult` and `downloadFileResult`) ends only when the stream is closed, a failure or a cancellation never completes it while the pool thread still writes. `cancel()` never blocks, not even while the driver runs `request`. A fatal error thrown by the `OutputStream`, by the copy of a chunk or by `close` ends the download (`done` fails, boxed in an `ExecutionException` as for every Scala `Future`) and is then rethrown (on the pool thread to its uncaught exception handler, otherwise to the caller of the callback; an error of `close` always reaches the pool thread that runs the close). A chunk beyond the requested demand ends the download with an `IllegalStateException`. Thread locals, MDC and the context class loader of the calling thread are not transferred to the pool thread, which matters for the `OutputStream`.

<<< @/../src/test/scala/dev/mongocamp/driver/mongodb/gridfs/GridFsExamplesSuite.scala#gridfs-download{scala}

## Update

For file content there is no update. Metadata can be changed, see [Metadata](./metadata.md).

::: warning Official_MongoDB_Documentation
Do not use GridFS if you need to update the content of the entire file atomically. As an alternative you can store multiple versions of each file and specify the current version of the file in the metadata. You can update the metadata field that indicates “latest” status in an atomic update after uploading the new version of the file, and later remove previous versions if needed.
:::

### Rename

```scala
def renameFile(id: ObjectId, newFilename: String): Observable[Unit]
def renameFile(file: GridFSFile, newFilename: String): Observable[Unit]
```

## Delete

A file is deleted by its `ObjectId`.

```scala
def deleteOne(id: ObjectId): Observable[Unit]
```

A `String` id is converted to an `ObjectId` by the implicit from `import dev.mongocamp.driver.mongodb._`. A `GridFSFile` can be passed where an `ObjectId` is expected only with the opt-in `MongoImplicits`.

<<< @/../src/test/scala/dev/mongocamp/driver/mongodb/gridfs/GridFsExamplesSuite.scala#gridfs-rename-delete{scala}

## Bucket configuration

Read only accessors:

* `bucketName: String`
* `chunkSizeBytes: Int`
* `readConcern`, `writeConcern`, `readPreference`

Configuration functions return `Unit`. The settings add up: every call keeps the settings of the earlier calls and changes only its own one. The DAO resolves its bucket from the current database of the `DatabaseProvider` on every use, so it keeps working after `closeClient()` and keeps its settings.

```scala
ImageFilesDAO.withReadConcern(readConcern: ReadConcern)
ImageFilesDAO.withWriteConcern(writeConcern: WriteConcern)
ImageFilesDAO.withChunkSizeBytes(chunkSizeBytes: Int)
ImageFilesDAO.withReadPreference(readPreference: ReadPreference)
```
