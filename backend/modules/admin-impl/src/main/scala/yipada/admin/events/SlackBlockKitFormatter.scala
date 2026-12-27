package yipada.admin.events

import io.circe.Json
import io.circe.parser.parse
import io.circe.syntax.*
import yipada.admin.db.DeliveryTask

import java.time.ZoneOffset
import java.time.format.DateTimeFormatter

object SlackBlockKitFormatter {

  private val timestampFormatter: DateTimeFormatter =
    DateTimeFormatter.ofPattern("MMM d, yyyy 'at' h:mm a").withZone(ZoneOffset.UTC)

  private val MaxValueLength = 60
  private val MaxBlockText   = 2900

  private case class ChangeDescription(
      summary: Option[String],
      details: List[String],
  )

  def format(task: DeliveryTask, frontendUrl: Option[String] = None): Json = {
    val payload = parse(task.eventPayloadJson).getOrElse(Json.obj())
    val scope   = payload.hcursor.downField("scope")

    val entityCursor = payload.hcursor.downField("flag")

    val entityKey  = entityCursor.get[String]("key").toOption
    val entityName = entityCursor.get[String]("name").toOption
    val entityId   = entityCursor.get[Int]("id").toOption

    val actorName   = scope.downField("actor").get[String]("name").toOption.filter(_.nonEmpty)
    val projectName = scope.downField("project").get[String]("name").toOption
    val envName     = scope.downField("environment").get[String]("name").toOption

    val orgId     = scope.downField("org").get[Int]("id").toOption
    val projectId = scope.downField("project").get[Int]("id").toOption

    val eventLabel = eventTypeLabel(task.eventType)
    val emoji      = eventEmoji(task.eventType)
    val color      = eventColor(task.eventType, payload)
    val isDeleted  = task.eventType == "flag.deleted"
    val isPing     = task.eventType == "slack.ping"

    val blocks = List.newBuilder[Json]

    // First-line section: emoji + bold label + entity key/name
    val entityInfo = (entityKey, entityName) match {
      case (Some(key), Some(name)) if isDeleted => s"~`$key`  $name~"
      case (Some(key), Some(name))              => s"`$key`  $name"
      case (None, Some(name)) if isDeleted      => s"~$name~"
      case (None, Some(name))                   => s"*$name*"
      case (Some(key), _) if isDeleted          => s"~`$key`~"
      case (Some(key), _)                       => s"`$key`"
      case _                                    => ""
    }

    val envSuffix = if isRulesEvent(task.eventType) then envName.map(e => s"  in *$e*").getOrElse("") else ""

    val firstLine =
      if entityInfo.nonEmpty then s"$emoji *$eventLabel*  $entityInfo$envSuffix"
      else s"$emoji *$eventLabel*$envSuffix"

    blocks += Json.obj(
      "type" -> "section".asJson,
      "text" -> Json.obj(
        "type" -> "mrkdwn".asJson,
        "text" -> firstLine.asJson,
      ),
    )

    // Change description
    val changeDesc = describeChanges(task.eventType, payload)

    // Summary section (rules events only)
    changeDesc.summary.foreach { summary =>
      blocks += Json.obj(
        "type" -> "section".asJson,
        "text" -> Json.obj(
          "type" -> "mrkdwn".asJson,
          "text" -> summary.asJson,
        ),
      )
    }

    // Details section (truncated to fit Block Kit limit)
    if changeDesc.details.nonEmpty then {
      val fullText = changeDesc.details.mkString("\n")
      val text     =
        if fullText.length > MaxBlockText then fullText.take(MaxBlockText) + "\n_...truncated_"
        else fullText
      blocks += Json.obj(
        "type" -> "section".asJson,
        "text" -> Json.obj(
          "type" -> "mrkdwn".asJson,
          "text" -> text.asJson,
        ),
      )
    }

    // Context block (before actions)
    val contextParts = List.newBuilder[String]
    projectName.foreach(p => contextParts += p)
    if isRulesEvent(task.eventType) then envName.foreach(e => contextParts += e)
    actorName.foreach(a => contextParts += s"by $a")
    contextParts += timestampFormatter.format(task.occurredAt)

    blocks += Json.obj(
      "type"     -> "context".asJson,
      "elements" -> Json.arr(
        Json.obj(
          "type" -> "mrkdwn".asJson,
          "text" -> contextParts.result().mkString("  ·  ").asJson,
        )
      ),
    )

    // Actions button (conditionally) -- no button for deleted/ping events
    if !isDeleted && !isPing then
      for {
        url <- frontendUrl
        oid <- orgId
        pid <- projectId
        fid <- entityId
      } {
        val flagUrl = s"$url/orgs/$oid/projects/$pid/flags/$fid"
        val btnText = buttonText(task.eventType)
        val button  = Json.obj(
          "type" -> "button".asJson,
          "text" -> Json.obj(
            "type"  -> "plain_text".asJson,
            "text"  -> btnText.asJson,
            "emoji" -> true.asJson,
          ),
          "url" -> flagUrl.asJson,
        )
        val styledButton = buttonStyle(task.eventType) match {
          case Some(style) => button.deepMerge(Json.obj("style" -> style.asJson))
          case None        => button
        }
        blocks += Json.obj(
          "type"     -> "actions".asJson,
          "elements" -> Json.arr(styledButton),
        )
      }

    val fallbackKey = entityKey.orElse(entityName)
    val fallback    = buildFallback(eventLabel, fallbackKey, envName, actorName)

    Json.obj(
      "attachments" -> Json.arr(
        Json.obj(
          "color"    -> color.asJson,
          "fallback" -> fallback.asJson,
          "blocks"   -> Json.fromValues(blocks.result()),
        )
      )
    )
  }

