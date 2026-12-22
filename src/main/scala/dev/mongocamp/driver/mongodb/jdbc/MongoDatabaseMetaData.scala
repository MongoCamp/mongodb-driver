package dev.mongocamp.driver.mongodb.jdbc

import com.mongodb.spi.dns.DnsClient
import com.mongodb.ConnectionString
import com.vdurmont.semver4j.Semver
import dev.mongocamp.driver.mongodb.bson.BsonConverter
import dev.mongocamp.driver.mongodb.database.CollectionInfo
import dev.mongocamp.driver.mongodb.database.ConfigHelper
import dev.mongocamp.driver.mongodb.database.DatabaseProvider.CollectionSeparator
import dev.mongocamp.driver.mongodb.database.MongoIndex
import dev.mongocamp.driver.mongodb.jdbc.resultSet.MongoDbResultSet
import dev.mongocamp.driver.mongodb.schema.SchemaAnalysisField
import dev.mongocamp.driver.mongodb.schema.SchemaExplorer
import dev.mongocamp.driver.mongodb.sql.MongoSqlQueryHolder
import dev.mongocamp.driver.mongodb.BuildInfo
import dev.mongocamp.driver.mongodb.GenericObservable
import java.net.URLEncoder
import java.nio.charset.StandardCharsets
import java.sql.Connection
import java.sql.DatabaseMetaData
import java.sql.ResultSet
import java.sql.RowIdLifetime
import java.sql.SQLException
import java.sql.Types
import java.util.regex.Pattern
import org.mongodb.scala.bson.collection.immutable.Document
import org.mongodb.scala.bson.BsonNull
import org.mongodb.scala.bson.BsonString
import scala.collection.immutable.ListMap
import scala.collection.mutable.ArrayBuffer
import scala.jdk.CollectionConverters._
import scala.util.Try

class MongoDatabaseMetaData(connection: MongoJdbcConnection) extends DatabaseMetaData {
  private lazy val semVer      = new Semver(BuildInfo.version)
  private lazy val jdbcSemVer  = new Semver("4.2.0")
  private lazy val CatalogName = MongoJdbcCatalog.Name
  // the product name is not the catalog: both are "mongodb", but they may differ
  private val ProductName = "mongodb"

  // the columns of the metadata result sets are in the order of the JDBC specification, a plain Map would list them in hash order
  private def ordered(entries: ListMap[String, Any]): Document = {
    val bson = new org.bson.BsonDocument()
    entries.foreach {
      case (key, value) => bson.put(key, BsonConverter.toBson(value))
    }
    Document(bson)
  }

  // a result set without rows still reports its columns (getMetaData of an empty result set)
  private def resultSetOf(documents: List[Document], columns: List[String]): ResultSet =
    new MongoDbResultSet(null, documents, 10, if (documents.isEmpty) columns else List.empty)

  private def emptyResultSet(columns: List[String]): ResultSet = resultSetOf(List.empty, columns)

  private[jdbc] def readIndexes[A](read: => A): A =
    try read
    catch {
      case e: SQLException => throw e
      case e: Exception    => throw new SQLException(s"reading the indexes failed: ${e.getMessage}", e)
    }

  /** Wraps failures of the underlying MongoDB calls (server selection, timeouts, ...) in a SQLException. */
  private def sqlErrors[A](body: => A): A = {
    checkConnectionOpen()
    try body
    catch {
      case e: SQLException => throw e
      case e: Exception    => throw new SQLException(e.getMessage, e)
    }
  }

  /** Matcher for a JDBC search pattern: `%` is any sequence, `_` any single character, the escape character (see `getSearchStringEscape`) makes them literal
    * and everything else, including regex metacharacters, is literal. `null` and the empty string match everything; the whole name must match.
    */
  private def patternMatcher(pattern: String): String => Boolean = {
    if (pattern == null || pattern.isEmpty) {
      _ => true
    }
    else {
      val regex = Pattern.compile(
        MongoSqlQueryHolder.likeToRegex(pattern, Some(getSearchStringEscape.charAt(0)), lenientEscape = true, maxWildcards = None),
        Pattern.DOTALL
      )
      // a pattern with a trailing % is an anchored prefix without end anchor, one without is anchored at the end
      name => regex.matcher(name).lookingAt()
    }
  }

  /** Matcher for an exact name (not a pattern): `null` and the empty string match everything. */
  private def nameMatcher(name: String): String => Boolean = {
    if (name == null || name.isEmpty) {
      _ => true
    }
    else {
      _ == name
    }
  }

  /** Metadata of a closed connection must not run: the provider would otherwise create a new, never closed client. */
  private def checkConnectionOpen(): Unit =
    if (connection.isClosed) {
      throw new SQLException("Closed MongoJdbcConnection")
    }

  override def allProceduresAreCallable() = false

  override def allTablesAreSelectable(): Boolean = false

  override def getURL: String = {
    connection.sourceUrl.map(MongoDatabaseMetaData.withoutCredentials).getOrElse(connection.getDatabaseProvider.connectionString)
  }

  override def getUserName: String = connection.getDatabaseProvider.config.userName.getOrElse("not set")

  override def isReadOnly: Boolean = connection.isReadOnly

  override def nullsAreSortedHigh(): Boolean = false

  override def nullsAreSortedLow(): Boolean = false

  override def nullsAreSortedAtStart(): Boolean = false

  override def nullsAreSortedAtEnd(): Boolean = false

  override def getDatabaseProductName: String = ProductName

  // the server's buildInfo: `version` and `versionArray` (major, minor, patch, ...)
  // read once per connection and cached there
  private def serverBuildInfo: Document = {
    checkConnectionOpen()
    connection.serverBuildInfo.getOrElse {
      val info = sqlErrors(connection.getDatabaseProvider.runCommand(Document("buildInfo" -> 1)).result(10))
      connection.serverBuildInfo = Some(info)
      info
    }
  }

  override def getDatabaseProductVersion: String =
    sqlErrors(
      serverBuildInfo
        .get("version")
        .map(_.asString().getValue)
        .getOrElse(throw new SQLException("buildInfo has no version"))
    )

