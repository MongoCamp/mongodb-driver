package dev.mongocamp.driver.mongodb.sql

import dev.mongocamp.driver.mongodb.exception.SqlCommandNotSupportedException
import net.sf.jsqlparser.statement.create.table.CreateTable
import net.sf.jsqlparser.statement.delete.Delete
import net.sf.jsqlparser.statement.insert.Insert
import net.sf.jsqlparser.statement.select.ParenthesedSelect
import net.sf.jsqlparser.statement.select.PlainSelect
import net.sf.jsqlparser.statement.select.Select
import net.sf.jsqlparser.statement.truncate.Truncate
import net.sf.jsqlparser.statement.update.Update
import net.sf.jsqlparser.statement.Statement
import scala.jdk.CollectionConverters._

/** Clauses the parser accepts but the SQL layer cannot run. They are rejected right after parsing: ignoring them would return or change other rows than the
  * statement asks for.
  */
private[sql] object UnsupportedClauses {

  private def reject(clause: String): Nothing = throw new SqlCommandNotSupportedException(s"$clause is not supported")

  private def nonEmpty(list: java.util.List[?]): Boolean = list != null && !list.isEmpty

  private val GroupingExtension = "(?i)(\\b(rollup|cube)\\s*\\(|grouping\\s+sets)".r

  private[sql] def check(statement: Statement): Unit = statement match {
    case select: Select =>
      checkSelect(select)
    case insert: Insert =>
      if (nonEmpty(insert.getWithItemsList)) reject("WITH in INSERT")
      if (insert.getConflictAction != null || insert.getConflictTarget != null) reject("INSERT ... ON CONFLICT")
      if (insert.isUseDuplicate || nonEmpty(insert.getDuplicateUpdateSets) || insert.getDuplicateAction != null) reject("INSERT ... ON DUPLICATE KEY UPDATE")
      if (insert.isModifierIgnore) reject("INSERT IGNORE")
      if (insert.getModifierPriority != null) reject("an INSERT priority modifier (LOW_PRIORITY, DELAYED, HIGH_PRIORITY)")
      if (insert.isOverwrite) reject("INSERT OVERWRITE")
      if (insert.getReturningClause != null) reject("RETURNING in INSERT")
      if (insert.getOutputClause != null) reject("OUTPUT in INSERT")
    case update: Update =>
      if (nonEmpty(update.getWithItemsList)) reject("WITH in UPDATE")
      if (update.getReturningClause != null) reject("RETURNING in UPDATE")
    case delete: Delete =>
      if (nonEmpty(delete.getWithItemsList)) reject("WITH in DELETE")
      if (delete.getReturningClause != null) reject("RETURNING in DELETE")
    case truncate: Truncate =>
      if (nonEmpty(truncate.getTables) && truncate.getTables.size > 1) reject("TRUNCATE of more than one table")
    case createTable: CreateTable =>
      if (createTable.getSelect != null) reject("CREATE TABLE ... AS SELECT")
    case _ =>
  }

  private def checkSelect(select: Select): Unit = {
    if (nonEmpty(select.getWithItemsList)) reject("WITH (common table expressions)")
    if (select.getForMode != null || select.getForUpdate != null || select.getForUpdateTable != null) reject("FOR UPDATE and FOR SHARE")
    select match {
      case plain: PlainSelect =>
        plain.getFromItem match {
          case _: ParenthesedSelect => reject("a subquery in FROM")
          case _                    =>
        }
        if (plain.getFirst != null) reject("SELECT FIRST n")
        if (plain.getSkip != null) reject("SKIP")
        if (plain.getQualify != null) reject("QUALIFY")
        if (nonEmpty(plain.getIntoTables) || plain.getMySqlSelectIntoClause != null || plain.getIntoTempTable != null) reject("SELECT ... INTO")
        Option(plain.getDistinct).foreach {
          distinct => if (nonEmpty(distinct.getOnSelectItems)) reject("DISTINCT ON (...)")
        }
        Option(plain.getGroupBy).foreach {
          groupBy =>
            if (nonEmpty(groupBy.getGroupingSets) || groupBy.isMysqlWithRollup || GroupingExtension.findFirstIn(groupBy.toString).isDefined) {
              reject("GROUPING SETS, ROLLUP and CUBE")
            }
        }
        if (nonEmpty(plain.getOrderByElements) && plain.getOrderByElements.asScala.exists(_.getNullOrdering != null))
          reject("NULLS FIRST and NULLS LAST in ORDER BY")
        // LIMIT and FETCH or TOP together, FETCH with PERCENT or WITH TIES, TOP PERCENT and TOP WITH TIES
        val limits = List(plain.getLimit != null, plain.getFetch != null, plain.getTop != null).count(identity)
        if (limits > 1) reject("a combination of LIMIT, FETCH FIRST and TOP")
        Option(plain.getTop).foreach {
          top =>
            if (top.isPercentage) reject("TOP ... PERCENT")
            if (top.isWithTies) reject("TOP ... WITH TIES")
        }
        Option(plain.getFetch).foreach {
          fetch =>
            val parameters = fetch.getFetchParameters.asScala.map(_.toUpperCase(java.util.Locale.ROOT))
            if (
              parameters.exists(
                p => p.contains("PERCENT") || p.contains("TIES") || p == "WITH"
              )
            ) reject("FETCH FIRST ... PERCENT and WITH TIES")
        }
        if (plain.getLimit != null && plain.getLimit.getOffset != null && plain.getOffset != null) reject("LIMIT a, b together with OFFSET")
      case _ =>
    }
  }
}