  private def eventTypeLabel(eventType: String): String =
    eventType match {
      case "flag.created"       => "Flag created"
      case "flag.updated"       => "Flag updated"
      case "flag.deleted"       => "Flag archived"
      case "flag.rules.created" => "Targeting updated"
      case "flag.rules.updated" => "Targeting updated"
      case "slack.ping"         => "Test message"
      case other                => other.replace(".", " ").split(" ").map(_.capitalize).mkString(" ")
    }

  private def eventEmoji(eventType: String): String =
    eventType match {
      case "flag.created"       => ":white_check_mark:"
      case "flag.updated"       => ":pencil2:"
      case "flag.deleted"       => ":file_cabinet:"
      case "flag.rules.created" => ":dart:"
      case "flag.rules.updated" => ":dart:"
      case "slack.ping"         => ":wave:"
      case _                    => ":gear:"
    }

  private def eventColor(eventType: String, payload: Json): String =
    eventType match {
      case "flag.created"                              => "#12B76A"
      case "flag.updated"                              => "#12B76A"
      case "flag.deleted"                              => "#EF4444"
      case "flag.rules.created" | "flag.rules.updated" =>
        val bEnabled = payload.hcursor.downField("before").get[Boolean]("enabled").toOption
        val aEnabled = payload.hcursor.downField("after").get[Boolean]("enabled").toOption
        (bEnabled, aEnabled) match {
          case (_, Some(true))           => "#12B76A"
          case (Some(true), Some(false)) => "#EF4444"
          case _                         => "#F59E0B"
        }
      case "slack.ping" => "#12B76A"
      case _            => "#12B76A"
    }

  private def buildFallback(
      eventLabel: String,
      flagKey: Option[String],
      envName: Option[String],
      actorName: Option[String],
  ): String = {
    val envPrefix = envName.map(e => s"[$e] ").getOrElse("")
    val keyPart   = flagKey.map(k => s": $k").getOrElse("")
    val actorPart = actorName.map(a => s" by $a").getOrElse("")
    s"$envPrefix$eventLabel$keyPart$actorPart"
  }