  private def serverVersionPart(index: Int): Int =
    sqlErrors(
      serverBuildInfo
        .get("versionArray")
        .map(_.asArray().get(index).asNumber().intValue())
        .getOrElse(throw new SQLException("buildInfo has no versionArray"))
    )

  override def getDriverName: String = BuildInfo.name

  override def getDriverVersion: String = semVer.getValue

  override def getDriverMajorVersion: Int = semVer.getMajor

  override def getDriverMinorVersion: Int = semVer.getMinor

  override def usesLocalFiles(): Boolean = false

  override def usesLocalFilePerTable(): Boolean = false

  override def supportsMixedCaseIdentifiers(): Boolean = true

  override def storesUpperCaseIdentifiers(): Boolean = false

  override def storesLowerCaseIdentifiers(): Boolean = false

  override def storesMixedCaseIdentifiers(): Boolean = false

  override def supportsMixedCaseQuotedIdentifiers(): Boolean = false

  override def storesUpperCaseQuotedIdentifiers(): Boolean = false

  override def storesLowerCaseQuotedIdentifiers(): Boolean = false

  override def storesMixedCaseQuotedIdentifiers(): Boolean = false

  override def getIdentifierQuoteString: String = "\""

  override def getSQLKeywords: String = ""

  override def getNumericFunctions: String = ""

  override def getStringFunctions: String = ""

  override def getSystemFunctions: String = ""

  override def getTimeDateFunctions: String = "date"

  override def getSearchStringEscape: String = "\\"

  override def getExtraNameCharacters: String = null

  override def supportsAlterTableWithAddColumn(): Boolean = false

  override def supportsAlterTableWithDropColumn(): Boolean = false

  override def supportsColumnAliasing(): Boolean = true

  override def nullPlusNonNullIsNull(): Boolean = false

  override def supportsConvert(): Boolean = false

  override def supportsConvert(fromType: Int, toType: Int): Boolean = false

  override def supportsTableCorrelationNames(): Boolean = true

  override def supportsDifferentTableCorrelationNames(): Boolean = false

  override def supportsExpressionsInOrderBy(): Boolean = false

  override def supportsOrderByUnrelated(): Boolean = true

  override def supportsGroupBy(): Boolean = true

  override def supportsGroupByUnrelated(): Boolean = true

  override def supportsGroupByBeyondSelect(): Boolean = true

  override def supportsLikeEscapeClause(): Boolean = true

  override def supportsMultipleResultSets(): Boolean = false

  override def supportsMultipleTransactions(): Boolean = false

  override def supportsNonNullableColumns(): Boolean = true

  override def supportsMinimumSQLGrammar(): Boolean = false

  override def supportsCoreSQLGrammar(): Boolean = false

  override def supportsExtendedSQLGrammar(): Boolean = false

  override def supportsANSI92EntryLevelSQL(): Boolean = false

  override def supportsANSI92IntermediateSQL(): Boolean = false

  override def supportsANSI92FullSQL(): Boolean = false

  override def supportsIntegrityEnhancementFacility(): Boolean = false

  override def supportsOuterJoins(): Boolean = true

  override def supportsFullOuterJoins(): Boolean = false

  override def supportsLimitedOuterJoins(): Boolean = true

  override def getSchemaTerm: String = "database"

  override def getProcedureTerm: String = null

  override def getCatalogTerm: String = "database"

  override def isCatalogAtStart: Boolean = true

  override def getCatalogSeparator: String = "."

  override def supportsSchemasInDataManipulation(): Boolean = false

  override def supportsSchemasInProcedureCalls(): Boolean = false

  override def supportsSchemasInTableDefinitions(): Boolean = false

  override def supportsSchemasInIndexDefinitions(): Boolean = false

  override def supportsSchemasInPrivilegeDefinitions(): Boolean = false

  override def supportsCatalogsInDataManipulation(): Boolean = true

  override def supportsCatalogsInProcedureCalls(): Boolean = false

  override def supportsCatalogsInTableDefinitions(): Boolean = false

  override def supportsCatalogsInIndexDefinitions(): Boolean = false

  override def supportsCatalogsInPrivilegeDefinitions(): Boolean = false

  override def supportsPositionedDelete(): Boolean = false

  override def supportsPositionedUpdate(): Boolean = false

  override def supportsSelectForUpdate(): Boolean = false

  override def supportsStoredProcedures(): Boolean = false

  override def supportsSubqueriesInComparisons(): Boolean = false

  override def supportsSubqueriesInExists(): Boolean = false

  override def supportsSubqueriesInIns(): Boolean = false

  override def supportsSubqueriesInQuantifieds(): Boolean = false

  override def supportsCorrelatedSubqueries(): Boolean = false

  override def supportsUnion(): Boolean = false

  override def supportsUnionAll(): Boolean = false

  override def supportsOpenCursorsAcrossCommit(): Boolean = false

  override def supportsOpenCursorsAcrossRollback(): Boolean = false

  override def supportsOpenStatementsAcrossCommit(): Boolean = false

  override def supportsOpenStatementsAcrossRollback(): Boolean = false

  override def getMaxBinaryLiteralLength: Int = 0

  override def getMaxCharLiteralLength: Int = 0

  override def getMaxColumnNameLength: Int = 0

  override def getMaxColumnsInGroupBy: Int = 0

  override def getMaxColumnsInIndex: Int = 0

  override def getMaxColumnsInOrderBy: Int = 0

  override def getMaxColumnsInSelect: Int = 0

  override def getMaxColumnsInTable: Int = 0

  override def getMaxConnections: Int = 0

  override def getMaxCursorNameLength: Int = 0

  override def getMaxIndexLength: Int = 0

  override def getMaxSchemaNameLength: Int = 0

  override def getMaxProcedureNameLength: Int = 0

  override def getMaxCatalogNameLength: Int = 0

  override def getMaxRowSize: Int = 0

  override def doesMaxRowSizeIncludeBlobs(): Boolean = false

  override def getMaxStatementLength: Int = 0

  override def getMaxStatements: Int = 0

  override def getMaxTableNameLength: Int = 90

  override def getMaxTablesInSelect: Int = 0

  override def getMaxUserNameLength: Int = 0

  override def getDefaultTransactionIsolation: Int = Connection.TRANSACTION_NONE

  override def supportsTransactions(): Boolean = false

  override def supportsTransactionIsolationLevel(level: Int): Boolean = false

