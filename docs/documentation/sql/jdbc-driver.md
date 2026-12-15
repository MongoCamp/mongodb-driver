# JDBC driver

The JDBC driver is a way to use the SQL queries in your application and run them like a 'normal' SQL database. The driver is based on the [MongoSqlQueryHolder](queryholder.md) to convert the SQL query to a Mongo query and execute it on the MongoDB database.

## Usage

### Register Driver
The driver is registered automatically through the Java `ServiceLoader` (`META-INF/services/java.sql.Driver`). In some environments you have to register the driver manually. This is the case for example in the tests. 

<<< @/../src/test/scala/dev/mongocamp/driver/mongodb/jdbc/BaseJdbcSuite.scala#register-driver

After the driver is registered you can use the driver like a normal [JDBC driver](https://www.baeldung.com/java-jdbc).

### Connection URL

The URL has the format `jdbc:mongodb://[username:password@]host1[:port1][,host2[:port2],...[,hostN[:portN]]][/[database][?options]]`. The schemes `mongodb://` and `mongodb+srv://` are accepted, with or without the `jdbc:` prefix.

### Driver properties

Additional settings are passed as `java.util.Properties`.

| Property | Description | Default |
|---|---|---|
| `user` | user name | |
| `password` | password | |
| `auth_database` | database used for authentication | `admin` |
| `appName` | application name sent to the server | `mongodb-driver` |
| `database` | database to use | |

<<< @/../src/test/scala/dev/mongocamp/driver/mongodb/jdbc/JdbcPropertiesSuite.scala#jdbc-properties

### Liquibase

The driver can be used to migrate your database with Liquibase, see `LiquibaseJdbcSuite` in the tests of the repository for an example.

:::tip
The most default sql statements are supported, but because the difference between MongoDb and SQL the driver can't support SQL statements with subselects. 
:::