  private def buttonText(eventType: String): String =
    eventType match {
      case "flag.rules.created" | "flag.rules.updated" => "View Targeting"
      case _                                           => "View Flag"
    }

  private def buttonStyle(eventType: String): Option[String] =
    eventType match {
      case "flag.created" | "flag.rules.created" => Some("primary")
      case _                                     => None
    }

  private def isRulesEvent(eventType: String): Boolean =
    eventType == "flag.rules.created" || eventType == "flag.rules.updated"

  // ---------------------------------------------------------------------------
  // Value formatting helpers
  // ---------------------------------------------------------------------------

  private def truncateValue(raw: String): String = {
    val trimmed = raw.trim
    parse(trimmed) match {
      case Right(json) =>
        json.asObject match {
          case Some(obj) => s"`{...}` (${obj.size} keys)"
          case None      =>
            json.asArray match {
              case Some(arr) => s"`[...]` (${arr.size} items)"
              case None      =>
                val str = json.asString.getOrElse(trimmed)
                if str.length > MaxValueLength then s"`${str.take(MaxValueLength - 3)}...`"
                else s"`$str`"
            }
        }
      case Left(_) =>
        if trimmed.length > MaxValueLength then s"`${trimmed.take(MaxValueLength - 3)}...`"
        else s"`$trimmed`"
    }
  }

  // ---------------------------------------------------------------------------
  // Condition helpers
  // ---------------------------------------------------------------------------

  private def conditionKey(rule: Json): String =
    rule.hcursor.downField("condition").focus.map(_.noSpaces).getOrElse("")

  private def formatConditionShort(rule: Json, segmentNames: Map[String, String]): String = {
    val condition = rule.hcursor.downField("condition")

    val matchConditions = condition
      .downField("MatchConditions")
      .downField("conditions")
      .focus
      .flatMap(_.asArray)

    val segmentId = condition.downField("MatchSegment").get[Int]("segmentId").toOption

    matchConditions match {
      case Some(conditions) =>
        val parts = conditions.map { c =>
          val key       = c.hcursor.get[String]("key").getOrElse("?")
          val matchType = c.hcursor.get[String]("matchType").getOrElse("Equals")
          s"*$key* ${formatMatchType(matchType).toLowerCase}"
        }
        parts.mkString(" AND ")
      case None =>
        segmentId match {
          case Some(id) =>
            segmentNames.get(id.toString) match {
              case Some(name) => s"segment *$name*"
              case None       => s"segment #$id"
            }
          case None => "unknown condition"
        }
    }
  }

  private def formatConditionFull(rule: Json, segmentNames: Map[String, String]): String = {
    val condition = rule.hcursor.downField("condition")

    val matchConditions = condition
      .downField("MatchConditions")
      .downField("conditions")
      .focus
      .flatMap(_.asArray)

    val segmentId = condition.downField("MatchSegment").get[Int]("segmentId").toOption

    matchConditions match {
      case Some(conditions) =>
        val parts = conditions.map { c =>
          val key       = c.hcursor.get[String]("key").getOrElse("?")
          val value     = c.hcursor.get[String]("value").getOrElse("?")
          val matchType = c.hcursor.get[String]("matchType").getOrElse("Equals")
          s"*$key* ${formatMatchType(matchType).toLowerCase} `$value`"
        }
        parts.mkString(" AND ")
      case None =>
        segmentId match {
          case Some(id) =>
            segmentNames.get(id.toString) match {
              case Some(name) => s"segment *$name*"
              case None       => s"segment #$id"
            }
          case None => "unknown condition"
        }
    }
  }

  private def formatMatchType(matchType: String): String =
    matchType match {
      case "Equals"                   => "equals"
      case "EqualsIgnoreCase"         => "equals (ignore case)"
      case "Contains"                 => "contains"
      case "StartsWith"               => "starts with"
      case "EndsWith"                 => "ends with"
      case "MatchesRegex"             => "matches"
      case "InSegment"                => "in segment"
      case "NumberEquals"             => "="
      case "NumberGreaterThan"        => ">"
      case "NumberGreaterThanOrEqual" => ">="
      case "NumberLessThan"           => "<"
      case "NumberLessThanOrEqual"    => "<="
      case other                      => other
    }