  override def supportsDataDefinitionAndDataManipulationTransactions(): Boolean = false

  override def supportsDataManipulationTransactionsOnly(): Boolean = false

  override def dataDefinitionCausesTransactionCommit(): Boolean = false

  override def dataDefinitionIgnoredInTransactions(): Boolean = false

  override def getProcedures(catalog: String, schemaPattern: String, procedureNamePattern: String): ResultSet = emptyResultSet(
    MongoDatabaseMetaData.ProceduresColumns
  )

  override def getProcedureColumns(catalog: String, schemaPattern: String, procedureNamePattern: String, columnNamePattern: String): ResultSet = emptyResultSet(
    MongoDatabaseMetaData.ProcedureColumnsColumns
  )

  override def getTables(catalog: String, schemaPattern: String, tableNamePattern: String, types: Array[String]): ResultSet = sqlErrors {
    val schemaMatches    = patternMatcher(schemaPattern)
    val tableNameMatches = patternMatcher(tableNamePattern)
    // collections (also time-series) are `TABLE`, the legacy `COLLECTION` of earlier versions is accepted as well; views are `VIEW`;
    // null or an empty array (which tools and 3.3.7 callers pass for "any type") returns all; system.* namespaces are never listed
    val anyType                                = types == null || types.isEmpty
    def typeRequested(names: String*): Boolean = anyType || types.exists(
      t =>
        t != null && names.exists(
          name => t.equalsIgnoreCase(name)
        )
    )
    val wantTables                = typeRequested("TABLE", "COLLECTION")
    val wantViews                 = typeRequested("VIEW")
    val documents: List[Document] =
      if (!wantTables && !wantViews) List.empty
      else
        connection.getDatabaseProvider.databaseNames
          .filter(schemaMatches)
          .flatMap(
            dbName => {
              val collDocuments: List[Document] = userCollections(dbName, tableNameMatches)
                .map(
                  info => (info.name, tableType(info))
                )
                .filter {
                  case (_, tableTypeName) => if (tableTypeName == "VIEW") wantViews else wantTables
                }
                .map {
                  case (collName, tableTypeName) =>
                    val remarks = if (tableTypeName == "VIEW") "VIEW" else "COLLECTION"
                    Document(
                      "TABLE_CAT"                 -> BsonString(CatalogName),
                      "TABLE_SCHEM"               -> BsonString(dbName),
                      "TABLE_NAME"                -> BsonString(collName),
                      "TABLE_TYPE"                -> BsonString(tableTypeName),
                      "REMARKS"                   -> BsonString(remarks),
                      "TYPE_CAT"                  -> BsonString(CatalogName),
                      "TYPE_SCHEM"                -> BsonString(dbName),
                      "TYPE_NAME"                 -> BsonString(remarks),
                      "SELF_REFERENCING_COL_NAME" -> BsonNull(),
                      "REF_GENERATION"            -> BsonNull()
                    )
                }
              collDocuments
            }
          )
    resultSetOf(documents, MongoDatabaseMetaData.TablesColumns)
  }

  override def getSchemas: ResultSet = getSchemas("", null)

  override def getCatalogs: ResultSet = {
    val documents = List(Document("TABLE_CAT" -> CatalogName))
    new MongoDbResultSet(null, documents, 10)
  }

  override def getTableTypes: ResultSet = {
    // ordered by TABLE_TYPE as the javadoc requires
    val documents = List(Document("TABLE_TYPE" -> "TABLE"), Document("TABLE_TYPE" -> "VIEW"))
    new MongoDbResultSet(null, documents, 10)
  }

  /** Sample size for the column analysis of `getColumns` (config `dev.mongocamp.mongodb.jdbc.schemaSampleSize`); `None` analyses every document. */
  private[jdbc] def schemaSampleSize: Option[Int] = MongoDatabaseMetaData.configuredSchemaSampleSize

  /** The analysed fields of every (database, collection) pair. At most `MongoDatabaseMetaData.MaxParallelAnalysis` collections are analysed at the same time on
    * a pool that lives only for this call; a result is cached on the connection for its column cache time (cleared by every statement that is not a query).
    */
  private def analyseColumns(targets: List[(String, String)], sampleSize: Option[Int]): Map[(String, String), List[SchemaAnalysisField]] = {
    val now        = System.currentTimeMillis()
    val ttl        = connection.columnCacheMillis
    val generation = connection.columnCacheGeneration.get()
    val cacheKey   = (target: (String, String)) => s"${target._1}$CollectionSeparator${target._2}#${sampleSize.getOrElse(0)}"
    val cached     = targets
      .flatMap(
        target =>
          Option(connection.columnCache.get(cacheKey(target)))
            .filter(
              entry => ttl > 0 && now - entry._1 < ttl
            )
            .map(
              entry => target -> entry._2
            )
      )
      .toMap
    val missing                                                      = targets.filterNot(cached.contains).distinct
    def analyse(target: (String, String)): List[SchemaAnalysisField] = {
      val dao = connection.getDatabaseProvider.dao(s"${target._1}$CollectionSeparator${target._2}")
      new SchemaExplorer().analyzeFields(dao, sample = sampleSize)._2.toList
    }
    val computed: Map[(String, String), List[SchemaAnalysisField]] =
      if (missing.size <= 1)
        missing
          .map(
            target => target -> analyse(target)
          )
          .toMap
      else {
        val pool = java.util.concurrent.Executors.newFixedThreadPool(
          math.min(MongoDatabaseMetaData.MaxParallelAnalysis, missing.size),
          new java.util.concurrent.ThreadFactory {
            override def newThread(runnable: Runnable): Thread = {
              val thread = new Thread(runnable, "mongocamp-jdbc-getcolumns")
              thread.setDaemon(true)
              thread
            }
          }
        )
        try {
          val futures = missing.map(
            target =>
              target -> pool.submit(new java.util.concurrent.Callable[List[SchemaAnalysisField]] {
                override def call(): List[SchemaAnalysisField] = analyse(target)
              })
          )
          futures.map {
            case (target, future) =>
              target -> (try future.get()
              catch {
                case e: java.util.concurrent.ExecutionException => throw Option(e.getCause).getOrElse(e)
              })
          }.toMap
        }
        finally pool.shutdownNow()
      }
    // an invalidation during the analysis (a write on the connection) makes the result possibly stale: it is returned but not cached
    if (ttl > 0) computed.foreach {
      case (target, fields) =>
        connection.columnCache.synchronized {
          if (connection.columnCacheGeneration.get() == generation) connection.columnCache.put(cacheKey(target), (now, fields))
        }
    }
    cached ++ computed
  }

