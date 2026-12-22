package dev.mongocamp.driver.mongodb.sql

import dev.mongocamp.driver.mongodb._
import dev.mongocamp.driver.mongodb.exception.SqlCommandNotSupportedException
import java.util.Locale
import net.sf.jsqlparser.expression.operators.conditional.AndExpression
import net.sf.jsqlparser.expression.operators.relational._
import net.sf.jsqlparser.expression.BinaryExpression
import net.sf.jsqlparser.expression.BooleanValue
import net.sf.jsqlparser.expression.DoubleValue
import net.sf.jsqlparser.expression.Expression
import net.sf.jsqlparser.expression.LongValue
import net.sf.jsqlparser.expression.NotExpression
import net.sf.jsqlparser.expression.NullValue
import net.sf.jsqlparser.expression.SignedExpression
import net.sf.jsqlparser.expression.StringValue
import net.sf.jsqlparser.schema.Column
import net.sf.jsqlparser.schema.Table
import net.sf.jsqlparser.statement.select.FromItem
import net.sf.jsqlparser.statement.select.PlainSelect
import net.sf.jsqlparser.statement.select.Select
import net.sf.jsqlparser.statement.select.SelectItem
import scala.collection.immutable.ListMap
import scala.collection.mutable
import scala.collection.mutable.ArrayBuffer
import scala.jdk.CollectionConverters._

private[sql] object SelectPlanner {

  // internal fields of a SELECT pipeline: the merged row of a join, group keys and aggregates that need a generated name
  private[sql] val MergedRowField  = "_mongocamp_row"
  private[sql] val GroupKeyPrefix  = "_mongocamp_group_"
  private[sql] val AggregatePrefix = "_mongocamp_aggregate_"
  private[sql] val ComputedPrefix  = "_mongocamp_computed_"
  // the functions that are $group accumulators; every other function is rejected after grouping
  // lower case SQL name -> the $group accumulator (MongoDB operators are case sensitive); also the whitelist of the aggregate functions
  private[sql] val AggregateAccumulators: Map[String, String] = Map(
    "count"      -> "$sum",
    "sum"        -> "$sum",
    "avg"        -> "$avg",
    "min"        -> "$min",
    "max"        -> "$max",
    "first"      -> "$first",
    "last"       -> "$last",
    "push"       -> "$push",
    "addtoset"   -> "$addToSet",
    "stddevpop"  -> "$stdDevPop",
    "stddevsamp" -> "$stdDevSamp"
  )
}