  // ---------------------------------------------------------------------------
  // Diff helpers
  // ---------------------------------------------------------------------------

  private def describeMatchRuleDiff(
      beforeRules: Vector[Json],
      afterRules: Vector[Json],
      segmentNames: Map[String, String],
  ): (List[String], Int, Int, Int) = {
    val beforeByKey = beforeRules.groupBy(conditionKey)
    val afterByKey  = afterRules.groupBy(conditionKey)

    val allKeys = (beforeByKey.keySet ++ afterByKey.keySet).toList.sorted

    allKeys.foldLeft((List.empty[String], 0, 0, 0)) { case ((lines, added, removed, modified), key) =>
      val bRules = beforeByKey.getOrElse(key, Vector.empty)
      val aRules = afterByKey.getOrElse(key, Vector.empty)

      (bRules.headOption, aRules.headOption) match {
        case (None, Some(a)) =>
          val flagValue = a.hcursor.get[String]("flagValue").getOrElse("?")
          (
            lines :+ s"+ Added: ${formatConditionShort(a, segmentNames)} → ${truncateValue(flagValue)}",
            added + 1,
            removed,
            modified,
          )
        case (Some(b), None) =>
          (
            lines :+ s"- Removed: ${formatConditionShort(b, segmentNames)}",
            added,
            removed + 1,
            modified,
          )
        case (Some(b), Some(a)) =>
          val bVal = b.hcursor.get[String]("flagValue").toOption
          val aVal = a.hcursor.get[String]("flagValue").toOption
          if bVal != aVal then {
            val newValue = aVal.getOrElse("?")
            (
              lines :+ s"~ Updated: ${formatConditionShort(a, segmentNames)} → ${truncateValue(newValue)}",
              added,
              removed,
              modified + 1,
            )
          } else (lines, added, removed, modified)
        case _ => (lines, added, removed, modified)
      }
    }
  }

  private def describeVariantsDiff(
      before: io.circe.ACursor,
      after: io.circe.ACursor,
  ): (List[String], List[String]) = {
    val bVariants = before.downField("variants")
    val aVariants = after.downField("variants")

    val bList = bVariants.downField("variants").focus.flatMap(_.asArray).getOrElse(Vector.empty)
    val aList = aVariants.downField("variants").focus.flatMap(_.asArray).getOrElse(Vector.empty)

    val bAttr = bVariants.get[String]("attribute").toOption.filter(_.nonEmpty)
    val aAttr = aVariants.get[String]("attribute").toOption.filter(_.nonEmpty)

    val lines    = List.newBuilder[String]
    val summaryP = List.newBuilder[String]

    if bList.isEmpty && aList.nonEmpty then {
      summaryP += "added percentage rollout"
      val byAttr = aAttr.map(a => s" (by `$a`)").getOrElse("")
      lines += s"*Percentage Rollout*$byAttr:"
      aList.foreach { v =>
        val name  = v.hcursor.get[String]("name").getOrElse("?")
        val pct   = v.hcursor.get[Int]("percentage").getOrElse(0)
        val value = v.hcursor.get[String]("value").getOrElse("?")
        lines += s"  ${pct}% → variant \"$name\" (${truncateValue(value)})"
      }
      val totalPct  = aList.flatMap(_.hcursor.get[Int]("percentage").toOption).sum
      val remainder = 100 - totalPct
      if remainder > 0 then lines += s"  ${remainder}% → default value"
    } else if bList.nonEmpty && aList.isEmpty then {
      summaryP += "removed percentage rollout"
      lines += "- Removed percentage rollout"
    } else if bList.nonEmpty && aList.nonEmpty then {
      // Compare percentages and attributes
      val bPcts = bList.flatMap { v =>
        for {
          name <- v.hcursor.get[String]("name").toOption
          pct  <- v.hcursor.get[Int]("percentage").toOption
        } yield name -> pct
      }.toMap

      val aPcts = aList.flatMap { v =>
        for {
          name <- v.hcursor.get[String]("name").toOption
          pct  <- v.hcursor.get[Int]("percentage").toOption
        } yield name -> pct
      }.toMap

      val pctChanges = aPcts.flatMap { case (name, aPct) =>
        bPcts.get(name) match {
          case Some(bPct) if bPct != aPct => Some(s"~ \"$name\": ${bPct}% → ${aPct}%")
          case None                       => Some(s"+ \"$name\": ${aPct}%")
          case _                          => None
        }
      }.toList

      val removedVariants = bPcts.keys.filterNot(aPcts.contains).map(n => s"- \"$n\" removed").toList

      val attrChanged = bAttr != aAttr

      val allChanges = pctChanges ++ removedVariants
      if allChanges.nonEmpty || attrChanged then {
        summaryP += "updated percentage rollout"
        lines += "*Percentage Rollout:*"
        allChanges.foreach(l => lines += s"  $l")
        if attrChanged then lines += s"  ~ attribute: `${bAttr.getOrElse("none")}` → `${aAttr.getOrElse("none")}`"
      }
    }

    (lines.result(), summaryP.result())
  }