  override def getColumns(catalog: String, schemaPattern: String, tableNamePattern: String, columnNamePattern: String): ResultSet = sqlErrors {
    val schemaMatches     = patternMatcher(schemaPattern)
    val tableNameMatches  = patternMatcher(tableNamePattern)
    val columnNameMatches = patternMatcher(columnNamePattern)
    val databaseNames     = connection.getDatabaseProvider.databaseNames.filter(schemaMatches)
    val documents         = ArrayBuffer[Document]()
    val sampleSize        = schemaSampleSize
    // views are listed (JDBC lists view columns), system.* namespaces are not
    val targets = databaseNames.flatMap(
      dbName =>
        userCollections(dbName, tableNameMatches)
          .map(_.name)
          .map(
            table => (dbName, table)
          )
    )
    val analysed = analyseColumns(targets, sampleSize)
    databaseNames.map(
      dbName => {
        val filtered = targets.filter(_._1 == dbName).map(_._2)
        filtered.map(
          table => {
            val analysedFields = analysed((dbName, table))
            // the position is the position of the field in the table, the pattern only selects the rows
            val relevantColumns = analysedFields.zipWithIndex.filter {
              case (field, _) => columnNameMatches(field.name)
            }
            relevantColumns.foreach {
              case (schemaAnalysis, position) =>
                val fieldTypeName              = schemaAnalysis.fieldTypes.head.fieldType
                var decimalDigits: Option[Int] = None
                val fieldType                  = fieldTypeName match {
                  case "string"   => Types.LONGVARCHAR
                  case "null"     => Types.VARCHAR
                  case "objectId" => Types.VARCHAR
                  case "date"     => Types.TIMESTAMP
                  case "int"      =>
                    decimalDigits = Some(0)
                    Types.INTEGER
                  case "long" =>
                    decimalDigits = Some(0)
                    Types.BIGINT
                  case "decimal" =>
                    decimalDigits = Some(Int.MaxValue)
                    Types.DECIMAL
                  case "number" =>
                    decimalDigits = Some(Int.MaxValue)
                    Types.DOUBLE
                  case "double" =>
                    decimalDigits = Some(Int.MaxValue)
                    Types.DOUBLE
                  case "array"  => Types.ARRAY
                  case "bool"   => Types.BOOLEAN
                  case "object" => Types.JAVA_OBJECT
                  case _        =>
                    Types.VARCHAR
                }
                documents += ordered(
                  ListMap(
                    "TABLE_CAT"          -> CatalogName,
                    "TABLE_SCHEM"        -> dbName,
                    "TABLE_NAME"         -> table,
                    "COLUMN_NAME"        -> schemaAnalysis.name,
                    "DATA_TYPE"          -> fieldType,
                    "TYPE_NAME"          -> fieldTypeName,
                    "COLUMN_SIZE"        -> null,
                    "BUFFER_LENGTH"      -> null,
                    "DECIMAL_DIGITS"     -> decimalDigits.getOrElse(null),
                    "NUM_PREC_RADIX"     -> null,
                    "NULLABLE"           -> DatabaseMetaData.columnNullable, // how to check
                    "REMARKS"            -> null,
                    "COLUMN_DEF"         -> null,
                    "SQL_DATA_TYPE"      -> null,
                    "SQL_DATETIME_SUB"   -> null,
                    "CHAR_OCTET_LENGTH"  -> null,
                    "ORDINAL_POSITION"   -> (position + 1),
                    "IS_NULLABLE"        -> "YES",
                    "SCOPE_CATALOG"      -> null,
                    "SCOPE_SCHEMA"       -> null,
                    "SCOPE_TABLE"        -> null,
                    "SOURCE_DATA_TYPE"   -> null,
                    "IS_AUTOINCREMENT"   -> "NO",
                    "IS_GENERATEDCOLUMN" -> "NO",
                    // misspelled key of earlier versions, not a JDBC name, kept (after the JDBC columns) so that readers of the old label keep working
                    "SCOPE_CATLOG" -> null
                  )
                )
            }
          }
        )
      }
    )
    resultSetOf(documents.toList, MongoDatabaseMetaData.ColumnsColumns)
  }

  override def getColumnPrivileges(catalog: String, schema: String, table: String, columnNamePattern: String): ResultSet = emptyResultSet(
    MongoDatabaseMetaData.ColumnPrivilegesColumns
  )

  override def getTablePrivileges(catalog: String, schemaPattern: String, tableNamePattern: String): ResultSet = emptyResultSet(
    MongoDatabaseMetaData.TablePrivilegesColumns
  )

  override def getBestRowIdentifier(catalog: String, schema: String, table: String, scope: Int, nullable: Boolean): ResultSet = emptyResultSet(
    MongoDatabaseMetaData.BestRowColumns
  )

  override def getVersionColumns(catalog: String, schema: String, table: String): ResultSet = emptyResultSet(MongoDatabaseMetaData.BestRowColumns)

  // the collections of a database that match the table name, without the `system.*` namespaces
  private def userCollections(dbName: String, tableNameMatches: String => Boolean): List[CollectionInfo] =
    connection.getDatabaseProvider
      .collectionInfos(dbName)
      .filter(
        info => tableNameMatches(info.name) && !info.name.startsWith("system.")
      )

  // a missing `type` (servers before 3.4) is a collection
  private def collectionType(info: CollectionInfo): String = Option(info.collectionType).getOrElse("collection")

  // the TABLE_TYPE of getTables: a view is `VIEW`, collections and time-series collections are `TABLE`
  private def tableType(info: CollectionInfo): String = if (collectionType(info) == "view") "VIEW" else "TABLE"

  // the collection types whose indexes can be listed (a view has none, listIndexes fails on it)
  private val IndexedCollectionTypes = Set("collection", "timeseries")

