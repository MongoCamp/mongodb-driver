package dev.mongocamp.driver.mongodb.jdbc

import com.mongodb.ConnectionString
import com.mongodb.spi.dns.DnsClient
import com.vdurmont.semver4j.Semver
import dev.mongocamp.driver.mongodb.database.DatabaseProvider.CollectionSeparator
import dev.mongocamp.driver.mongodb.database.MongoIndex
import dev.mongocamp.driver.mongodb.bson.BsonConverter
import dev.mongocamp.driver.mongodb.jdbc.resultSet.MongoDbResultSet
import dev.mongocamp.driver.mongodb.schema.SchemaExplorer
import dev.mongocamp.driver.mongodb.sql.MongoSqlQueryHolder
import dev.mongocamp.driver.mongodb.BuildInfo
import dev.mongocamp.driver.mongodb.GenericObservable
import java.net.URLEncoder
import java.nio.charset.StandardCharsets
import java.sql.Connection
import java.sql.DatabaseMetaData
import java.sql.ResultSet
import java.sql.SQLException
import java.sql.RowIdLifetime
import java.sql.Types
import java.util.regex.Pattern
import org.mongodb.scala.bson.collection.immutable.Document
import org.mongodb.scala.bson.BsonNull
import org.mongodb.scala.bson.BsonString
import org.mongodb.scala.documentToUntypedDocument
import scala.collection.immutable.ListMap
import scala.collection.mutable.ArrayBuffer
import scala.jdk.CollectionConverters._
import scala.util.Try

class MongoDatabaseMetaData(connection: MongoJdbcConnection) extends DatabaseMetaData {
  private lazy val semVer          = new Semver(BuildInfo.version)
  private lazy val jdbcSemVer      = new Semver("4.2.0")
  private lazy val DatabaseNameKey = "mongodb"

  // the columns of the metadata result sets are in the order of the JDBC specification, a plain Map would list them in hash order
  private def ordered(entries: ListMap[String, Any]): Document = {
    val bson = new org.bson.BsonDocument()
    entries.foreach { case (key, value) => bson.put(key, BsonConverter.toBson(value)) }
    Document(bson)
  }

  private[jdbc] def readIndexes(read: => List[MongoIndex]): List[MongoIndex] =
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

