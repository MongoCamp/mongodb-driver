package dev.mongocamp.driver.mongodb.jdbc

import dev.mongocamp.driver.mongodb.jdbc.statement.MongoPreparedStatement
import java.sql.Date
import java.sql.Time
import java.sql.Timestamp
import java.util.Calendar
import scala.util.Try

/** Reads the stored value of an IN parameter of a MongoPreparedStatement. The CallableStatement getters of the statement are not supported (no OUT parameters).
  */
class StoredParameter(statement: AnyRef) {
  private val ps = statement.asInstanceOf[MongoPreparedStatement]

  def getString(index: Int): String = ps.storedParameter(index).orNull

  def getObject(index: Int): AnyRef = getString(index)

  def getBoolean(index: Int): Boolean = ps
    .storedParameter(index)
    .flatMap(
      v => Try(v.toBoolean).toOption
    )
    .getOrElse(false)

  def getByte(index: Int): Byte = ps
    .storedParameter(index)
    .flatMap(
      v => Try(v.toByte).toOption
    )
    .getOrElse(Byte.MinValue)

  def getShort(index: Int): Short = ps
    .storedParameter(index)
    .flatMap(
      v => Try(v.toShort).toOption
    )
    .getOrElse(Short.MinValue)

  def getInt(index: Int): Int = ps
    .storedParameter(index)
    .flatMap(
      v => Try(v.toInt).toOption
    )
    .getOrElse(Int.MinValue)

  def getLong(index: Int): Long = ps
    .storedParameter(index)
    .flatMap(
      v => Try(v.toLong).toOption
    )
    .getOrElse(Long.MinValue)

  def getFloat(index: Int): Float = ps
    .storedParameter(index)
    .flatMap(
      v => Try(v.toFloat).toOption
    )
    .getOrElse(Float.MinValue)

  def getDouble(index: Int): Double = ps
    .storedParameter(index)
    .flatMap(
      v => Try(v.toDouble).toOption
    )
    .getOrElse(Double.MinValue)

  def getBigDecimal(index: Int): java.math.BigDecimal =
    ps.storedParameter(index)
      .flatMap(
        v => Try(new java.math.BigDecimal(v.toDouble)).toOption
      )
      .orNull

  def getBytes(index: Int): Array[Byte] =
    ps.storedParameter(index)
      .flatMap(
        v => Try(new dev.mongocamp.driver.mongodb.json.JsonConverter().toObjectOrThrow[Array[Byte]](v)).toOption
      )
      .orNull

  def getDate(index: Int): Date = getDate(index, null)

  def getDate(index: Int, cal: Calendar): Date =
    ps.instantParameterOption(index).map(SqlDateTimeConverter.toSqlDate(_, SqlDateTimeConverter.zoneId(cal))).orNull

  def getTime(index: Int): Time = getTime(index, null)

  def getTime(index: Int, cal: Calendar): Time =
    ps.instantParameterOption(index).map(SqlDateTimeConverter.toSqlTime(_, SqlDateTimeConverter.zoneId(cal))).orNull

  def getTimestamp(index: Int): Timestamp = ps.instantParameterOption(index).map(Timestamp.from).orNull

  def getTimestamp(index: Int, cal: Calendar): Timestamp = getTimestamp(index)

  def getURL(index: Int): java.net.URL =
    Option(getString(index))
      .flatMap(
        v => Try(new java.net.URI(v).toURL).toOption
      )
      .orNull
}

object StoredParameter {
  def stored(statement: AnyRef): StoredParameter = new StoredParameter(statement)
}