  // MongoDB's primary key is `_id` (unique, named `_id_`); other unique indexes are listed by getIndexInfo.
  // Views and time-series collections have no `_id_` index, so only collections of type "collection" have a primary key.
  override def getPrimaryKeys(catalog: String, schema: String, table: String): ResultSet = sqlErrors {
    val schemaMatches    = nameMatcher(schema)
    val tableNameMatches = nameMatcher(table)
    val pkDocuments      = connection.getDatabaseProvider.databaseNames
      .filter(schemaMatches)
      .flatMap(
        dbName =>
          userCollections(dbName, tableNameMatches)
            .filter(
              info => collectionType(info) == "collection"
            )
            .map(_.name)
            .map(
              collName =>
                ordered(
                  ListMap[String, Any](
                    "TABLE_CAT"   -> CatalogName,
                    "TABLE_SCHEM" -> dbName,
                    "TABLE_NAME"  -> collName,
                    "COLUMN_NAME" -> "_id",
                    "KEY_SEQ"     -> 1,
                    "PK_NAME"     -> "_id_"
                  )
                )
            )
      )
    resultSetOf(pkDocuments, MongoDatabaseMetaData.PrimaryKeysColumns)
  }

  override def getImportedKeys(catalog: String, schema: String, table: String): ResultSet = emptyResultSet(MongoDatabaseMetaData.KeysColumns)

  override def getExportedKeys(catalog: String, schema: String, table: String): ResultSet = emptyResultSet(MongoDatabaseMetaData.KeysColumns)

  override def getCrossReference(
    parentCatalog: String,
    parentSchema: String,
    parentTable: String,
    foreignCatalog: String,
    foreignSchema: String,
    foreignTable: String
  ): ResultSet = emptyResultSet(MongoDatabaseMetaData.KeysColumns)

  override def getTypeInfo: ResultSet = {
    val objectIdValue = "OBJECT_ID"
    val documentValue = "DOCUMENT"
    val types         = List(
      ListMap[String, Any](
        "TYPE_NAME"          -> objectIdValue,
        "DATA_TYPE"          -> Types.VARCHAR,
        "PRECISION"          -> 800,
        "LITERAL_PREFIX"     -> "'",
        "LITERAL_SUFFIX"     -> "'",
        "CREATE_PARAMS"      -> null,
        "NULLABLE"           -> DatabaseMetaData.typeNullable,
        "CASE_SENSITIVE"     -> true,
        "SEARCHABLE"         -> DatabaseMetaData.typeSearchable,
        "UNSIGNED_ATTRIBUTE" -> false,
        "FIXED_PREC_SCALE"   -> false,
        "AUTO_INCREMENT"     -> false,
        "LOCAL_TYPE_NAME"    -> objectIdValue,
        "MINIMUM_SCALE"      -> 0,
        "MAXIMUM_SCALE"      -> 0,
        "SQL_DATA_TYPE"      -> null,
        "SQL_DATETIME_SUB"   -> null,
        "NUM_PREC_RADIX"     -> 10
      ),
      ListMap[String, Any](
        "TYPE_NAME"          -> "TIMESTAMP",
        "DATA_TYPE"          -> Types.TIMESTAMP,
        "PRECISION"          -> 23,
        "LITERAL_PREFIX"     -> "'",
        "LITERAL_SUFFIX"     -> "'",
        "CREATE_PARAMS"      -> null,
        "NULLABLE"           -> DatabaseMetaData.typeNullable,
        "CASE_SENSITIVE"     -> false,
        "SEARCHABLE"         -> DatabaseMetaData.typeSearchable,
        "UNSIGNED_ATTRIBUTE" -> false,
        "FIXED_PREC_SCALE"   -> false,
        "AUTO_INCREMENT"     -> false,
        "LOCAL_TYPE_NAME"    -> "TIMESTAMP",
        "MINIMUM_SCALE"      -> 0,
        "MAXIMUM_SCALE"      -> 3,
        "SQL_DATA_TYPE"      -> null,
        "SQL_DATETIME_SUB"   -> null,
        "NUM_PREC_RADIX"     -> 10
      ),
      ListMap[String, Any](
        "TYPE_NAME"          -> "DECIMAL",
        "DATA_TYPE"          -> Types.DECIMAL,
        "PRECISION"          -> 34,
        "LITERAL_PREFIX"     -> null,
        "LITERAL_SUFFIX"     -> null,
        "CREATE_PARAMS"      -> null,
        "NULLABLE"           -> DatabaseMetaData.typeNullable,
        "CASE_SENSITIVE"     -> false,
        "SEARCHABLE"         -> DatabaseMetaData.typePredBasic,
        "UNSIGNED_ATTRIBUTE" -> false,
        "FIXED_PREC_SCALE"   -> false,
        "AUTO_INCREMENT"     -> false,
        "LOCAL_TYPE_NAME"    -> "DECIMAL",
        "MINIMUM_SCALE"      -> 0,
        "MAXIMUM_SCALE"      -> 6176,
        "SQL_DATA_TYPE"      -> null,
        "SQL_DATETIME_SUB"   -> null,
        "NUM_PREC_RADIX"     -> 10
      ),
      ListMap[String, Any](
        "TYPE_NAME"          -> documentValue,
        "DATA_TYPE"          -> Types.CLOB,
        "PRECISION"          -> 16777216,
        "LITERAL_PREFIX"     -> "'",
        "LITERAL_SUFFIX"     -> "'",
        "CREATE_PARAMS"      -> null,
        "NULLABLE"           -> DatabaseMetaData.typeNullable,
        "CASE_SENSITIVE"     -> true,
        "SEARCHABLE"         -> DatabaseMetaData.typeSearchable,
        "UNSIGNED_ATTRIBUTE" -> false,
        "FIXED_PREC_SCALE"   -> false,
        "AUTO_INCREMENT"     -> false,
        "LOCAL_TYPE_NAME"    -> documentValue,
        "MINIMUM_SCALE"      -> 0,
        "MAXIMUM_SCALE"      -> 0,
        "SQL_DATA_TYPE"      -> null,
        "SQL_DATETIME_SUB"   -> null,
        "NUM_PREC_RADIX"     -> 10
      )
    )
    new MongoDbResultSet(
      null,
      types.map(
        i => ordered(i)
      ),
      10
    )
  }