  // ---------------------------------------------------------------------------
  // Full-state formatters (for creation events)
  // ---------------------------------------------------------------------------

  private def formatRulesFullState(
      rules: Vector[Json],
      segmentNames: Map[String, String],
  ): List[String] =
    if rules.isEmpty then Nil
    else {
      val lines = List.newBuilder[String]
      lines += "*Targeting Rules:*"
      val numbered = rules.size > 1
      rules.zipWithIndex.foreach { case (rule, idx) =>
        val flagValue = rule.hcursor.get[String]("flagValue").getOrElse("?")
        val cond      = formatConditionFull(rule, segmentNames)
        val prefix    = if numbered then s"${idx + 1}. " else ""
        lines += s"$prefix$cond → ${truncateValue(flagValue)}"
      }
      lines.result()
    }

  private def formatVariantsFullState(after: io.circe.ACursor): List[String] = {
    val variants    = after.downField("variants")
    val variantList = variants.downField("variants").focus.flatMap(_.asArray).getOrElse(Vector.empty)
    if variantList.isEmpty then Nil
    else {
      val attr   = variants.get[String]("attribute").toOption.filter(_.nonEmpty)
      val byAttr = attr.map(a => s" (by `$a`)").getOrElse("")

      val lines = List.newBuilder[String]
      lines += s"*Percentage Rollout*$byAttr:"
      variantList.foreach { v =>
        val name  = v.hcursor.get[String]("name").getOrElse("?")
        val pct   = v.hcursor.get[Int]("percentage").getOrElse(0)
        val value = v.hcursor.get[String]("value").getOrElse("?")
        lines += s"  ${pct}% → variant \"$name\" (${truncateValue(value)})"
      }
      val totalPct  = variantList.flatMap(_.hcursor.get[Int]("percentage").toOption).sum
      val remainder = 100 - totalPct
      if remainder > 0 then lines += s"  ${remainder}% → default value"
      lines.result()
    }
  }

  // ---------------------------------------------------------------------------
  // Summary builder
  // ---------------------------------------------------------------------------

