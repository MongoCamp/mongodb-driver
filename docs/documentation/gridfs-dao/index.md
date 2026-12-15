# GridFSDAO

## Info

GridFSDAO adds MongoDB [GridFS](https://docs.mongodb.com/manual/core/gridfs/) support.

It provides easy upload, download and metadata handling.

Sometimes also normal collections can be helpful for storing data.

::: warning Official_MongoDB_Documentation
Furthermore, if your files are all smaller than the 16 MB BSON Document Size limit, consider storing each file in a single document instead of using GridFS. You may use the BinData data type to store the binary data. See your drivers documentation for details on using BinData.Furthermore, if your files are all smaller than the 16 MB BSON Document Size limit, consider storing each file in a single document instead of using GridFS. You may use the BinData data type to store the binary data. See your drivers documentation for details on using BinData.
:::

## Usage

A `DatabaseProvider` and a bucket name are required. There is no default bucket name.

The files of a bucket are stored in the collections `<bucket>.files` and `<bucket>.chunks`.

### Create DAO

<<< @/../src/test/scala/dev/mongocamp/driver/mongodb/test/TestDatabase.scala#gridfs-dao{scala}