  override def getIndexInfo(catalog: String, schema: String, table: String, unique: Boolean, approximate: Boolean): ResultSet = sqlErrors {
    val schemaMatches    = nameMatcher(schema)
    val tableNameMatches = nameMatcher(table)
    val databaseNames    = connection.getDatabaseProvider.databaseNames.filter(schemaMatches)
    val documents        = databaseNames.flatMap(
      dbName =>
        // views have no indexes (listIndexes fails on them), only collections and time-series collections are read
        userCollections(dbName, tableNameMatches)
          .filter(
            info => IndexedCollectionTypes.contains(collectionType(info))
          )
          .map(_.name)
          .flatMap(
            collName => {
              val dao     = connection.getDatabaseProvider.dao(s"$dbName$CollectionSeparator$collName")
              val indexes = readIndexes(MongoIndex.readIndexDocuments(dao.collection.listIndexes[Document]())).filter {
                case (index, _) => !unique || index.unique
              }
              val rows = indexes.flatMap {
                case (index, document) =>
                  val hashed = index.keys.values.exists(_ == "hashed")
                  // the filter as the server returned it, so its JSON keeps the key order
                  val filter = document.get("partialFilterExpression").map(indexFilterCondition).orNull
                  index.fields.zipWithIndex.map {
                    case (field, i) =>
                      // per key field: text fields (stored as `_fts`), hashed and geospatial fields have no direction
                      val ascDesc =
                        index.keys.get(field) match {
                          case Some(direction: Number) if direction.doubleValue() > 0 => "A"
                          case Some(direction: Number) if direction.doubleValue() < 0 => "D"
                          case _                                                      => null
                        }
                      val indexType = if (hashed) DatabaseMetaData.tableIndexHashed.toInt else DatabaseMetaData.tableIndexOther.toInt
                      (
                        (!index.unique, indexType, index.name, i + 1),
                        ListMap[String, Any](
                          "TABLE_CAT"        -> CatalogName,
                          "TABLE_SCHEM"      -> dbName,
                          "TABLE_NAME"       -> collName,
                          "NON_UNIQUE"       -> !index.unique,
                          "INDEX_QUALIFIER"  -> CatalogName,
                          "INDEX_NAME"       -> index.name,
                          "TYPE"             -> indexType,
                          "ORDINAL_POSITION" -> (i + 1),
                          "COLUMN_NAME"      -> field,
                          "ASC_OR_DESC"      -> ascDesc,
                          "CARDINALITY"      -> 0L,
                          "PAGES"            -> 0L,
                          "FILTER_CONDITION" -> filter
                        )
                      )
                  }
              }
              // the implicit Ordering of the tuple sorts NON_UNIQUE, TYPE, INDEX_NAME, ORDINAL_POSITION in this order
              rows
                .sortBy(_._1)
                .map(
                  row => ordered(row._2)
                )
            }
          )
    )
    resultSetOf(documents, MongoDatabaseMetaData.IndexInfoColumns)
  }

  private def indexFilterCondition(expression: org.bson.BsonValue): String = expression match {
    case document: org.bson.BsonDocument => document.toJson
    case other                           => other.toString
  }

  override def supportsResultSetType(`type`: Int): Boolean = {
    `type` == ResultSet.TYPE_FORWARD_ONLY
  }

  override def supportsResultSetConcurrency(`type`: Int, concurrency: Int): Boolean =
    `type` == ResultSet.TYPE_FORWARD_ONLY && (concurrency == ResultSet.CONCUR_READ_ONLY || concurrency == ResultSet.CONCUR_UPDATABLE)

  override def ownUpdatesAreVisible(`type`: Int): Boolean = `type` == ResultSet.TYPE_FORWARD_ONLY

  override def ownDeletesAreVisible(`type`: Int): Boolean = false

  override def ownInsertsAreVisible(`type`: Int): Boolean = false

  override def othersUpdatesAreVisible(`type`: Int): Boolean = false

  override def othersDeletesAreVisible(`type`: Int): Boolean = false

  override def othersInsertsAreVisible(`type`: Int): Boolean = false

  override def updatesAreDetected(`type`: Int): Boolean = false

  override def deletesAreDetected(`type`: Int): Boolean = false

  override def insertsAreDetected(`type`: Int): Boolean = false

  override def supportsBatchUpdates(): Boolean = true

  override def getUDTs(catalog: String, schemaPattern: String, typeNamePattern: String, types: Array[Int]): ResultSet = emptyResultSet(
    MongoDatabaseMetaData.UdtsColumns
  )

  override def getConnection: Connection = connection

  override def supportsSavepoints(): Boolean = false

  override def supportsNamedParameters(): Boolean = false

  override def supportsMultipleOpenResults(): Boolean = false

  override def supportsGetGeneratedKeys(): Boolean = false

  override def getSuperTypes(catalog: String, schemaPattern: String, typeNamePattern: String): ResultSet = emptyResultSet(
    MongoDatabaseMetaData.SuperTypesColumns
  )

  override def getSuperTables(catalog: String, schemaPattern: String, tableNamePattern: String): ResultSet = emptyResultSet(
    MongoDatabaseMetaData.SuperTablesColumns
  )

  override def getAttributes(catalog: String, schemaPattern: String, typeNamePattern: String, attributeNamePattern: String): ResultSet = emptyResultSet(
    MongoDatabaseMetaData.AttributesColumns
  )

  override def supportsResultSetHoldability(holdability: Int): Boolean = holdability == ResultSet.HOLD_CURSORS_OVER_COMMIT

  override def getResultSetHoldability: Int = ResultSet.HOLD_CURSORS_OVER_COMMIT

  /** The major version of the MongoDB server (buildInfo), not the version of this driver (see getDriverMajorVersion). */
  override def getDatabaseMajorVersion: Int = serverVersionPart(0)

  /** The minor version of the MongoDB server (buildInfo), not the version of this driver (see getDriverMinorVersion). */
  override def getDatabaseMinorVersion: Int = serverVersionPart(1)

  override def getJDBCMajorVersion: Int = jdbcSemVer.getMajor

  override def getJDBCMinorVersion: Int = jdbcSemVer.getMinor

  override def getSQLStateType: Int = DatabaseMetaData.sqlStateXOpen