  private def buildChangeSummary(
      rulesAdded: Int,
      rulesRemoved: Int,
      rulesModified: Int,
      variantSummary: List[String],
      defaultChanged: Boolean,
  ): String = {
    val parts = List.newBuilder[String]

    val totalRuleChanges = rulesAdded + rulesRemoved + rulesModified
    if totalRuleChanges > 0 then {
      val ruleParts = List.newBuilder[String]
      if rulesAdded > 0 then ruleParts += s"added $rulesAdded"
      if rulesRemoved > 0 then ruleParts += s"removed $rulesRemoved"
      if rulesModified > 0 then ruleParts += s"updated $rulesModified"
      val ruleWord = if totalRuleChanges == 1 then "rule" else "rules"
      parts += s"${ruleParts.result().mkString(", ")} targeting $ruleWord"
    }

    variantSummary.foreach(s => parts += s)

    if defaultChanged then parts += "updated default value"

    val result = parts.result()
    if result.isEmpty then "Targeting updated"
    else result.mkString(", ").capitalize
  }

  private def buildCreationSummary(
      ruleCount: Int,
      hasVariants: Boolean,
  ): String = {
    val parts = List.newBuilder[String]
    if ruleCount > 0 then {
      val ruleWord = if ruleCount == 1 then "rule" else "rules"
      parts += s"$ruleCount $ruleWord"
    }
    if hasVariants then parts += "percentage rollout"
    val inner = parts.result()
    if inner.isEmpty then "Initial targeting"
    else s"Initial targeting: ${inner.mkString(", ")}"
  }

  // ---------------------------------------------------------------------------
  // Main change description
  // ---------------------------------------------------------------------------

  private def describeChanges(eventType: String, payload: Json): ChangeDescription = {
    val before       = payload.hcursor.downField("before")
    val after        = payload.hcursor.downField("after")
    val segmentNames = payload.hcursor
      .downField("segments")
      .focus
      .flatMap(_.asObject)
      .map(_.toMap.collect { case (k, v) => k -> v.asString.getOrElse("") })
      .getOrElse(Map.empty)

    eventType match {
      case "flag.created" =>
        val desc    = after.get[Option[String]]("description").toOption.flatten
        val vt      = after.get[String]("flagValueType").toOption
        val details = List(
          vt.map(t => s"Type: `$t`"),
          desc.map(d => s"Description: $d"),
        ).flatten
        ChangeDescription(None, details)

      case "flag.updated" =>
        val changes = List.newBuilder[String]
        val bName   = before.get[String]("name").toOption
        val aName   = after.get[String]("name").toOption
        (bName, aName) match {
          case (Some(beforeName), Some(afterName)) if beforeName != afterName =>
            changes += s"Name: $beforeName → $afterName"
          case _ =>
        }

        val bDesc = before.get[Option[String]]("description").toOption.flatten
        val aDesc = after.get[Option[String]]("description").toOption.flatten
        if bDesc != aDesc then changes += "Description updated"

        val bKey = before.get[String]("key").toOption
        val aKey = after.get[String]("key").toOption
        (bKey, aKey) match {
          case (Some(beforeKey), Some(afterKey)) if beforeKey != afterKey =>
            changes += s"Key: `$beforeKey` → `$afterKey`"
          case _ =>
        }

        val result = changes.result()
        ChangeDescription(None, if result.isEmpty then List("Flag settings updated") else result)

      case "flag.deleted" =>
        ChangeDescription(None, List("Flag has been archived"))

      case "flag.rules.created" | "flag.rules.updated" =>
        val hasBefore = before.focus.exists(!_.isNull)
        if hasBefore then describeRulesUpdated(before, after, segmentNames)
        else describeRulesCreated(after, segmentNames)

      case "slack.ping" =>
        ChangeDescription(None, List("This is a test message from Yipada"))

      case _ => ChangeDescription(None, List(eventTypeLabel(eventType)))
    }
  }