  /**
    * Matcher for a JDBC search pattern: `%` is any sequence, `_` any single character, the escape character (see `getSearchStringEscape`) makes them literal and
    * everything else, including regex metacharacters, is literal. `null` and the empty string match everything; the whole name must match.
    */
  private def patternMatcher(pattern: String): String => Boolean = {
    if (pattern == null || pattern.isEmpty) {
      _ => true
    }
    else {
      val regex = Pattern.compile(MongoSqlQueryHolder.likeToRegex(pattern, Some(getSearchStringEscape.charAt(0)), lenientEscape = true), Pattern.DOTALL)
      name => regex.matcher(name).matches()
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

  override def isReadOnly: Boolean = false

  override def nullsAreSortedHigh(): Boolean = false

  override def nullsAreSortedLow(): Boolean = false

  override def nullsAreSortedAtStart(): Boolean = false

  override def nullsAreSortedAtEnd(): Boolean = false

  override def getDatabaseProductName: String = DatabaseNameKey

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

  override def supportsMixedCaseIdentifiers(): Boolean = false

  override def storesUpperCaseIdentifiers(): Boolean = false

  override def storesLowerCaseIdentifiers(): Boolean = false

  override def storesMixedCaseIdentifiers(): Boolean = false

  override def supportsMixedCaseQuotedIdentifiers(): Boolean = false

  override def storesUpperCaseQuotedIdentifiers(): Boolean = false

  override def storesLowerCaseQuotedIdentifiers(): Boolean = false

  override def storesMixedCaseQuotedIdentifiers(): Boolean = false

  override def getIdentifierQuoteString: String = null

  override def getSQLKeywords: String = ""

  override def getNumericFunctions: String = null

  override def getStringFunctions: String = null

  override def getSystemFunctions: String = null

  override def getTimeDateFunctions: String = "date"

  override def getSearchStringEscape: String = "\\"

  override def getExtraNameCharacters: String = null

  override def supportsAlterTableWithAddColumn(): Boolean = false

  override def supportsAlterTableWithDropColumn(): Boolean = false

  override def supportsColumnAliasing(): Boolean = true

  override def nullPlusNonNullIsNull(): Boolean = false

  override def supportsConvert(): Boolean = false

  override def supportsConvert(fromType: Int, toType: Int): Boolean = false

  override def supportsTableCorrelationNames(): Boolean = false

  override def supportsDifferentTableCorrelationNames(): Boolean = false

  override def supportsExpressionsInOrderBy(): Boolean = false

  override def supportsOrderByUnrelated(): Boolean = true

  override def supportsGroupBy(): Boolean = true

  override def supportsGroupByUnrelated(): Boolean = true

  override def supportsGroupByBeyondSelect(): Boolean = true

  override def supportsLikeEscapeClause(): Boolean = true

  override def supportsMultipleResultSets(): Boolean = true

  override def supportsMultipleTransactions(): Boolean = false

  override def supportsNonNullableColumns(): Boolean = true

  override def supportsMinimumSQLGrammar(): Boolean = false

  override def supportsCoreSQLGrammar(): Boolean = false

  override def supportsExtendedSQLGrammar(): Boolean = false

  override def supportsANSI92EntryLevelSQL(): Boolean = false

  override def supportsANSI92IntermediateSQL(): Boolean = false

  override def supportsANSI92FullSQL(): Boolean = false

  override def supportsIntegrityEnhancementFacility(): Boolean = false

  override def supportsOuterJoins(): Boolean = false

  override def supportsFullOuterJoins(): Boolean = false

  override def supportsLimitedOuterJoins(): Boolean = false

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

  override def supportsUnion(): Boolean = true

  override def supportsUnionAll(): Boolean = true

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

  override def getProcedures(catalog: String, schemaPattern: String, procedureNamePattern: String): ResultSet = { new MongoDbResultSet(null, List.empty, 10) }

  override def getProcedureColumns(catalog: String, schemaPattern: String, procedureNamePattern: String, columnNamePattern: String): ResultSet = {
    new MongoDbResultSet(null, List.empty, 10)
  }

  override def getTables(catalog: String, schemaPattern: String, tableNamePattern: String, types: Array[String]): ResultSet = sqlErrors {
    val schemaMatches    = patternMatcher(schemaPattern)
    val tableNameMatches = patternMatcher(tableNamePattern)
    val documents: List[Document] = connection.getDatabaseProvider.databaseNames
      .filter(
        schemaMatches
      )
      .flatMap(
        dbName => {
          val collDocuments: List[Document] = connection.getDatabaseProvider
            .collectionNames(dbName)
            .filter(
              tableNameMatches
            )
            .map(
              collName => {
                Document(
                  "TABLE_CAT"                 -> BsonString(DatabaseNameKey),
                  "TABLE_SCHEM"               -> BsonString(dbName),
                  "TABLE_NAME"                -> BsonString(collName),
                  "TABLE_TYPE"                -> BsonString("TABLE"),
                  "REMARKS"                   -> BsonString("COLLECTION"),
                  "TYPE_CAT"                  -> BsonString(DatabaseNameKey),
                  "TYPE_SCHEM"                -> BsonString(dbName),
                  "TYPE_NAME"                 -> BsonString("COLLECTION"),
                  "SELF_REFERENCING_COL_NAME" -> BsonNull(),
                  "REF_GENERATION"            -> BsonNull()
                )
              }
            )
          collDocuments
        }
      )
    new MongoDbResultSet(null, documents, 10)
  }

  override def getSchemas: ResultSet = getSchemas("", null)

  override def getCatalogs: ResultSet = {
    val documents = List(Document("TABLE_CAT" -> DatabaseNameKey))
    new MongoDbResultSet(null, documents, 10)
  }

  override def getTableTypes: ResultSet = {
    val documents = List(Document("TABLE_TYPE" -> "COLLECTION"))
    new MongoDbResultSet(null, documents, 10)
  }

  override def getColumns(catalog: String, schemaPattern: String, tableNamePattern: String, columnNamePattern: String): ResultSet = sqlErrors {
    val schemaMatches     = patternMatcher(schemaPattern)
    val tableNameMatches  = patternMatcher(tableNamePattern)
    val columnNameMatches = patternMatcher(columnNamePattern)
    val databaseNames     = connection.getDatabaseProvider.databaseNames.filter(schemaMatches)
    val documents      = ArrayBuffer[Document]()
    val schemaExplorer = new SchemaExplorer()
    var i              = 0
    databaseNames.map(
      dbName => {
        val allCollections = connection.getDatabaseProvider.collectionNames(dbName)
        val filtered = allCollections.filter(
          tableNameMatches
        )
        filtered.map(
          table => {
            val dao            = connection.getDatabaseProvider.dao(s"$dbName$CollectionSeparator$table")
            val schemaAnalysis = schemaExplorer.analyzeSchema(dao)
            val relevantColumns = schemaAnalysis.fields.filter(
              field => columnNameMatches(field.name)
            )
            relevantColumns.foreach(
              schemaAnalysis => {
                val fieldTypeName              = schemaAnalysis.fieldTypes.head.fieldType
                var decimalDigits: Option[Int] = None
                val fieldType = fieldTypeName match {
                  case "string"   => Types.LONGVARCHAR
                  case "null"     => Types.VARCHAR
                  case "objectId" => Types.VARCHAR
                  case "date"     => Types.DATE
                  case "int" =>
                    decimalDigits = Some(0)
                    Types.INTEGER
                  case "long" =>
                    decimalDigits = Some(0)
                    Types.BIGINT
                  case "number" =>
                    decimalDigits = Some(Int.MaxValue)
                    Types.DOUBLE
                  case "double" =>
                    decimalDigits = Some(Int.MaxValue)
                    Types.DOUBLE
                  case "array"  => Types.ARRAY
                  case "bool"   => Types.BOOLEAN
                  case "object" => Types.JAVA_OBJECT
                  case _ =>
                    Types.VARCHAR
                }
                documents += ordered(
                  ListMap(
                    "TABLE_CAT"         -> DatabaseNameKey,
                    "TABLE_SCHEM"       -> dbName,
                    "TABLE_NAME"        -> table,
                    "COLUMN_NAME"       -> schemaAnalysis.name,
                    "DATA_TYPE"         -> fieldType,
                    "TYPE_NAME"         -> fieldTypeName,
                    "COLUMN_SIZE"       -> null,
                    "BUFFER_LENGTH"     -> null,
                    "DECIMAL_DIGITS"    -> decimalDigits.getOrElse(null),
                    "NUM_PREC_RADIX"    -> null,
                    "NULLABLE"          -> DatabaseMetaData.columnNullable, // how to check
                    "REMARKS"           -> null,
                    "COLUMN_DEF"        -> null,
                    "SQL_DATA_TYPE"     -> null,
                    "SQL_DATETIME_SUB"  -> null,
                    "CHAR_OCTET_LENGTH" -> null,
                    "ORDINAL_POSITION"  -> (i + 1),
                    "IS_NULLABLE"       -> "YES",
                    "SCOPE_CATALOG"      -> null,
                    "SCOPE_SCHEMA"       -> null,
                    "SCOPE_TABLE"        -> null,
                    "SOURCE_DATA_TYPE"   -> null,
                    "IS_AUTOINCREMENT"   -> "NO",
                    "IS_GENERATEDCOLUMN" -> "NO",
                    // misspelled key of earlier versions, not a JDBC name, kept (after the JDBC columns) so that readers of the old label keep working
                    "SCOPE_CATLOG"       -> null
                  )
                )
                i = i + 1
              }
            )
          }
        )
      }
    )
    new MongoDbResultSet(null, documents.toList, 10)
  }

  override def getColumnPrivileges(catalog: String, schema: String, table: String, columnNamePattern: String): ResultSet = {
    null
  }

  override def getTablePrivileges(catalog: String, schemaPattern: String, tableNamePattern: String): ResultSet = {
    null
  }

  override def getBestRowIdentifier(catalog: String, schema: String, table: String, scope: Int, nullable: Boolean): ResultSet = {
    null
  }

  override def getVersionColumns(catalog: String, schema: String, table: String): ResultSet = {
    null
  }

  override def getPrimaryKeys(catalog: String, schema: String, table: String): ResultSet = sqlErrors {
    val schemaMatches    = nameMatcher(schema)
    val tableNameMatches = nameMatcher(table)
    val pkDocuments = connection.getDatabaseProvider.databaseNames
      .filter(schemaMatches)
      .flatMap(
        dbName =>
          connection.getDatabaseProvider
            .collectionNames(dbName)
            .filter(tableNameMatches)
            .flatMap(
              collName => {
                val dao           = connection.getDatabaseProvider.dao(s"$dbName$CollectionSeparator$collName")
                val uniqueIndices = readIndexes(dao.indexList()).filter(_.unique)
                uniqueIndices.map(
                  i =>
                    ListMap[String, Any](
                      "TABLE_CAT"   -> DatabaseNameKey,
                      "TABLE_SCHEM" -> dbName,
                      "TABLE_NAME"  -> collName,
                      "COLUMN_NAME" -> i.fields.head,
                      "KEY_SEQ"     -> 1,
                      "PK_NAME"     -> i.name
                    )
                )
              }
            )
      )
    new MongoDbResultSet(
      null,
      pkDocuments.map(
        i => ordered(i)
      ),
      10
    )

  }

  override def getImportedKeys(catalog: String, schema: String, table: String): ResultSet = {
    null
  }

  override def getExportedKeys(catalog: String, schema: String, table: String): ResultSet = {
    null
  }

  override def getCrossReference(
    parentCatalog: String,
    parentSchema: String,
    parentTable: String,
    foreignCatalog: String,
    foreignSchema: String,
    foreignTable: String
  ): ResultSet = {
    null
  }

  override def getTypeInfo: ResultSet = {
    val objectIdValue = "OBJECT_ID"
    val documentValue = "DOCUMENT"
    val types = List(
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
    val documents = ArrayBuffer[Document]()
    databaseNames.map(
      dbName => {
        val allCollections = connection.getDatabaseProvider.collectionNames(dbName)
        allCollections
          .filter(tableNameMatches)
          .map(
            table => {
              val dao = connection.getDatabaseProvider.dao(s"$dbName$CollectionSeparator$table")
              readIndexes(dao.indexList())
                .map(
                  index => {
                    val fields = index.fields
                    fields.zipWithIndex.foreach {
                      case (field, i) =>
                        documents += ordered(
                          ListMap(
                            "TABLE_CAT"        -> DatabaseNameKey,
                            "TABLE_SCHEM"      -> dbName,
                            "TABLE_NAME"       -> table,
                            "NON_UNIQUE"       -> !index.unique,
                            "INDEX_QUALIFIER"  -> dbName,
                            "INDEX_NAME"       -> index.name,
                            "TYPE"             -> DatabaseMetaData.tableIndexOther.toInt,
                            "ORDINAL_POSITION" -> (i + 1),
                            "COLUMN_NAME"      -> field,
                            "ASC_OR_DESC"      -> "A",
                            "CARDINALITY"      -> 0L,
                            "PAGES"            -> 0L,
                            "FILTER_CONDITION" -> ""
                          )
                        )
                    }
                  }
                )
            }
          )
      }
    )
    new MongoDbResultSet(null, documents.toList, 10)
  }

  override def supportsResultSetType(`type`: Int): Boolean = {
    `type` == ResultSet.TYPE_FORWARD_ONLY
  }

  override def supportsResultSetConcurrency(`type`: Int, concurrency: Int): Boolean = false

  override def ownUpdatesAreVisible(`type`: Int): Boolean = false

  override def ownDeletesAreVisible(`type`: Int): Boolean = false

  override def ownInsertsAreVisible(`type`: Int): Boolean = false

  override def othersUpdatesAreVisible(`type`: Int): Boolean = false

  override def othersDeletesAreVisible(`type`: Int): Boolean = false

  override def othersInsertsAreVisible(`type`: Int): Boolean = false

  override def updatesAreDetected(`type`: Int): Boolean = false

  override def deletesAreDetected(`type`: Int): Boolean = false

  override def insertsAreDetected(`type`: Int): Boolean = false

  override def supportsBatchUpdates(): Boolean = false

  override def getUDTs(catalog: String, schemaPattern: String, typeNamePattern: String, types: Array[Int]): ResultSet = {
    new MongoDbResultSet(null, List.empty, 10)
  }

  override def getConnection: Connection = connection

  override def supportsSavepoints(): Boolean = false

  override def supportsNamedParameters(): Boolean = false

  override def supportsMultipleOpenResults(): Boolean = false

  override def supportsGetGeneratedKeys(): Boolean = false

  override def getSuperTypes(catalog: String, schemaPattern: String, typeNamePattern: String): ResultSet = { new MongoDbResultSet(null, List.empty, 10) }

  override def getSuperTables(catalog: String, schemaPattern: String, tableNamePattern: String): ResultSet = { new MongoDbResultSet(null, List.empty, 10) }

  override def getAttributes(catalog: String, schemaPattern: String, typeNamePattern: String, attributeNamePattern: String): ResultSet = {
    new MongoDbResultSet(null, List.empty, 10)
  }

  override def supportsResultSetHoldability(holdability: Int): Boolean = false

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

  override def getRowIdLifetime: RowIdLifetime = null

  override def getSchemas(catalog: String, schemaPattern: String): ResultSet = sqlErrors {
    val documents = connection.getDatabaseProvider.databaseNames
      .filter(patternMatcher(schemaPattern))
      .map(
        dbName => Document("TABLE_SCHEM" -> dbName, "TABLE_CATALOG" -> DatabaseNameKey)
      )
    new MongoDbResultSet(null, documents, 10)
  }

  override def supportsStoredFunctionsUsingCallSyntax(): Boolean = false

  override def autoCommitFailureClosesAllResultSets(): Boolean = false

  override def getClientInfoProperties: ResultSet = { new MongoDbResultSet(null, List.empty, 10) }

  override def getFunctions(catalog: String, schemaPattern: String, functionNamePattern: String): ResultSet = { new MongoDbResultSet(null, List.empty, 10) }

  override def getFunctionColumns(catalog: String, schemaPattern: String, functionNamePattern: String, columnNamePattern: String): ResultSet = {
    new MongoDbResultSet(null, List.empty, 10)
  }

  override def getPseudoColumns(catalog: String, schemaPattern: String, tableNamePattern: String, columnNamePattern: String): ResultSet = {
    new MongoDbResultSet(null, List.empty, 10)
  }

  override def generatedKeyAlwaysReturned(): Boolean = false

  override def unwrap[T](iface: Class[T]): T = null.asInstanceOf[T]

  override def isWrapperFor(iface: Class[_]): Boolean = false
}

object MongoDatabaseMetaData {

  private val CredentialOptions = Set("authmechanismproperties")

  private def isCredentialOption(option: String): Boolean = {
    val key = option.takeWhile(_ != '=').toLowerCase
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
      case c                           => out.append(c)
    }
    out.toString()
  }

  private object NoDnsClient extends DnsClient {
    override def getResourceRecordData(name: String, recordType: String): java.util.List[String] = java.util.Collections.emptyList[String]()
  }

  /**
    * Rebuilds the connection URL from the parsed [[com.mongodb.ConnectionString]] (scheme, hosts, database) and the query options without credential bearing options
    * (`authMechanismProperties`, `*password*`, ...). User name and password are never copied, so they cannot appear. The URL is parsed with a no-op DNS client, so getURL never performs a DNS lookup. If the URL cannot be parsed only the scheme is returned.
    */
  private[jdbc] def withoutCredentials(url: String): String = {
    val scheme = if (url != null && url.startsWith("mongodb+srv://")) "mongodb+srv://" else "mongodb://"
    Try(new ConnectionString(url, NoDnsClient)).toOption match {
      case None => scheme
      case Some(parsed) =>
        val database = Option(parsed.getDatabase)
          .map(
            db => "/" + encodePathPart(db) + Option(parsed.getCollection).map("." + encodePathPart(_)).getOrElse("")
          )
          .getOrElse("")
        val queryStart = url.indexOf('?')
        val options    = if (queryStart < 0) Array.empty[String] else url.substring(queryStart + 1).split("[&;]").filter(_.nonEmpty).filterNot(isCredentialOption)
        val query      = if (options.isEmpty) "" else options.mkString("?", "&", "")
        (if (parsed.isSrvProtocol) "mongodb+srv://" else "mongodb://") + parsed.getHosts.asScala.map(encodeHost).mkString(",") + database + query
    }
  }
}