  override def locatorsUpdateCopy(): Boolean = false

  override def supportsStatementPooling(): Boolean = false

  override def getRowIdLifetime: RowIdLifetime = RowIdLifetime.ROWID_UNSUPPORTED

  override def getSchemas(catalog: String, schemaPattern: String): ResultSet = sqlErrors {
    val documents = connection.getDatabaseProvider.databaseNames
      .filter(patternMatcher(schemaPattern))
      .map(
        dbName => Document("TABLE_SCHEM" -> dbName, "TABLE_CATALOG" -> CatalogName)
      )
    resultSetOf(documents, List("TABLE_SCHEM", "TABLE_CATALOG"))
  }

  override def supportsStoredFunctionsUsingCallSyntax(): Boolean = false

  override def autoCommitFailureClosesAllResultSets(): Boolean = false

  override def getClientInfoProperties: ResultSet = emptyResultSet(MongoDatabaseMetaData.ClientInfoColumns)

  override def getFunctions(catalog: String, schemaPattern: String, functionNamePattern: String): ResultSet = emptyResultSet(
    MongoDatabaseMetaData.FunctionsColumns
  )

  override def getFunctionColumns(catalog: String, schemaPattern: String, functionNamePattern: String, columnNamePattern: String): ResultSet = emptyResultSet(
    MongoDatabaseMetaData.FunctionColumnsColumns
  )

  override def getPseudoColumns(catalog: String, schemaPattern: String, tableNamePattern: String, columnNamePattern: String): ResultSet = emptyResultSet(
    MongoDatabaseMetaData.PseudoColumnsColumns
  )

  override def generatedKeyAlwaysReturned(): Boolean = false

  override def unwrap[T](iface: Class[T]): T = {
    if (iface != null && iface.isInstance(this)) iface.cast(this) else throw new java.sql.SQLException("not a wrapper for " + iface)
  }

  override def isWrapperFor(iface: Class[?]): Boolean = iface != null && iface.isInstance(this)
}

object MongoDatabaseMetaData {

  /** Number of collections that `getColumns` analyses at the same time. */
  private[jdbc] val MaxParallelAnalysis = 4

  private val SchemaSampleConfigPath  = "dev.mongocamp.mongodb.jdbc"
  private val SchemaSampleDefaultSize = 1000

  private object SchemaSampleConfig extends ConfigHelper

  private def configuredSchemaSampleSize: Option[Int] =
    sampleSizeFrom(SchemaSampleConfig.intConfig(SchemaSampleConfigPath, "schemaSampleSize", SchemaSampleDefaultSize))

  // zero or a negative value analyses every document, an invalid value (not a number) falls back to the default
  private[jdbc] def sampleSizeFrom(raw: => Int): Option[Int] = {
    val size =
      try raw
      catch {
        case _: com.typesafe.config.ConfigException => SchemaSampleDefaultSize
      }
    if (size > 0) Some(size) else None
  }