  private def describeRulesCreated(
      after: io.circe.ACursor,
      segmentNames: Map[String, String],
  ): ChangeDescription = {
    val details = List.newBuilder[String]

    val aEnabled = after.get[Boolean]("enabled").toOption
    if aEnabled.contains(true) then details += ":large_green_circle: Turned *ON*"
    else details += ":red_circle: Turned *OFF*"

    val afterRules = after.downField("matchRules").focus.flatMap(_.asArray).getOrElse(Vector.empty)
    val ruleLines  = formatRulesFullState(afterRules, segmentNames)
    if ruleLines.nonEmpty then {
      details += ""
      ruleLines.foreach(l => details += l)
    }

    val variantLines = formatVariantsFullState(after)
    if variantLines.nonEmpty then {
      details += ""
      variantLines.foreach(l => details += l)
    }

    val hasVariants = after.downField("variants").downField("variants").focus.flatMap(_.asArray).exists(_.nonEmpty)

    after.get[Json]("defaultValue").toOption.foreach { v =>
      val formatted = v.asString.getOrElse(v.noSpaces)
      details += ""
      details += s"*Default Value:* ${truncateValue(formatted)}"
    }

    val summary = buildCreationSummary(afterRules.size, hasVariants)
    ChangeDescription(Some(summary), details.result())
  }

  private def describeRulesUpdated(
      before: io.circe.ACursor,
      after: io.circe.ACursor,
      segmentNames: Map[String, String],
  ): ChangeDescription = {
    // Toggle change
    val bEnabled = before.get[Boolean]("enabled").toOption
    val aEnabled = after.get[Boolean]("enabled").toOption

    val toggleChanged = bEnabled.isDefined && aEnabled.isDefined && bEnabled != aEnabled
    val turnedOn      = toggleChanged && aEnabled.contains(true)
    val turnedOff     = toggleChanged && aEnabled.contains(false)
    val flagIsOff     = aEnabled.contains(false)

    val toggleDetails =
      if turnedOn then List(":large_green_circle: Turned *ON*")
      else if turnedOff then List(":red_circle: Turned *OFF*")
      else Nil

    val (rulesAdded, rulesRemoved, rulesModified, variantSummary, defaultChanged, diffDetails) =
      if turnedOff then (0, 0, 0, List.empty[String], false, List.empty[String])
      else {
        val offDetails =
          if flagIsOff && !toggleChanged then List("_Flag is currently off_")
          else Nil

        // Rule diff
        val beforeRules = before.downField("matchRules").focus.flatMap(_.asArray).getOrElse(Vector.empty)
        val afterRules  = after.downField("matchRules").focus.flatMap(_.asArray).getOrElse(Vector.empty)

        val (ruleDiffLines, added, removed, modified) =
          describeMatchRuleDiff(beforeRules, afterRules, segmentNames)

        val ruleDetails =
          if ruleDiffLines.nonEmpty then List("", "*Targeting Rules:*") ++ ruleDiffLines
          else Nil

        // Variant diff
        val (variantLines, varSummary) = describeVariantsDiff(before, after)
        val variantDetails             =
          if variantLines.nonEmpty then "" :: variantLines
          else Nil

        // Default value diff
        val bDefault                           = before.get[Json]("defaultValue").toOption
        val aDefault                           = after.get[Json]("defaultValue").toOption
        val (hasDefaultChange, defaultDetails) = (bDefault, aDefault) match {
          case (Some(beforeDefault), Some(afterDefault)) if beforeDefault != afterDefault =>
            val bFormatted = beforeDefault.asString.getOrElse(beforeDefault.noSpaces)
            val aFormatted = afterDefault.asString.getOrElse(afterDefault.noSpaces)
            (
              true,
              List(
                "",
                "*Default Value:*",
                s"~ ${truncateValue(bFormatted)} → ${truncateValue(aFormatted)}",
              ),
            )
          case _ =>
            (false, Nil)
        }

        (
          added,
          removed,
          modified,
          varSummary,
          hasDefaultChange,
          offDetails ++ ruleDetails ++ variantDetails ++ defaultDetails,
        )
      }

    val details = toggleDetails ++ diffDetails

    val summary = buildChangeSummary(
      rulesAdded,
      rulesRemoved,
      rulesModified,
      variantSummary,
      defaultChanged,
    )

    if details.isEmpty then ChangeDescription(Some(summary), List("Targeting rules updated"))
    else ChangeDescription(Some(summary), details)
  }
}