private[sql] trait SelectPlanner {
  self: MongoSqlQueryHolder =>
  import SelectPlanner._
  import SqlNames._

  private[sql] def selectLabel(expression: String, qualifiers: List[String]): String =
    qualifiers
      .sortBy(
        q => -q.length
      )
      .find(
        q => expression.length > q.length + 1 && expression.regionMatches(true, 0, q + ".", 0, q.length + 1)
      )
      .map(
        q => expression.substring(q.length + 1)
      )
      .getOrElse(expression)

  // the $skip and $limit stages of OFFSET and LIMIT: `LIMIT n`, `LIMIT n OFFSET m`, the MySQL form `LIMIT m, n`, `OFFSET m ROWS FETCH FIRST n ROWS ONLY` and `SELECT TOP n`
  // (the combinations of LIMIT, FETCH and TOP are rejected after parsing); `LIMIT ALL` and `LIMIT NULL` have no limit
  private[sql] def skipLimitStages(plainSelect: PlainSelect): List[Map[String, Any]] = {
    val limit                    = Option(plainSelect.getLimit)
    val skip: Option[Expression] =
      limit
        .flatMap(
          l => Option(l.getOffset)
        )
        .orElse(Option(plainSelect.getOffset).map(_.getOffset))
    val count: Option[Expression] =
      limit
        .filter(
          l => !l.isLimitAll && !l.isLimitNull
        )
        .flatMap(
          l => Option(l.getRowCount)
        )
        .orElse(
          Option(plainSelect.getTop).flatMap(
            t => Option(t.getExpression)
          )
        )
        .orElse(
          Option(plainSelect.getFetch).flatMap(
            f => Option(f.getExpression)
          )
        )
    // `FETCH FIRST ROW ONLY` without a count is one row
    val fetchWithoutCount = limit.isEmpty && Option(plainSelect.getTop).isEmpty && Option(plainSelect.getFetch).exists(
      f => f.getExpression == null
    )
    val countStage =
      if (fetchWithoutCount) List(Map[String, Any]("$limit" -> 1L))
      else
        count
          .map(
            e => limitStage(unwrapSingle(e))
          )
          .toList
    skip
      .map(
        e => Map[String, Any]("$skip" -> convertScalarValue(unwrapSingle(e)))
      )
      .toList ++ countStage
  }

  // SQL LIMIT 0 returns no rows, MongoDB rejects $limit 0
  private[sql] def limitStage(rowCount: Expression): Map[String, Any] =
    convertScalarValue(rowCount) match {
      case n: java.lang.Number if n.longValue() == 0 => Map("$match" -> Map("$expr" -> false))
      case other                                     => Map("$limit" -> other)
    }

  /** The stage that renames internal fields to their labels (a label with a dot cannot be a field name of $addFields / $project). Only MongoDB 4.4 operators:
    * the row without the internal fields is concatenated with the (field, label) pairs of the fields that exist, so a missing internal field leaves the row
    * unchanged. The renamed fields come last in the row, in the given order.
    */
  private[sql] def renameStage(renames: List[(String, String)]): Map[String, Any] = {
    val internalFields = renames.map(_._1)
    val kept           = Map(
      "$filter" -> Map(
        "input" -> Map("$objectToArray" -> "$$ROOT"),
        "as"    -> "entry",
        "cond"  -> Map("$not" -> List(Map("$in" -> List("$$entry.k", internalFields))))
      )
    )
    val renamed = Map(
      "$filter" -> Map(
        "input" -> renames.map {
          case (field, label) => Map("k" -> Map("$literal" -> label), "v" -> ("$" + field))
        },
        "as"   -> "pair",
        "cond" -> Map("$ne" -> List(Map("$type" -> "$$pair.v"), "missing"))
      )
    )
    Map("$replaceRoot" -> Map("newRoot" -> Map("$arrayToObject" -> Map("$concatArrays" -> List(kept, renamed)))))
  }

  // JOIN b USING (x) is `ON base.x = b.x`; the parse tree is cached and shared, so it is never changed: the ON expressions of a join are read
  // with onExpressionsOf. NATURAL JOIN and several USING columns are rejected.
  private def usingColumnsOf(join: net.sf.jsqlparser.statement.select.Join): List[Column] =
    Option(join.getUsingColumns).map(_.asScala.toList).getOrElse(List.empty)

  private def onExpressionsOf(plainSelect: PlainSelect, join: net.sf.jsqlparser.statement.select.Join): Seq[Expression] = {
    def nameOf(item: net.sf.jsqlparser.statement.select.FromItem): String =
      Option(item.getAlias)
        .map(_.getName)
        .getOrElse(item match {
          case t: Table => t.getName
          case other    => other.toString
        })
    usingColumnsOf(join).headOption match {
      case Some(column) =>
        val on = new EqualsTo()
        on.setLeftExpression(new Column(java.util.Arrays.asList(nameOf(plainSelect.getFromItem), column.getColumnName)))
        on.setRightExpression(new Column(java.util.Arrays.asList(nameOf(join.getFromItem), column.getColumnName)))
        Seq(on)
      case None => Option(join.getOnExpressions).map(_.asScala.toSeq).getOrElse(Seq.empty)
    }
  }

  // allow-list of the join kinds, read from the flags of the parsed join: plain, INNER, CROSS and comma joins (with or without ON, the comma join
  // takes its condition from the WHERE), LEFT [OUTER] and STRAIGHT_JOIN (an inner join) with ON or USING
  private def rejectUnsupportedJoinKind(join: net.sf.jsqlparser.statement.select.Join): Unit = {
    val hasCondition = (join.getOnExpressions != null && !join.getOnExpressions.isEmpty) || usingColumnsOf(join).nonEmpty
    val otherFlags   =
      join.isRight || join.isFull || join.isSemi || join.isApply || join.isAsOf || join.isAny || join.isAll || join.isArray || join.isWindowJoin ||
        join.isGlobal || join.isFetch
    val allowed =
      if (otherFlags) false
      else if (join.isStraight) !join.isLeft && !join.isOuter
      else if (join.isLeft) true
      else !join.isOuter
    if (!allowed) {
      val words = List(
        if (join.isGlobal) Some("GLOBAL") else None,
        if (join.isLeft) Some("LEFT") else if (join.isRight) Some("RIGHT") else if (join.isFull) Some("FULL") else if (join.isOuter) Some("OUTER") else None,
        if (join.isSemi) Some("SEMI") else None,
        if (join.isAsOf) Some("ASOF") else None,
        if (join.isAny) Some("ANY") else None,
        if (join.isAll) Some("ALL") else None,
        if (join.isArray) Some("ARRAY") else None,
        if (join.isCross) Some("CROSS") else None
      ).flatten
      val message =
        if (join.isWindowJoin) "JOIN ... WITHIN is not supported"
        else if (join.isFetch) "JOIN FETCH is not supported"
        else if (join.isStraight) s"${(words :+ "STRAIGHT_JOIN").mkString(" ")} is not supported"
        else if (join.isApply) s"${(words :+ "APPLY").mkString(" ")} is not supported"
        else if (words.nonEmpty) s"${(words :+ "JOIN").mkString(" ")} is not supported"
        else {
          val text      = join.toString
          val fromIndex = text.indexOf(join.getFromItem.toString)
          s"${if (fromIndex > 0) text.substring(0, fromIndex).trim else "this kind of join"} is not supported"
        }
      throw new SqlCommandNotSupportedException(message)
    }
    if ((join.isLeft || join.isStraight) && !hasCondition) {
      throw new SqlCommandNotSupportedException(s"${if (join.isLeft) "LEFT JOIN" else "STRAIGHT_JOIN"} needs ON or USING")
    }
  }

  private def validateJoins(plainSelect: PlainSelect): Unit = {
    val joins = Option(plainSelect.getJoins).map(_.asScala.toList).getOrElse(List.empty)
    joins.zipWithIndex.foreach {
      case (join, index) =>
        if (join.isNatural) {
          throw new SqlCommandNotSupportedException("NATURAL JOIN is not supported: name the join columns with ON or USING")
        }
        rejectUnsupportedJoinKind(join)
        val usingColumns = usingColumnsOf(join)
        if (usingColumns.size > 1) {
          throw new SqlCommandNotSupportedException(s"JOIN USING supports only one column: ${usingColumns.map(_.getColumnName).mkString(", ")}")
        }
        usingColumns.headOption.foreach {
          column =>
            if (column.getTable != null) {
              throw new SqlCommandNotSupportedException(s"JOIN USING needs an unqualified column name: $column")
            }
            // after another join the left side is ambiguous without a schema: only when every earlier join uses the same column it is the base table
            val earlierSame = joins
              .take(index)
              .forall(
                earlier =>
                  usingColumnsOf(earlier).map(
                    c => unquoteName(c.getColumnName)
                  ) == List(unquoteName(column.getColumnName))
              )
            if (!earlierSame) {
              throw new SqlCommandNotSupportedException("JOIN USING after another join is ambiguous without a schema: use ON with a qualified column")
            }
        }
    }
  }

  // a SELECT without FROM of literals (`SELECT 1`, the validation query of connection pools) is one row with these values; it needs no collection
  private[sql] def convertConstantSelect(plainSelect: PlainSelect): Unit = {
    def notSupported(clause: String): Nothing = throw new SqlCommandNotSupportedException(s"$clause is not supported in a SELECT without FROM")
    if (plainSelect.getWhere != null) notSupported("WHERE")
    if (plainSelect.getGroupBy != null) notSupported("GROUP BY")
    if (plainSelect.getHaving != null) notSupported("HAVING")
    if (plainSelect.getDistinct != null) notSupported("DISTINCT")
    if (plainSelect.getJoins != null && !plainSelect.getJoins.isEmpty) notSupported("JOIN")
    if (plainSelect.getOrderByElements != null && !plainSelect.getOrderByElements.isEmpty) notSupported("ORDER BY")
    if (plainSelect.getLimit != null || plainSelect.getOffset != null || plainSelect.getFetch != null || plainSelect.getTop != null)
      notSupported("LIMIT, OFFSET, FETCH and TOP")
    val row = mutable.LinkedHashMap[String, Any]()
    Option(plainSelect.getSelectItems).map(_.asScala.toList).getOrElse(List.empty).foreach {
      item =>
        val expression = unwrapSingle(item.getExpression.asInstanceOf[Expression])
        val value: Any = expression match {
          case _: LongValue | _: DoubleValue | _: StringValue | _: BooleanValue | _: NullValue => convertValue(expression)
          case s: SignedExpression if unwrapSingle(s.getExpression).isInstanceOf[LongValue] || unwrapSingle(s.getExpression).isInstanceOf[DoubleValue] =>
            convertValue(expression)
          case other =>
            throw new SqlCommandNotSupportedException(s"a SELECT without FROM supports only literals (numbers, text, true, false, NULL), not <$other>")
        }
        val label = Option(item.getAlias)
          .map(
            a => unquoteName(a.getName)
          )
          .getOrElse(expression.toString)
        if (row.contains(label)) notSupported(s"the label <$label> twice")
        row.put(label, value)
        keysFromSelect += label
        selectColumns += label
    }
    if (row.isEmpty) notSupported("an empty select list")
    constantRow = Some(Converter.toDocument(row))
    sqlCommandType = SQLCommandType.Select
  }

  private[sql] def convertSelectStatement(select: Select): Unit = {
    select match {
      case plainSelect: PlainSelect if plainSelect.getFromItem == null => convertConstantSelect(plainSelect)
      case plainSelect: PlainSelect                                    => convertPlainSelect(plainSelect)
      case _                                                           => throw new IllegalArgumentException("not supported sql command type")
    }
  }

  // the steps of a SELECT with FROM, in pipeline order: validation, FROM and JOIN, WHERE, GROUP BY / HAVING / DISTINCT, ORDER BY, projection, paging
  private def convertPlainSelect(plainSelect: PlainSelect): Unit = {
    val list = new SelectList(plainSelect)
    validateSelect(plainSelect, list)
    collectSelectKeys(list)
    planUpdatableSource(plainSelect, list)
    sqlCommandType = SQLCommandType.Select
    sqlTable = convertFromItemToTable(plainSelect.getFromItem)
    val scope = new SelectScope(plainSelect, list)
    addBaseAliasStage(scope)
    addJoinStages(scope)
    addWhereStages(scope)
    val shape = new SelectShape(scope)
    groupsByColumns = shape.groupsByColumns
    addGroupStages(shape)
    val computedStage = buildComputedStage(shape)
    // without ORDER BY or HAVING on a computed field the non-grouped query computes the fields after $sort, $skip and $limit (only the returned rows)
    val lateComputed = computesAfterPaging(shape, computedStage)
    if (!lateComputed) addStages(computedStage)
    addHavingStage(shape)
    addDistinctRegroup(shape)
    addSortStage(shape)
    if (lateComputed) {
      addPaging(plainSelect)
      addStages(computedStage)
    }
    recordSelectColumns(scope)
    if (scope.hasAllColumns) addStarProjection(shape)
    addColumnProjection(shape)
    addAliasMerge(scope)
    addLabelRename(shape)
    if (scope.usesMergedRow) {
      aggregatePipeline.insert(
        scope.rowStageIndex,
        Map("$addFields" -> Map(MergedRowField -> Map("$mergeObjects" -> (alias.toList ++ scope.joinNames).map("$" + _))))
      )
    }
    if (!lateComputed) addPaging(plainSelect)
  }

  private def computesAfterPaging(shape: SelectShape, computedStage: Option[Map[String, Any]]): Boolean =
    !shape.grouped && !shape.scope.hasAllColumns && computedStage.nonEmpty && !shape.orderTargets.exists(
      t => shape.computedField(t).isDefined
    )

  private def addStages(stages: Iterable[Map[String, Any]]): Unit = stages.foreach(
    stage => aggregatePipeline += stage
  )

  private def addPaging(plainSelect: PlainSelect): Unit = addStages(skipLimitStages(plainSelect))

  // the select items and DISTINCT of one SELECT, read once, and the label an item has as key of the result row
  final private class SelectList(plainSelect: PlainSelect) {
    val items: scala.collection.Seq[SelectItem[?]] = Option(plainSelect.getSelectItems).map(_.asScala).getOrElse(List.empty)
    val distinct                                   = Option(plainSelect.getDistinct)

    // the same label as SelectScope.labelOfItem (a parenthesis around the item is no part of it)
    def labelOf(se: SelectItem[?]): String = {
      val item = itemExpression(se)
      Option(se.getAlias)
        .map(
          a => unquoteName(a.getName)
        )
        .getOrElse(if (item.isInstanceOf[Column]) unquoteParts(item.toString) else item.toString)
    }
  }

  // `distinct(name)` selects the column name
  private def itemExpression(se: SelectItem[?]): Expression = unwrapSingle(se.getExpression.asInstanceOf[Expression])

  private def isAllColumns(item: Any): Boolean = item.toString.equalsIgnoreCase("*") || item.toString.endsWith(".*")

  private def isStar(se: SelectItem[?]): Boolean = isAllColumns(se)

  private def isFunction(expression: Expression): Boolean = expression.isInstanceOf[net.sf.jsqlparser.expression.Function]

  private def isComputedItem(se: SelectItem[?]): Boolean = isComputedExpression(itemExpression(se))

  private def isOrderComputed(e: Expression): Boolean = isComputedExpression(e) && !isLiteralValue(e)

  // a signed literal (ORDER BY -1, -(-1), -'x') is a position like ORDER BY 1; checked here, not in isLiteralValue, so SELECT -1 stays a constant column
  private def isSignedNumber(e: Expression): Boolean = e match {
    case s: SignedExpression =>
      val inner = unwrapSingle(s.getExpression)
      isLiteralValue(inner) || isSignedNumber(inner)
    case _ => false
  }

  private def validateSelect(plainSelect: PlainSelect, list: SelectList): Unit = {
    rejectPlaceholders("the select list", Option(plainSelect.getSelectItems).map(_.toString), scalarsAllowed = true)
    rejectPlaceholders("GROUP BY", Option(plainSelect.getGroupBy).map(_.toString))
    rejectPlaceholders("ORDER BY", Option(plainSelect.getOrderByElements).map(_.toString))
    rejectPlaceholders("JOIN", Option(plainSelect.getJoins).map(_.toString))
    validateJoins(plainSelect)

    // DISTINCT groups by the selected columns: a computed expression cannot be such a key
    if (
      list.distinct.nonEmpty && list.items.exists(
        sI => isComputedExpression(unwrapSingle(sI.getExpression.asInstanceOf[Expression]))
      )
    ) {
      throw new IllegalArgumentException("DISTINCT is not supported with functions or arithmetic in the select list")
    }
  }

  // the keys of the result rows and the flags of the select list that the JDBC layer reads
  private def collectSelectKeys(list: SelectList): Unit = {
    val maybeDistinct = list.distinct
    list.items.foreach(
      sI => {
        val item = unwrapSingle(sI.getExpression.asInstanceOf[Expression])
        if (containsFunctionCall(item)) {
          functionInSelect = maybeDistinct.isEmpty
        }
        // an aggregate function (also inside a function or arithmetic) makes the query one group
        if (aggregatesIn(item).nonEmpty) {
          keepOneDocument = maybeDistinct.isEmpty
        }
        sI match {
          case se: SelectItem[?] =>
            val expressionName = se.getExpression.toString
            Option(se.getAlias)
              .map(
                a => unquoteName(a.getName)
              )
              .filter(_.startsWith("$"))
              .foreach {
                _ => throw new InvalidStatementException("an output label must not start with $")
              }
            val keyFromSelect = list.labelOf(se)
            if (keyFromSelect != "*" && !keyFromSelect.endsWith(".*")) {
              keysFromSelect += keyFromSelect
            }
            if (expressionName == "*" || expressionName.endsWith(".*")) {
              selectsAllColumns = true
            }
        }
      }
    )
  }

  // updatable by ResultSet.updateRow/deleteRow: one collection, no JOIN, GROUP BY, HAVING, aggregate or DISTINCT and no other column labelled `_id`.
  // Every plain column maps its label to the field it reads (the qualifier of the table or alias is dropped); expressions have no source field.
  private def planUpdatableSource(plainSelect: PlainSelect, list: SelectList): Unit = {
    updatePaths.clear()
    expressionLabels.clear()
    val fromQualifier = Option(plainSelect.getFromItem.getAlias)
      .map(
        a => unquoteName(a.getName)
      )
      .orElse(plainSelect.getFromItem match {
        case t: Table => Some(unquoteName(t.getName))
        case _        => None
      })
    val aliasesId = recordUpdatePaths(list, fromQualifier)
    updatableSource = plainSelect.getFromItem.isInstanceOf[Table] && Option(plainSelect.getJoins).forall(_.isEmpty) && plainSelect.getGroupBy == null &&
      plainSelect.getHaving == null && list.distinct.isEmpty && !list.items.exists(
        sI => aggregatesIn(unwrapSingle(sI.getExpression.asInstanceOf[Expression])).nonEmpty
      ) && !aliasesId
  }

  private def sourcePathOf(fromQualifier: Option[String], c: Column): String = {
    val full = unquoteParts(c.toString)
    // the alias is dropped case-insensitively like in resolveColumn (a dotted alias by its parts, unquoted)
    fromQualifier
      .map {
        q =>
          if (full.length > q.length + 1 && full.regionMatches(true, 0, q + ".", 0, q.length + 1)) full.substring(q.length + 1)
          else full
      }
      .getOrElse(full)
  }

  // fills updatePaths and expressionLabels; true when a column other than the field `_id` is labelled `_id`
  private def recordUpdatePaths(list: SelectList, fromQualifier: Option[String]): Boolean = {
    var aliasesId = false
    list.items.foreach(
      sI => {
        val item  = unwrapSingle(sI.getExpression.asInstanceOf[Expression])
        val text  = item.toString
        val label = list.labelOf(sI)
        item match {
          case c: Column =>
            val path = sourcePathOf(fromQualifier, c)
            if (Option(sI.getAlias).isEmpty) updatePaths.put(path, path) else updatePaths.put(label, path)
            if (label.equalsIgnoreCase("_id") && path != "_id") aliasesId = true
          case _ =>
            if (text == "*" || text.endsWith(".*")) {
              // a later item wins in the merged row: the label of an earlier aliased column now holds the field of the star
              updatePaths
                .filter(
                  entry => entry._1 != entry._2
                )
                .keys
                .toList
                .foreach {
                  earlier =>
                    updatePaths.remove(earlier)
                    expressionLabels += earlier
                }
            }
            else {
              expressionLabels += label
              if (label.equalsIgnoreCase("_id")) aliasesId = true
            }
        }
      }
    )
    aliasesId
  }

  private def convertFromItemToTable(fromItem: FromItem): Table = fromItem match {
    // keep the parsed table: new Table(String) re-quotes `a`.`b` wrongly; the fully qualified name has no alias
    case t: Table => t
    case other    => convertOtherFromItem(other)
  }

  private def convertOtherFromItem(fromItem: FromItem): Table = {
    val tableName = Option(fromItem.getAlias)
      .map(
        a => fromItem.toString.replace(a.toString, "")
      )
      .getOrElse(fromItem)
      .toString
    new Table(tableName)
  }

  // the alias of the base table; with joins its sub-document is built here, so the base table is addressed like a joined one
  private def addBaseAliasStage(scope: SelectScope): Unit = {
    val plainSelect = scope.plainSelect
    alias = Option(plainSelect.getFromItem.getAlias).map(
      alias => {
        val aliasName = scope.safeAlias(unquoteName(alias.getName))
        if (!scope.flatAlias) {
          scope.addAlias(aliasName)
          aggregatePipeline += Map("$project" -> Map("_id" -> 0, aliasName -> "$$ROOT"))
        }
        aliasName
      }
    )
    // an unaliased base table of a join is addressed by its table name like an alias
    if (alias.isEmpty && scope.hasJoins) {
      val tableAlias = unquoteName(sqlTable.getName.trim)
      alias = Some(tableAlias)
      scope.addAlias(tableAlias)
      aggregatePipeline += Map("$project" -> Map("_id" -> 0, tableAlias -> "$$ROOT"))
    }
  }

  private def addJoinStages(scope: SelectScope): Unit = {
    Option(scope.plainSelect.getJoins)
      .map(_.asScala)
      .getOrElse(List.empty)
      .foreach(
        join => addJoinStage(scope, join)
      )
    // a merged row of all tables is added here when an unqualified column of a join is used (see resolveColumn)
    scope.markRowStage()
  }

  // the collection of the joined table from its parsed name (unquoted, no alias; a single quote is dropped like in getCollection)
  private def joinCollectionOf(join: net.sf.jsqlparser.statement.select.Join): String =
    join.getFromItem match {
      case t: Table =>
        if (t.getSchemaName != null) {
          throw new InvalidStatementException("a JOIN on a collection of another database is not supported, $lookup reads collections of the same database")
        }
        splitName(t.getFullyQualifiedName)
          .map(
            part => unquoteName(part.trim).replace("'", "")
          )
          .mkString(".")
      case _: net.sf.jsqlparser.statement.select.ParenthesedSelect =>
        throw new InvalidStatementException("a subquery in JOIN is not supported")
      case other =>
        unquoteParts(
          Option(other.getAlias)
            .fold(other.toString)(
              a => other.toString.replace(a.toString, "")
            )
            .trim
        )
    }

  // the $lookup and $unwind stages of one join
  private def addJoinStage(scope: SelectScope, join: net.sf.jsqlparser.statement.select.Join): Unit = {
    var lookupMap      = Map[String, Any]()
    val joinCollection = joinCollectionOf(join)
    join.getFromItem.getAlias match {
      case null =>
        lookupMap += "from" -> joinCollection
        lookupMap += "as"   -> joinCollection
      case _ =>
        lookupMap += "from" -> joinCollection
        lookupMap += "as"   -> scope.safeAlias(unquoteName(join.getFromItem.getAlias.getName))
        scope.addAliasedTable(join.getFromItem match {
          case t: Table => unquoteName(t.getName.trim)
          case _        => unquoteName(lookupMap("from").toString.trim)
        })
    }
    val joinName      = lookupMap("as").toString
    val earlierTables = alias.toList ++ scope.joinNames
    scope.addJoinName(joinName)

    val onExpressions = onExpressionsOf(scope.plainSelect, join)
    val joinFields    =
      if (onExpressions.nonEmpty) onLookupFields(scope, joinName, earlierTables, onExpressions)
      else commaJoinLookupFields(scope, joinName, earlierTables)
    lookupMap ++= joinFields

    if (!scope.hasAlias(lookupMap("as").toString)) {
      scope.addAlias(lookupMap("as").toString)
    }
    aggregatePipeline += Map("$lookup" -> lookupMap)
    // LEFT JOIN keeps the base row without a match: the joined columns read NULL
    aggregatePipeline += Map("$unwind" -> Map("path" -> s"$$${lookupMap("as")}", "preserveNullAndEmptyArrays" -> join.isLeft))
  }

  // the fields of a $lookup with ON conditions: one side is a column of the joined table, the other a qualified column of an earlier table
  private def onLookupFields(scope: SelectScope, joinName: String, earlierTables: List[String], onExpressions: Seq[Expression]): Map[String, Any] = {
    var fields = Map[String, Any]()
    onExpressions.foreach(
      e => {
        val equalsTo = e match {
          case eq: EqualsTo => eq
          case other        =>
            throw new SqlCommandNotSupportedException(s"JOIN ON supports only a single equality between two columns: $other")
        }
        scope.addAlias(joinName)
        val (joinSide, otherSide) = List(equalsTo.getLeftExpression, equalsTo.getRightExpression).partition {
          case c: Column => scope.fieldOf(c, joinName).isDefined
          case _         => false
        }
        val localField = otherSide match {
          case List(c: Column) => Some(scope.resolveColumn(c.toString, earlierTables)).filter(_._2).map(_._1)
          case _               => None
        }
        (joinSide, localField) match {
          case (List(foreign: Column), Some(local)) =>
            fields += "localField" -> local
            val foreignField = scope.fieldOf(foreign, joinName).getOrElse("")
            fields += "foreignField" -> foreignField
            // SQL NULL semantics: $lookup equality matches null to null and missing, a key that is null or missing matches nothing
            // (a foreign row without a key is not a candidate, so a null, missing, empty or null-containing local key finds no row)
            fields += "pipeline" -> List(Map("$match" -> Map(foreignField -> Map("$ne" -> org.bson.BsonNull.VALUE))))
          case _ =>
            throw new IllegalArgumentException("join on expression must contain collection and lookup collection")
        }
      }
    )
    fields
  }

  // comma join: every `a.x = b.y` of the WHERE clause (AND only) that compares a column of the joined table with a qualified
  // column of an earlier table is a condition of this lookup, in either order; it is not part of the $match
  private def commaJoinLookupFields(scope: SelectScope, joinName: String, earlierTables: List[String]): Map[String, Any] = {
    def qualifiedBy(c: Column, table: String): Boolean = scope.fieldOf(c, table).isDefined
    val conditions                                     = findEqualStatements(scope.plainSelect.getWhere).toList.flatMap {
      stmt =>
        (stmt.getLeftExpression, stmt.getRightExpression) match {
          case (l: Column, r: Column) =>
            def earlier(c: Column) = earlierTables.exists(qualifiedBy(c, _))
            if (qualifiedBy(l, joinName) && earlier(r)) Some((stmt, r, l))
            else if (qualifiedBy(r, joinName) && earlier(l)) Some((stmt, l, r))
            else None
          case _ => None
        }
    }
    scope.addMatchedJoins(conditions.map(_._1))
    val let = conditions.zipWithIndex.map {
      case ((_, local, _), i) => s"localVariable$i" -> ("$" + scope.resolveColumn(local.toString, earlierTables)._1)
    }.toMap
    val matches = conditions.zipWithIndex.map {
      case ((_, _, foreign), i) =>
        List(
          Map("$eq" -> List("$$localVariable" + i, "$" + scope.fieldOf(foreign, joinName).getOrElse(""))),
          // a null or missing key matches nothing
          Map("$not" -> List(Map("$in" -> List(Map("$type" -> ("$$localVariable" + i)), List("null", "missing")))))
        )
    }.flatten
    // without a condition the comma join is a cross join
    Map[String, Any]("let" -> let, "pipeline" -> (if (matches.isEmpty) List.empty else List(Map("$match" -> Map("$expr" -> Map("$and" -> matches))))))
  }

  // the WHERE conditions, in front of the join stages when they only read the base table and as a $match after the joins otherwise
  private def addWhereStages(scope: SelectScope): Unit = {
    val plainSelect = scope.plainSelect
    // a join with ON conditions: the AND conditions that only read columns of the base table (qualified by its alias or name) filter the
    // base table first, on the original paths and before the alias and $lookup stages; the other conditions stay after the join
    val baseFilterFirst = alias.nonEmpty && Option(plainSelect.getJoins).exists(
      joins =>
        !joins.isEmpty && joins.asScala.forall(
          j => onExpressionsOf(plainSelect, j).nonEmpty
        )
    )
    val remainingWhere: Option[Expression] =
      if (!baseFilterFirst) Option(plainSelect.getWhere)
      else
        Option(plainSelect.getWhere).flatMap(
          where => filterBaseTableFirst(scope, where)
        )
    remainingWhere.foreach {
      where =>
        val filterQuery = mutable.Map[String, Any]()
        parseWhere(where, filterQuery, scope.matchedJoinStatements, scope.wherePath)
        aggregatePipeline += Map("$match" -> filterQuery)
        whereStages += aggregatePipeline.last
    }
  }

  // inserts the $match of the base table conditions at the start of the pipeline; returns the conditions that stay after the join
  private def filterBaseTableFirst(scope: SelectScope, where: Expression): Option[Expression] = {
    val baseFilters = ArrayBuffer[mutable.Map[String, Any]]()
    val others      = ArrayBuffer[Expression]()
    flattenChain(where, _.isInstanceOf[AndExpression], List.empty).foreach {
      conjunct =>
        baseFilterOf(scope, conjunct) match {
          case Some(probe) => baseFilters += probe
          case None        => others += conjunct
        }
    }
    if (baseFilters.nonEmpty) {
      aggregatePipeline.insert(0, Map("$match" -> (if (baseFilters.size == 1) baseFilters.head else mutable.Map[String, Any]("$and" -> baseFilters.toList))))
      whereStages += aggregatePipeline.head
      scope.shiftRowStage()
    }
    others.reduceLeftOption[Expression](
      (left, right) => new AndExpression(left, right)
    )
  }

  // the filter of a condition that only reads columns of the base table, None when it reads anything else
  private def baseFilterOf(scope: SelectScope, conjunct: Expression): Option[mutable.Map[String, Any]] = {
    var foreign                                  = false
    def basePath(expression: Expression): String = {
      val unwrapped = unwrapSingle(expression)
      rejectExpressionInWhere(unwrapped)
      unwrapped match {
        case c: Column =>
          val parts = scope
            .dottedHead(c.toString)
            .map(
              h => h._1 :: h._2
            )
            .getOrElse(scope.stripBaseSchema(splitName(c.toString).map(unquoteName)))
          if (
            parts.size > 1 && parts.head.equalsIgnoreCase(alias.get) && !parts.exists(
              part => part.isEmpty || part.startsWith("$")
            )
          ) parts.tail.mkString(".")
          else {
            foreign = true
            ""
          }
        case _ =>
          foreign = true
          ""
      }
    }
    val probe = mutable.Map[String, Any]()
    parseWhere(conjunct, probe, List.empty, basePath)
    if (foreign) None else Some(probe)
  }

  // an aggregate function as $group accumulator, plus the value computed from the collected set for DISTINCT (SQL: NULL is no value):
  // count(*) / count(1) count rows, count(x) the rows where x is not NULL, sum/avg/min/max/... are the accumulator of the same name
  private def accumulator(f: net.sf.jsqlparser.expression.Function, field: String, columnPath: Column => String): (Any, Option[Any]) = {
    val name                        = f.getName.toLowerCase(java.util.Locale.ROOT)
    val arguments: List[Expression] = Option(f.getParameters)
      .map(
        _.asScala.toList.map(
          e => unwrapSingle(e)
        )
      )
      .getOrElse(List.empty)
    arguments match {
      case Nil if name == "count" && !f.isDistinct                                                         => (Map("$sum" -> 1), None)
      case List(a) if name == "count" && !f.isDistinct && (a.toString == "*" || a.isInstanceOf[LongValue]) =>
        (Map("$sum" -> 1), None)
      case List(c: Column) =>
        val path = "$" + columnPath(c)
        if (f.isDistinct && name != "min" && name != "max") {
          val values = Map("$filter" -> Map("input" -> ("$" + field), "cond" -> Map("$ne" -> List("$$this", null))))
          val value  = name match {
            case "count"       => Map("$size" -> values)
            case "sum" | "avg" => Map(AggregateAccumulators(name) -> values)
            case _             => throw new IllegalArgumentException(s"DISTINCT is not supported in the aggregate function '$f'")
          }
          (Map("$addToSet" -> path), Some(value))
        }
        else if (name == "count") {
          (Map("$sum" -> Map("$cond" -> List(Map("$eq" -> List(Map("$ifNull" -> List(path, null)), null)), 0, 1))), None)
        }
        else {
          (Map(AggregateAccumulators(name) -> path), None)
        }
      case _ => throw new IllegalArgumentException(s"aggregate function '$f' needs a column as argument")
    }
  }

  // the $group stage (and the stages around it) of GROUP BY, DISTINCT and aggregate functions
  private def addGroupStages(shape: SelectShape): Unit =
    if (shape.grouped) {
      rejectUngroupedItems(shape)
      val groupStages = groupStagesOf(shape)
      if (shape.singleRow && (shape.scope.plainSelect.getHaving != null || shape.computedExpressions.nonEmpty)) {
        // HAVING without GROUP BY: an empty input is one group of the empty aggregate (count 0, every other aggregate NULL) that
        // the HAVING condition decides about; $facet always outputs one document, so the group falls back to that row.
        // The same for a function or arithmetic expression over aggregates (`coalesce(max(age), 0)`, `count(*) * 2`): it is computed on the empty aggregate
        val emptyAggregate = ListMap.from(
          shape.aggregates.map(
            f => shape.aggregateField(f) -> (if (f.getName.equalsIgnoreCase("count")) 0 else null)
          )
        )
        aggregatePipeline += Map("$facet" -> Map("g" -> groupStages))
        aggregatePipeline += Map("$unwind" -> Map("path" -> "$g", "preserveNullAndEmptyArrays" -> true))
        aggregatePipeline += Map("$replaceRoot" -> Map("newRoot" -> Map("$ifNull" -> List("$g", Map("$literal" -> emptyAggregate)))))
      }
      else {
        groupStages.foreach(
          stage => aggregatePipeline += stage
        )
      }
    }

  private def rejectUngroupedItems(shape: SelectShape): Unit =
    shape.scope.selectItems.foreach {
      se =>
        itemExpression(se) match {
          case c: Column =>
            if (shape.groupKeyOf(c).isEmpty) {
              throw new IllegalArgumentException(s"column '$c' must be in GROUP BY or inside an aggregate function")
            }
          case e if isAggregateFunction(e) =>
          // functions and arithmetic are checked when they are computed
          case e if isComputedExpression(e) =>
          case other                        =>
            throw new IllegalArgumentException(s"expression '$other' is not supported with GROUP BY, DISTINCT or aggregate functions")
        }
    }

  private def groupStagesOf(shape: SelectShape): List[Map[String, Any]] = {
    val computed = shape.aggregates.map(
      f => shape.aggregateField(f) -> accumulator(f, shape.aggregateField(f), c => shape.scope.columnPath(c))
    )
    val accumulators = computed.map {
      case (field, (acc, _)) => field -> acc
    }
    val groupId = ListMap.from(shape.groupKeys.map {
      case (field, path) => field -> ("$" + path)
    })
    val firsts = shape.groupKeys.map {
      case (field, path) => field -> Map("$first" -> ("$" + path))
    }
    val groupMap       = ListMap[String, Any]("_id" -> groupId) ++ accumulators ++ firsts
    val distinctValues = computed.collect {
      case (field, (_, Some(value))) => field -> value
    }
    List(Map[String, Any]("$group" -> groupMap)) ++ (if (distinctValues.nonEmpty) List(Map[String, Any]("$addFields" -> ListMap.from(distinctValues))) else Nil)
  }

  // functions and arithmetic: columns are the resolved path before $group, with $group only a group key (a column outside GROUP BY is
  // not defined for the group), an aggregate function is its accumulator field
  private def buildComputedStage(shape: SelectShape): Option[Map[String, Any]] =
    if (shape.computedExpressions.isEmpty) None
    else {
      val stage = shape.computedExpressions.map {
        item =>
          // a number, a boolean or NULL as the whole expression is a literal ($addFields takes a text as a field path)
          val expression = selectCalc(item, c => computedColumnPath(shape, item, c), f => shape.aggregateField(f)).expression match {
            case value if value == null || value.isInstanceOf[Number] || value.isInstanceOf[Boolean] => Map("$literal" -> value)
            case other                                                                               => other
          }
          shape.computedFields(expressionKey(item)) -> expression
      }
      Some(Map("$addFields" -> ListMap.from(stage)))
    }

  private def computedColumnPath(shape: SelectShape, item: Expression, c: Column): String = {
    if (shape.grouped) {
      "$" + shape.groupKeyOf(c).getOrElse(selectReject(s"'$item' uses the column '$c' which is not in GROUP BY"))
    }
    else {
      val path = shape.scope.columnPath(c)
      // a numeric part is no array index in an aggregation expression
      if (
        path
          .split('.')
          .exists(
            part =>
              part.nonEmpty && part.forall(
                ch => ch >= '0' && ch <= '9'
              )
          )
      ) {
        selectReject("an array index is not supported in a column of a function or arithmetic in the select list")
      }
      "$" + path
    }
  }

  private def addHavingStage(shape: SelectShape): Unit =
    Option(shape.scope.plainSelect.getHaving()).foreach {
      having =>
        val filterQuery = mutable.Map[String, Any]()
        parseWhere(having, filterQuery, List.empty, shape.orderPath)
        aggregatePipeline += Map("$match" -> filterQuery)
    }

  // DISTINCT with GROUP BY and aggregates: the rows are grouped by every GROUP BY column first, then the rows that are equal
  // in all selected output fields collapse (without aggregates the selected GROUP BY columns are the keys, see keyExpressions)
  private def addDistinctRegroup(shape: SelectShape): Unit =
    if (
      shape.scope.maybeDistinct.nonEmpty && shape.maybeGroupByElement.nonEmpty && shape.scope.selectItems.exists(
        se => isFunction(itemExpression(se))
      )
    ) {
      val fields = shape.scope.selectItems.toList.map(shape.outputPath).distinct
      aggregatePipeline += Map(
        "$group" -> (ListMap[String, Any](
          "_id" -> ListMap.from(
            fields.map(
              f => f -> ("$" + f)
            )
          )
        ) ++ fields.map(
          f => f -> Map("$first" -> ("$" + f))
        ))
      )
    }

  private def addSortStage(shape: SelectShape): Unit =
    Option(shape.scope.plainSelect.getOrderByElements).foreach {
      orderBy =>
        if (shape.scope.maybeDistinct.nonEmpty) {
          orderBy.asScala
            .map(_.getExpression)
            .find(
              e => !shape.selected(shape.aliasTarget(e))
            )
            .foreach {
              e => throw new IllegalArgumentException(s"ORDER BY with DISTINCT needs a selected column, '$e' is not selected")
            }
        }
        val elements = if (shape.singleRow) List.empty else orderBy.asScala.toList
        // a column, an aggregate function, a function or arithmetic expression (computed) or a literal; everything else would sort by no field
        shape.orderTargets.foreach {
          case _: Column                                              => ()
          case e if isComputedExpression(e) || isAggregateFunction(e) => ()
          case other                                                  => selectReject(s"${constructName(other)} is not supported in ORDER BY")
        }
        val keys = elements.map(
          e => shape.orderPath(e.getExpression) -> (if (e.isAsc) 1 else -1)
        )
        // in ORDER BY order, the first occurrence of a field decides
        if (keys.nonEmpty) aggregatePipeline += Map("$sort" -> ListMap.from(keys.distinctBy(_._1)))
    }

  // the output labels of the select list for the JDBC layer
  private def recordSelectColumns(scope: SelectScope): Unit = {
    val seenLabels = mutable.Map[String, String]()
    scope.selectItems.foreach {
      case se: SelectItem[?] =>
        val expression = se.getExpression.toString
        if (isStar(se)) {
          selectColumns += expression
        }
        else {
          val label = scope.labelOfItem(se)
          // the same resolved column twice is one column, different columns with the same label are ambiguous
          val source = itemExpression(se) match {
            case c: Column => scope.columnPath(c)
            case other     => expressionKey(other)
          }
          seenLabels.get(label.toLowerCase(Locale.ROOT)).filterNot(_ == source).foreach {
            _ => throw new IllegalArgumentException(s"ambiguous column '$label', use an alias")
          }
          seenLabels += label.toLowerCase(Locale.ROOT) -> source
          itemExpression(se) match {
            case f: net.sf.jsqlparser.expression.Function if f.getName.equalsIgnoreCase("count") => countLabels += label
            case _                                                                               =>
          }
          selectColumns += label
        }
    }
  }

  // a select list with `*` or `t.*` is built in select order, a later item wins over an earlier field of the same name;
  // `*` expands every table of the FROM clause in order
  private def addStarProjection(shape: SelectShape): Unit = {
    val scope = shape.scope
    val parts = scope.selectItems.zipWithIndex.flatMap {
      case (se: SelectItem[?], index) =>
        val expression = se.getExpression.toString
        if (expression == "*") (alias.getOrElse(scope.baseTableName) :: scope.joinNames.toList).map(scope.expandTable)
        else if (expression.endsWith(".*")) List(scope.expandTable(expression.substring(0, expression.length - 2)))
        else {
          if (!se.getExpression.isInstanceOf[Column]) {
            throw new IllegalArgumentException(s"expression '$expression' next to * is not supported, select columns or aliased columns only")
          }
          val label = selectColumns(index)
          if (label.contains(".")) {
            throw new IllegalArgumentException(s"column '$label' next to * needs an alias (the label must not contain a dot)")
          }
          List(Map(label -> ("$" + shape.outputPath(se))))
        }
    }
    aggregatePipeline += Map("$replaceWith" -> Map("$mergeObjects" -> parts.toList))
    // the fields of an ORDER BY expression are no part of the output (`select * from people order by lower(name)`)
    if (shape.computedFields.nonEmpty)
      aggregatePipeline += Map(
        "$project" -> ListMap.from(
          shape.computedFields.values.toList.sorted.map(
            f => f -> 0
          )
        )
      )
  }

  // the $project of the selected columns; a column that is read from another path than its label is copied to the label first
  private def addColumnProjection(shape: SelectShape): Unit = {
    val scope = shape.scope
    if (scope.selectItems.nonEmpty && !scope.hasAllColumns) {
      // a single table with an alias is read without the alias stage up to here; the select list is built on the row document `{alias: <row>}`
      // (as before), so labels, nested fields and values of the result stay the same
      if (shape.aliasRow) {
        val aliasDocument = Map[String, Any](alias.get -> "$$CURRENT") ++ shape.computedFields.values.toList.sorted.map(
          f => f -> ("$" + f)
        )
        aggregatePipeline += Map("$replaceWith" -> aliasDocument)
        // addAliasMerge reads the aliases of the scope: this one belongs to the merged row too
        scope.addAlias(alias.get)
      }
      val fields: Map[String, Any] = scope.selectItems.toList
        .filter(shape.copied)
        .map(
          se => scope.labelOfItem(se) -> ("$" + shape.selectPath(se))
        )
        .toMap

      if (fields.nonEmpty) {
        aggregatePipeline += Map("$addFields" -> fields)
      }
      aggregatePipeline += Map(
        "$project" -> scope.selectItems.toList
          .map(
            se => (if (shape.copied(se)) scope.labelOfItem(se) else shape.selectPath(se)) -> 1
          )
          .toMap
      )
    }
  }

  // merges the sub-documents of the aliases and tables into the row
  private def addAliasMerge(scope: SelectScope): Unit =
    if (scope.aliasNames.nonEmpty && !scope.hasAllColumns) {
      scope.addAlias(if (scope.flatAlias) "$$CURRENT" else "$$ROOT")
      aggregatePipeline += Map(
        "$replaceWith" -> Map(
          "$mergeObjects" -> scope.aliasNames.map(
            string => if (string.startsWith("$")) string else "$" + string
          )
        )
      )
      // the sub-document of a dotted alias is stored under its internal name: it is renamed to the alias as written (a missing field stays missing)
      val internalAliases = scope.aliasNames.distinct.filter(scope.aliasOfInternal.contains)
      if (internalAliases.nonEmpty)
        aggregatePipeline += renameStage(
          internalAliases.map(
            internal => internal -> scope.aliasOfInternal(internal)
          )
        )
    }

  // the internal field of a label with a dot is renamed to the label inside the pipeline (MongoDB 4.4 compatible, a missing field stays missing)
  private def addLabelRename(shape: SelectShape): Unit =
    if (shape.flatLabels.nonEmpty) {
      // a case variant of the same aggregate or expression shares the internal field and label: only the first is kept
      aggregatePipeline += renameStage(
        shape.flatLabels
          .map(
            se => shape.outputPath(se) -> shape.scope.labelOfItem(se)
          )
          .distinctBy(
            pair => (pair._1, pair._2.toLowerCase(Locale.ROOT))
          )
      )
    }

  // The names of FROM and JOIN of one SELECT and the column resolver of its clauses. The parse tree is never changed.
  final private class SelectScope(val plainSelect: PlainSelect, list: SelectList) {
    val selectItems: scala.collection.Seq[SelectItem[?]] = list.items
    val maybeDistinct                                    = list.distinct
    val hasJoins: Boolean                                = Option(plainSelect.getJoins).exists(!_.isEmpty)
    val hasAllColumns: Boolean                           = selectItems.exists(
      i => isAllColumns(i)
    )
    // a single table with an alias reads the document itself: `p.age` is `age` and there is no alias stage, so a leading $match can use an index
    val flatAlias: Boolean = plainSelect.getFromItem.getAlias != null && !hasJoins
    // true when the base table has an alias; an unaliased one is addressed by its table name
    val baseAliased: Boolean = plainSelect.getFromItem.getAlias != null
    val baseTableName        = unquoteName(sqlTable.getName.trim)
    // the parts of the qualified name of an unaliased base table (`db.people`): the full name is a qualifier like the table name
    val baseFullParts             = if (baseAliased) List.empty[String] else splitName(sqlTable.getFullyQualifiedName).map(unquoteName)
    private val aliasBuffer       = ArrayBuffer[String]()
    private val matchedJoinBuffer = ArrayBuffer[Expression]()
    private val joinBuffer        = ArrayBuffer[String]()
    // table names that have an alias are no qualifiers any more
    private val aliasedTableBuffer = ArrayBuffer[String]()
    if (baseAliased) aliasedTableBuffer += baseTableName
    private var mergedRowUsed = false
    private var rowStage      = 0

    // the sub-documents that addAliasMerge merges into the row, in the order they were added
    def aliasNames: List[String]        = aliasBuffer.toList
    def hasAlias(name: String): Boolean = aliasBuffer.contains(name)
    def addAlias(name: String): Unit    = aliasBuffer += name

    def joinNames: List[String]         = joinBuffer.toList
    def addJoinName(name: String): Unit = joinBuffer += name

    def addAliasedTable(name: String): Unit = aliasedTableBuffer += name

    def matchedJoinStatements: List[Expression]            = matchedJoinBuffer.toList
    def addMatchedJoins(statements: Seq[Expression]): Unit = matchedJoinBuffer ++= statements

    // set while resolving a column (resolveColumn) that reads the merged row of a join
    def usesMergedRow: Boolean = mergedRowUsed

    // the pipeline index of the merged row stage: after the join stages, before the WHERE stages
    def rowStageIndex: Int   = rowStage
    def markRowStage(): Unit = rowStage = aggregatePipeline.size
    // a stage inserted in front of it moves it
    def shiftRowStage(): Unit = rowStage += 1

    // An alias with a dot ("a.b") cannot be a field name of the pipeline (it would be the nested path a -> b): it is mapped to an internal name
    // without a dot, deterministic and different from every other alias and table name of the query. The result rows keep the alias as written.
    // The parse tree is not changed: the column names are mapped when they are resolved (dottedHead).
    private val fromItems     = plainSelect.getFromItem :: Option(plainSelect.getJoins).map(_.asScala.toList.map(_.getFromItem)).getOrElse(List.empty)
    private val declaredNames = fromItems.flatMap(
      item =>
        Option(item.getAlias)
          .map(
            a => unquoteName(a.getName)
          )
          .toList ++ (item match {
          case t: Table => List(unquoteName(t.getName.trim))
          case _        => List.empty
        })
    )
    val dottedAliases: Map[String, String] = {
      val taken = mutable.Set[String]() ++ declaredNames.map(_.toLowerCase(Locale.ROOT))
      fromItems
        .flatMap(
          item =>
            Option(item.getAlias).map(
              a => unquoteName(a.getName)
            )
        )
        .filter(_.contains('.'))
        .distinct
        .map {
          name =>
            var candidate = name.replace('.', '\u2024')
            while (taken.contains(candidate.toLowerCase(Locale.ROOT))) candidate += "\u2024"
            taken += candidate.toLowerCase(Locale.ROOT)
            name -> candidate
        }
        .toMap
    }
    // the internal name of a dotted alias is renamed back to the alias in the result rows (see the end of the pipeline)
    val aliasOfInternal: Map[String, String] = dottedAliases.map(_.swap)

    // the tables and aliases a column can be qualified by: the base table and the joined tables; a def, the join names grow while the joins are added
    def qualifiers: List[String] =
      ((if (baseFullParts.size > 1) List(baseFullParts.mkString(".")) else List.empty[String]) ++ alias.toList ++ List(baseTableName) ++ joinNames)
        .filter(_.nonEmpty)

    def safeAlias(name: String): String =
      dottedAliases.getOrElse(name, dottedAliases.find(_._1.equalsIgnoreCase(name)).map(_._2).getOrElse(name))

    // jsqlparser splits a quoted name with a dot into its parts ("a.b".name arrives as "a"."b".name), so a column that starts with the parts of a declared
    // dotted alias (compared unquoted and ignoring case, the longest alias first) belongs to that alias: the parts are then the internal name and the rest.
    // While such an alias is declared, a.b.name and "a.b".name are the same column and a nested path a.b.name of the document is not reachable.
    def dottedHead(name: String): Option[(String, List[String])] =
      if (dottedAliases.isEmpty) None
      else {
        val text = unquoteParts(name)
        dottedAliases.toList
          .sortBy(-_._1.length)
          .find(
            entry => text.length > entry._1.length + 1 && text.regionMatches(true, 0, entry._1 + ".", 0, entry._1.length + 1)
          )
          .map(
            entry => (entry._2, text.substring(entry._1.length + 1).split("\\.", -1).toList)
          )
      }

    // the qualifier of `"a.b".*` (it arrives as "a"."b") is a dotted alias when its parts are the alias text
    def qualifierAlias(qualifier: String): String = {
      val text = unquoteParts(qualifier)
      dottedAliases.find(_._1.equalsIgnoreCase(text)).map(_._2).getOrElse(unquoteName(qualifier))
    }

    def stripBaseSchema(parts: List[String]): List[String] =
      if (
        baseFullParts.size > 1 && parts.size > baseFullParts.size && parts
          .zip(baseFullParts)
          .forall(
            p => p._1.equalsIgnoreCase(p._2)
          )
      ) baseTableName :: parts.drop(baseFullParts.size)
      else parts

    // a part that is empty or starts with $ would be an operator or a variable in a field path
    def rejectInvalidParts(parts: List[String]): Unit =
      if (
        parts.exists(
          part => part.isEmpty || part.startsWith("$")
        )
      ) {
        concatReject(s"the column <${parts.mkString(".")}> is not a valid field path")
      }

    // the field of a column qualified by a table (quotes removed, qualifier matched ignoring case): "j""k".pid is pid for the table j"k
    def fieldOf(c: Column, table: String): Option[String] = {
      val fieldParts = dottedHead(c.getFullyQualifiedName)
        .map(
          h => h._1 :: h._2
        )
        .getOrElse(stripBaseSchema(splitName(c.getFullyQualifiedName).map(unquoteName)))
      rejectInvalidParts(fieldParts)
      val text = fieldParts.mkString(".")
      if (text.length > table.length + 1 && text.regionMatches(true, 0, table + ".", 0, table.length + 1)) Some(text.substring(table.length + 1))
      else None
    }

    // The column resolver of every clause (select list, ON, WHERE, GROUP BY, aggregate arguments, HAVING, ORDER BY).
    // Returns the document path before any $group and whether the column was qualified by a table or alias.
    // - single table without alias: the row is the document, `people.col` and `col` are `col`
    // - alias or join: every table is nested under its alias (or table name); `t.col` is `t.col`,
    //   an unqualified `col` is `alias.col` for a single table and the merged row of all tables in FROM order
    //   (a later table wins on the same field name, like `*`) for a join
    // - a dotted name whose prefix is no table or alias is a nested field (`address.city`)
    // - a table name used after it got an alias is an error
    def resolveColumn(name: String, tables: Seq[String]): (String, Boolean) = {
      // every part is unquoted ("people".name, "address"."city"); only the first part is compared with a table or alias
      val parts = dottedHead(name)
        .map(
          h => h._1 :: h._2
        )
        .getOrElse(stripBaseSchema(splitName(name).map(unquoteName)))
      rejectInvalidParts(parts)
      val dot       = parts.size > 1
      val qualifier = if (dot) parts.head else ""
      val rest      = parts.tail.mkString(".")
      val plain     = parts.mkString(".")
      tables.find(_.equalsIgnoreCase(qualifier)) match {
        case Some(table) => (if (flatAlias) rest else table + "." + rest, true)
        case None        =>
          if (dot && alias.isEmpty && qualifier.equalsIgnoreCase(baseTableName)) (rest, true)
          else if (dot && aliasedTableBuffer.exists(_.equalsIgnoreCase(qualifier))) throw new IllegalArgumentException(s"unknown table or alias $qualifier")
          else if (alias.isEmpty) (plain, false)
          else if (flatAlias) (plain, false)
          else if (joinBuffer.isEmpty) (alias.get + "." + plain, false)
          else {
            mergedRowUsed = true
            (MergedRowField + "." + plain, false)
          }
      }
    }

    def columnPath(expression: Expression): String =
      expression match {
        case c: Column => resolveColumn(c.toString, alias.toList ++ joinNames)._1
        case other     => other.toString
      }

    // a function on the left side of a WHERE comparison would be a field named like the call and match nothing
    def wherePath(expression: Expression): String = {
      val unwrapped = unwrapSingle(expression)
      rejectExpressionInWhere(unwrapped)
      columnPath(unwrapped)
    }

    def labelOf(expression: Expression): String =
      if (expression.isInstanceOf[Column])
        dottedHead(expression.toString).map(_._2.mkString(".")).getOrElse(selectLabel(unquoteParts(expression.toString), qualifiers))
      else expression.toString

    def labelOfItem(se: SelectItem[?]): String = Option(se.getAlias)
      .map(
        a => unquoteName(a.getName)
      )
      .getOrElse(labelOf(itemExpression(se)))

    // `t.*` expands to the fields of t only: the nested document of the base alias or the joined collection
    def expandTable(qualifier: String): Any = {
      val joined = (alias.toList ++ joinNames).find(_.equalsIgnoreCase(qualifierAlias(qualifier)))
      joined match {
        case Some(_) if flatAlias => "$$CURRENT"
        case Some(name)           => "$" + name
        case None                 =>
          if (qualifierAlias(qualifier).equalsIgnoreCase(baseTableName) && alias.isEmpty) "$$ROOT"
          else throw new IllegalArgumentException(s"unknown table or alias $qualifier in select list")
      }
    }
  }

  // What a SELECT does with its rows: grouping keys, aggregates, computed fields and the paths of the output columns.
  // The constructor runs the checks of the select list, GROUP BY, ORDER BY and aggregates in this order; it changes no state of the planner.
  final private class SelectShape(val scope: SelectScope) {
    import scope.columnPath
    import scope.hasAllColumns
    import scope.labelOf
    import scope.maybeDistinct
    import scope.plainSelect
    import scope.selectItems

    val maybeGroupByElement = Option(plainSelect.getGroupBy)
    // GROUP BY, DISTINCT (grouped by the selected columns) and aggregate functions without GROUP BY group the rows
    val grouped: Boolean = maybeGroupByElement.nonEmpty || maybeDistinct.nonEmpty || keepOneDocument || plainSelect.getHaving != null
    // no fallback row in the JDBC statement: a HAVING decides about the single group of an aggregate query (see the $facet in addGroupStages)
    val groupsByColumns: Boolean = maybeGroupByElement.nonEmpty || maybeDistinct.nonEmpty || plainSelect.getHaving != null
    // an aggregate without GROUP BY and DISTINCT returns at most one row: its whole ORDER BY cannot change the order and is
    // ignored (as in 3.3.7), whatever it contains; HAVING is still validated
    val singleRow: Boolean = maybeGroupByElement.isEmpty && maybeDistinct.isEmpty && grouped
    rejectInvalidSelectList()

    // the keys: the GROUP BY columns, with DISTINCT the selected columns (DISTINCT with GROUP BY and without aggregates:
    // the selected GROUP BY columns, so an unselected GROUP BY column does not split the rows)
    val selectedColumns = selectItems.toList.map(itemExpression).filterNot(isFunction).distinctBy(columnPath)
    rejectGroupByNonColumns()
    val keyExpressions: List[Expression] = keyExpressionsOf()
    // group key field after $group -> resolved path before $group; a key keeps its plain name unless that name
    // is used by another key, contains a dot or is `_id`, then it gets a generated field name
    val groupKeys: List[(String, String)] = {
      val labels = keyExpressions.map(labelOf)
      keyExpressions.zip(labels).zipWithIndex.map {
        case ((g, label), i) =>
          val plain = label != "_id" && !label.contains('.') && labels.count(_.equalsIgnoreCase(label)) == 1
          (if (plain) label else s"$GroupKeyPrefix$i") -> columnPath(g)
      }
    }
    // ORDER BY and HAVING: a select alias names its item (the output column wins over a source column of the same name)
    val selectAliases: Map[String, Expression] =
      selectItems.toList
        .flatMap(
          se =>
            Option(se.getAlias).map(
              a => unquoteName(a.getName).toLowerCase(Locale.ROOT) -> itemExpression(se)
            )
        )
        .toMap
    // The functions and the arithmetic of the select list are computed in one $addFields stage (after $group): every distinct
    // expression gets an internal field, the output column is a copy of it under its label. A function or arithmetic expression of
    // ORDER BY that is not selected is computed too (the final $project drops its field); the same expression (by its normalized text) is one field.
    val orderTargets: List[Expression] =
      Option(plainSelect.getOrderByElements)
        .filterNot(
          _ => singleRow
        )
        .map(_.asScala.toList)
        .getOrElse(List.empty)
        .map(
          e => aliasTarget(e.getExpression)
        )
    rejectOrderByLiterals()
    val computedExpressions: List[Expression] =
      (selectItems.toList.map(itemExpression).filter(isComputedExpression) ++ orderTargets.filter(isOrderComputed)).distinctBy(expressionKey)
    val computedFields: Map[String, String] = computedExpressions.zipWithIndex.map {
      case (e, i) => expressionKey(e) -> s"$ComputedPrefix$i"
    }.toMap
    // every aggregate of the query (select list, HAVING, ORDER BY), matched by its text with lower case function names (the column names keep their case); its field after $group
    // is its text, or a generated name when the text contains a dot (not allowed in a field name)
    val aggregates: List[net.sf.jsqlparser.expression.Function] =
      if (!grouped) List.empty
      else
        (selectItems.toList.map(itemExpression).flatMap(aggregatesIn) ++ orderTargets.filter(isOrderComputed).flatMap(aggregatesIn) ++
          (Option(plainSelect.getHaving).toList.flatMap(functionsIn) ++ orderTargets).collect {
            // a selected function or arithmetic expression (also by its alias) is computed, not an aggregate
            case f: net.sf.jsqlparser.expression.Function if computedField(f).isEmpty => f
          }).distinctBy(expressionKey)
    // only aggregate functions can be evaluated after grouping, other functions of HAVING and ORDER BY (lower(name), ...) are rejected
    aggregates
      .find(
        f => !AggregateAccumulators.contains(f.getName.toLowerCase(java.util.Locale.ROOT))
      )
      .foreach {
        f =>
          throw new IllegalArgumentException(
            s"function '$f' is not an aggregate function and is not supported with GROUP BY, DISTINCT, HAVING or aggregate functions"
          )
      }
    val aggregateFields: Map[String, String] = aggregates.zipWithIndex.map {
      case (f, i) => expressionKey(f) -> (if (f.toString.contains(".")) s"$AggregatePrefix$i" else f.toString)
    }.toMap
    // an aggregate label with a dot (`sum(p.age)`) cannot be a field name of $addFields / $project: the row holds it under its
    // internal field, which the rename stage renames to the label
    lazy val flatLabels: List[SelectItem[?]] = selectItems.toList.filter(flatLabel)

    private def rejectInvalidSelectList(): Unit = {
      if (grouped && hasAllColumns) {
        selectItems
          .find(
            se => !isStar(se) && !se.getExpression.isInstanceOf[Column]
          )
          .foreach {
            se => throw new IllegalArgumentException(s"expression '${se.getExpression}' next to * is not supported, select columns or aliased columns only")
          }
        throw new IllegalArgumentException("* cannot be combined with GROUP BY, DISTINCT or aggregate functions")
      }
      // without grouping every item is a column, a function or arithmetic expression, or a literal (the grouped items are checked in addGroupStages)
      if (!grouped) {
        selectItems.filterNot(isStar(_)).foreach {
          se =>
            itemExpression(se) match {
              case _: Column                    => ()
              case e if isComputedExpression(e) => ()
              case other                        => selectReject(s"${constructName(other)} is not supported in the select list")
            }
        }
      }
    }

    private def rejectGroupByNonColumns(): Unit =
      maybeGroupByElement.foreach {
        groupBy =>
          groupBy.getGroupByExpressionList.asScala.toList
            .map(
              e => unwrapSingle(e)
            )
            .foreach {
              case _: Column              => ()
              case e if isLiteralValue(e) => selectReject("positions and literals are not supported in GROUP BY, group by a column")
              case _                      => selectReject("expressions in GROUP BY are not supported, group by a column")
            }
      }

    private def keyExpressionsOf(): List[Expression] =
      maybeGroupByElement.map(
        _.getGroupByExpressionList.asScala.toList.map(
          e => unwrapSingle(e)
        )
      ) match {
        case Some(groupBy)
            if maybeDistinct.nonEmpty && !selectItems.exists(
              se => isFunction(itemExpression(se))
            ) =>
          selectedColumns.foreach {
            c =>
              if (
                !groupBy.exists(
                  g => columnPath(g) == columnPath(c)
                )
              ) {
                throw new IllegalArgumentException(s"column '$c' must be in GROUP BY or inside an aggregate function")
              }
          }
          selectedColumns
        case Some(groupBy)                  => groupBy
        case None if maybeDistinct.nonEmpty => selectedColumns
        case None                           => List.empty
      }

    // a position (ORDER BY 1) or a literal (also NULL) sorts by no field: it is rejected instead of ignored (also when the ORDER BY of an aggregate query is not used);
    // the raw element is checked, a label that stands for a literal (SELECT 'x' AS k ... ORDER BY k) is a column
    private def rejectOrderByLiterals(): Unit = {
      Option(plainSelect.getOrderByElements)
        .map(_.asScala.toList)
        .getOrElse(List.empty)
        .map(
          e => unwrapSingle(e.getExpression)
        )
        .find(
          e => isLiteralValue(e) || isSignedNumber(e)
        )
        .foreach {
          _ => selectReject("positions and literals are not supported in ORDER BY, order by a column")
        }
      // an aggregate needs a group: without grouping it would sort by a field named like the call
      orderTargets
        .find(
          e => aggregatesIn(e).nonEmpty
        )
        .foreach {
          e => if (!grouped) selectReject(s"an aggregate function in ORDER BY needs GROUP BY or an aggregate select list, '$e' is not supported here")
        }
    }

    // the field of a group key after $group: a column is matched by its resolved path
    def groupKeyOf(expression: Expression): Option[String] =
      expression match {
        case c: Column if groupKeys.nonEmpty =>
          val path = columnPath(c)
          groupKeys.find(_._2 == path).map(_._1)
        case _ => None
      }

    def aliasTarget(expression: Expression): Expression =
      unwrapSingle(expression) match {
        // the parser splits a dot inside quotes ("p.q" is the qualified column p.q), so a column with a dot is never an alias
        case c: Column if !c.toString.contains(".") => selectAliases.getOrElse(unquoteName(c.toString).toLowerCase(Locale.ROOT), c)
        case other                                  => other
      }

    def computedField(expression: Expression): Option[String] =
      if (isComputedExpression(expression)) computedFields.get(expressionKey(expression)) else None

    // the aggregate functions of a HAVING condition
    def functionsIn(expression: Expression): List[net.sf.jsqlparser.expression.Function] =
      aliasTarget(expression) match {
        case f: net.sf.jsqlparser.expression.Function if isConcat(f) =>
          Option(f.getParameters)
            .map(_.asScala.toList.map(_.asInstanceOf[Expression]))
            .getOrElse(List.empty)
            .flatMap(
              a => functionsIn(a)
            )
        case f: net.sf.jsqlparser.expression.Function => List(f)
        case b: BinaryExpression                      => functionsIn(b.getLeftExpression) ++ functionsIn(b.getRightExpression)
        case n: NotExpression                         => functionsIn(n.getExpression)
        case b: Between                               => functionsIn(b.getLeftExpression)
        case i: InExpression                          => functionsIn(i.getLeftExpression)
        case i: IsNullExpression                      => functionsIn(i.getLeftExpression)
        case p: ParenthesedExpressionList[?]          =>
          p.asScala.toList.flatMap(
            e => functionsIn(e)
          )
        case _ => List.empty
      }

    def aggregateField(expression: Expression): String = aggregateFields.getOrElse(expressionKey(expression), expression.toString)

    // the field of a group key or an aggregate after $group
    def groupedField(expression: Expression): Option[String] =
      groupKeyOf(expression).orElse(if (isAggregateFunction(expression)) Some(aggregateField(expression)) else None)

    def outputPath(se: SelectItem[?]): String =
      computedField(itemExpression(se)).getOrElse(
        if (grouped) groupedField(itemExpression(se)).getOrElse(columnPath(itemExpression(se))) else columnPath(itemExpression(se))
      )

    // before $group the resolved path, after $group the field of the group key or aggregate; a computed expression is its internal field
    def orderPath(expression: Expression): String = {
      val target = aliasTarget(expression)
      if (computedField(target).isDefined) computedField(target).get
      else if (grouped) {
        groupedField(target).getOrElse(
          throw new IllegalArgumentException(
            s"expression '$target' is not supported in ORDER BY or HAVING with GROUP BY, DISTINCT or aggregate functions, use a group column, an aggregate function or an alias"
          )
        )
      }
      else columnPath(target)
    }

    // with DISTINCT only the selected output exists after $group: ORDER BY must name a selected column, alias or aggregate (standard SQL)
    def selected(expression: Expression): Boolean =
      selectItems.exists {
        se =>
          (itemExpression(se), expression) match {
            case (c: Column, o: Column) => columnPath(c) == columnPath(o)
            case (item, o)              => isFunction(item) && expressionKey(item) == expressionKey(o)
          }
      }

    // with an alias or a join a column that names no table is read from its resolved path and copied to its label
    def rowResolved(expression: Expression): Boolean =
      alias.nonEmpty && !grouped && (expression match {
        case c: Column => !scope.resolveColumn(c.toString, alias.toList ++ scope.joinNames)._2
        case _         => false
      })

    def flatAggregateLabel(se: SelectItem[?]): Boolean =
      grouped && se.getAlias == null && isAggregateFunction(itemExpression(se)) && scope.labelOfItem(se).contains(".")

    // the label of a computed expression with a dot (also an alias) would create a nested document: its field is renamed like an aggregate
    def flatLabel(se: SelectItem[?]): Boolean = flatAggregateLabel(se) || (isComputedItem(se) && scope.labelOfItem(se).contains("."))

    // a column whose output field is not its label (alias, unqualified column of a nested row, renamed group key) is copied to the label
    def copied(se: SelectItem[?]): Boolean =
      !flatLabel(se) && (se.getAlias != null || isComputedItem(se) || rowResolved(itemExpression(se)) || (grouped && groupedField(itemExpression(se))
        .exists(_ != scope.labelOfItem(se))))

    // a single table with an alias is read without the alias stage up to here: its select list is built on the row document `{alias: <row>}`
    def aliasRow: Boolean = scope.flatAlias && !grouped

    def selectPath(se: SelectItem[?]): String =
      if (aliasRow && computedField(itemExpression(se)).isEmpty && itemExpression(se).isInstanceOf[Column]) alias.get + "." + outputPath(se)
      else outputPath(se)
  }

  private[sql] def findEqualStatements(getWhere: Expression) = {
    val equalStatements                                      = ArrayBuffer[EqualsTo]()
    def findEqualStatementsRec(expression: Expression): Unit = {
      expression match {
        case e: EqualsTo =>
          equalStatements += e
        case e: AndExpression =>
          findEqualStatementsRec(e.getLeftExpression)
          findEqualStatementsRec(e.getRightExpression)
        case e: ParenthesedExpressionList[?] if e.size == 1 =>
          findEqualStatementsRec(e.get(0))
        case _ =>
          ()
      }
    }
    findEqualStatementsRec(getWhere)
    equalStatements
  }
}