  // the columns of the result sets in the order of the JDBC javadoc, reported also by result sets without rows
  private val TablesColumns = List(
    "TABLE_CAT",
    "TABLE_SCHEM",
    "TABLE_NAME",
    "TABLE_TYPE",
    "REMARKS",
    "TYPE_CAT",
    "TYPE_SCHEM",
    "TYPE_NAME",
    "SELF_REFERENCING_COL_NAME",
    "REF_GENERATION"
  )
  private val ColumnsColumns = List(
    "TABLE_CAT",
    "TABLE_SCHEM",
    "TABLE_NAME",
    "COLUMN_NAME",
    "DATA_TYPE",
    "TYPE_NAME",
    "COLUMN_SIZE",
    "BUFFER_LENGTH",
    "DECIMAL_DIGITS",
    "NUM_PREC_RADIX",
    "NULLABLE",
    "REMARKS",
    "COLUMN_DEF",
    "SQL_DATA_TYPE",
    "SQL_DATETIME_SUB",
    "CHAR_OCTET_LENGTH",
    "ORDINAL_POSITION",
    "IS_NULLABLE",
    "SCOPE_CATALOG",
    "SCOPE_SCHEMA",
    "SCOPE_TABLE",
    "SOURCE_DATA_TYPE",
    "IS_AUTOINCREMENT",
    "IS_GENERATEDCOLUMN",
    "SCOPE_CATLOG"
  )
  private val PrimaryKeysColumns = List("TABLE_CAT", "TABLE_SCHEM", "TABLE_NAME", "COLUMN_NAME", "KEY_SEQ", "PK_NAME")
  private val IndexInfoColumns   = List(
    "TABLE_CAT",
    "TABLE_SCHEM",
    "TABLE_NAME",
    "NON_UNIQUE",
    "INDEX_QUALIFIER",
    "INDEX_NAME",
    "TYPE",
    "ORDINAL_POSITION",
    "COLUMN_NAME",
    "ASC_OR_DESC",
    "CARDINALITY",
    "PAGES",
    "FILTER_CONDITION"
  )
  private val ProceduresColumns =
    List("PROCEDURE_CAT", "PROCEDURE_SCHEM", "PROCEDURE_NAME", "reserved1", "reserved2", "reserved3", "REMARKS", "PROCEDURE_TYPE", "SPECIFIC_NAME")
  private val ProcedureColumnsColumns = List(
    "PROCEDURE_CAT",
    "PROCEDURE_SCHEM",
    "PROCEDURE_NAME",
    "COLUMN_NAME",
    "COLUMN_TYPE",
    "DATA_TYPE",
    "TYPE_NAME",
    "PRECISION",
    "LENGTH",
    "SCALE",
    "RADIX",
    "NULLABLE",
    "REMARKS",
    "COLUMN_DEF",
    "SQL_DATA_TYPE",
    "SQL_DATETIME_SUB",
    "CHAR_OCTET_LENGTH",
    "ORDINAL_POSITION",
    "IS_NULLABLE",
    "SPECIFIC_NAME"
  )
  private val UdtsColumns        = List("TYPE_CAT", "TYPE_SCHEM", "TYPE_NAME", "CLASS_NAME", "DATA_TYPE", "REMARKS", "BASE_TYPE")
  private val SuperTypesColumns  = List("TYPE_CAT", "TYPE_SCHEM", "TYPE_NAME", "SUPERTYPE_CAT", "SUPERTYPE_SCHEM", "SUPERTYPE_NAME")
  private val SuperTablesColumns = List("TABLE_CAT", "TABLE_SCHEM", "TABLE_NAME", "SUPERTABLE_NAME")
  private val AttributesColumns  = List(
    "TYPE_CAT",
    "TYPE_SCHEM",
    "TYPE_NAME",
    "ATTR_NAME",
    "DATA_TYPE",
    "ATTR_TYPE_NAME",
    "ATTR_SIZE",
    "DECIMAL_DIGITS",
    "NUM_PREC_RADIX",
    "NULLABLE",
    "REMARKS",
    "ATTR_DEF",
    "SQL_DATA_TYPE",
    "SQL_DATETIME_SUB",
    "CHAR_OCTET_LENGTH",
    "ORDINAL_POSITION",
    "IS_NULLABLE",
    "SCOPE_CATALOG",
    "SCOPE_SCHEMA",
    "SCOPE_TABLE",
    "SOURCE_DATA_TYPE"
  )
  private val ColumnPrivilegesColumns = List("TABLE_CAT", "TABLE_SCHEM", "TABLE_NAME", "COLUMN_NAME", "GRANTOR", "GRANTEE", "PRIVILEGE", "IS_GRANTABLE")
  private val TablePrivilegesColumns  = List("TABLE_CAT", "TABLE_SCHEM", "TABLE_NAME", "GRANTOR", "GRANTEE", "PRIVILEGE", "IS_GRANTABLE")
  private val BestRowColumns = List("SCOPE", "COLUMN_NAME", "DATA_TYPE", "TYPE_NAME", "COLUMN_SIZE", "BUFFER_LENGTH", "DECIMAL_DIGITS", "PSEUDO_COLUMN")
  private val KeysColumns    = List(
    "PKTABLE_CAT",
    "PKTABLE_SCHEM",
    "PKTABLE_NAME",
    "PKCOLUMN_NAME",
    "FKTABLE_CAT",
    "FKTABLE_SCHEM",
    "FKTABLE_NAME",
    "FKCOLUMN_NAME",
    "KEY_SEQ",
    "UPDATE_RULE",
    "DELETE_RULE",
    "FK_NAME",
    "PK_NAME",
    "DEFERRABILITY"
  )
  private val FunctionsColumns       = List("FUNCTION_CAT", "FUNCTION_SCHEM", "FUNCTION_NAME", "REMARKS", "FUNCTION_TYPE", "SPECIFIC_NAME")
  private val FunctionColumnsColumns = List(
    "FUNCTION_CAT",
    "FUNCTION_SCHEM",
    "FUNCTION_NAME",
    "COLUMN_NAME",
    "COLUMN_TYPE",
    "DATA_TYPE",
    "TYPE_NAME",
    "PRECISION",
    "LENGTH",
    "SCALE",
    "RADIX",
    "NULLABLE",
    "REMARKS",
    "CHAR_OCTET_LENGTH",
    "ORDINAL_POSITION",
    "IS_NULLABLE",
    "SPECIFIC_NAME"
  )
  private val PseudoColumnsColumns = List(
    "TABLE_CAT",
    "TABLE_SCHEM",
    "TABLE_NAME",
    "COLUMN_NAME",
    "DATA_TYPE",
    "COLUMN_SIZE",
    "DECIMAL_DIGITS",
    "NUM_PREC_RADIX",
    "COLUMN_USAGE",
    "REMARKS",
    "CHAR_OCTET_LENGTH",
    "IS_NULLABLE"
  )
  private val ClientInfoColumns = List("NAME", "MAX_LEN", "DEFAULT_VALUE", "DESCRIPTION")

  private val CredentialOptions = Set("authmechanismproperties")

  private def isCredentialOption(option: String): Boolean = {
    val key = option.takeWhile(_ != '=').toLowerCase(java.util.Locale.ROOT)
    CredentialOptions.contains(key) || key.contains("password") || key.contains("secret") || key.contains("token")
  }

  /** A unix domain socket host (`/tmp/mongodb-27017.sock`) is written percent encoded in a connection string. */
  private def encodeHost(host: String): String = {
    if (host.contains("/")) URLEncoder.encode(host, StandardCharsets.UTF_8) else host
  }

  /** Percent encodes the characters that would end or change the database part of a connection string. */
  private def encodePathPart(part: String): String = {
    val out = new StringBuilder
    part.foreach {
      case c @ ('/' | '?' | '#' | '%' | '+' | ' ') => out.append("%%%02X".format(c.toInt))
      case c                                       => out.append(c)
    }
    out.toString()
  }

  private object NoDnsClient extends DnsClient {
    override def getResourceRecordData(name: String, recordType: String): java.util.List[String] = java.util.Collections.emptyList[String]()
  }

  /** Rebuilds the connection URL from the parsed [[com.mongodb.ConnectionString]] (scheme, hosts, database) and the query options without credential bearing
    * options (`authMechanismProperties`, `*password*`, ...). User name and password are never copied, so they cannot appear. The URL is parsed with a no-op DNS
    * client, so getURL never performs a DNS lookup. If the URL cannot be parsed only the scheme is returned.
    */
  private[jdbc] def withoutCredentials(url: String): String = {
    val scheme = if (url != null && url.startsWith("mongodb+srv://")) "mongodb+srv://" else "mongodb://"
    Try(new ConnectionString(url, NoDnsClient)).toOption match {
      case None         => scheme
      case Some(parsed) =>
        val database = Option(parsed.getDatabase)
          .map(
            db => "/" + encodePathPart(db) + Option(parsed.getCollection).map("." + encodePathPart(_)).getOrElse("")
          )
          .getOrElse("")
        val queryStart = url.indexOf('?')
        val options = if (queryStart < 0) Array.empty[String] else url.substring(queryStart + 1).split("[&;]").filter(_.nonEmpty).filterNot(isCredentialOption)
        val query   = if (options.isEmpty) "" else options.mkString("?", "&", "")
        (if (parsed.isSrvProtocol) "mongodb+srv://" else "mongodb://") + parsed.getHosts.asScala.map(encodeHost).mkString(",") + database + query
    }
  }
}
