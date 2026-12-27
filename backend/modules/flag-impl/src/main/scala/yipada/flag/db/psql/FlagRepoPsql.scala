package yipada.flag.db.psql

import cats.syntax.all.*
import org.typelevel.doobie.ConnectionIO
import org.typelevel.doobie.implicits.*
import yipada.core.Crypto
import yipada.core.model.{FlagValueType, MatchCondition, MatchType, SegmentRule, Variant, Variants}
import yipada.db.DoobieOps
import yipada.flag.db.FlagRepo
import yipada.flag.model.*

class FlagRepoPsql extends FlagRepo[ConnectionIO] with DoobieOps {
  // Raw row for flags without rules
  private case class FlagRow(
      projectName: String,
      envId: Int,
      envName: String,
      flagKey: String,
      flagValueType: FlagValueType,
      flagDefaultValue: String,
      variantsAttribute: String,
      enabled: Boolean,
  )

  // Row for variants
  private case class VariantRow(
      envId: Int,
      projectName: String,
      envName: String,
      flagKey: String,
      variantName: String,
      variantValue: String,
      percentage: Int,
      sortOrder: Int,
  )

  // Row for rules with conditions
  private case class RuleConditionRow(
      envId: Int,
      projectName: String,
      envName: String,
      flagKey: String,
      ruleId: Int,
      ruleOrderIndex: Int,
      segmentId: Option[Int],
      flagValue: String,
      conditionMatchType: Option[MatchType],
      conditionKey: Option[String],
      conditionValue: Option[String],
      conditionOrderIndex: Option[Int],
  )

  private def listAllFlags: ConnectionIO[List[FlagRow]] =
    sql"""
         |select p.name as project_name, e.id as env_id, e.name as env_name, f."key" as flag_key, f.flag_value_type,
         |COALESCE(v.default_value, 'false'),
         |COALESCE(v.variants_attribute, 'user_id'),
         |COALESCE(v.enabled, false)
         |from projects p
         |join environments e on p.id = e.project_id
         |join feature_flags f on f.project_id = p.id
         |left join flag_values v on v.environment_id = e.id and v.feature_flag_id = f.id
         |where f.deleted_at IS NULL
         |order by p.name, e.name, f."key"
    """.stripMargin.query[FlagRow].to[List]

  private def listAllVariants: ConnectionIO[List[VariantRow]] =
    sql"""
         |select e.id as env_id, p.name as project_name, e.name as env_name, f."key" as flag_key,
         |fv.name, fv.value, fv.percentage, fv.sort_order
         |from projects p
         |join environments e on p.id = e.project_id
         |join feature_flags f on f.project_id = p.id
         |join flag_values v on v.environment_id = e.id and v.feature_flag_id = f.id
         |join flag_variants fv on fv.flag_value_id = v.id
         |where f.deleted_at IS NULL
         |order by p.name, e.name, f."key", fv.sort_order
    """.stripMargin.query[VariantRow].to[List]

  private def listAllRulesWithConditions: ConnectionIO[List[RuleConditionRow]] =
    sql"""
         |select e.id as env_id, p.name as project_name, e.name as env_name, f."key" as flag_key,
         |r.id as rule_id, r.order_index as rule_order_index, r.segment_id, r.flag_value,
         |c.match_type, c.key, c.value, c.order_index as condition_order_index
         |from projects p
         |join environments e on p.id = e.project_id
         |join feature_flags f on f.project_id = p.id
         |join flag_values v on v.environment_id = e.id and v.feature_flag_id = f.id
         |join flag_match_rules r on r.flag_value_id = v.id
         |left join flag_rule_conditions c on c.flag_rule_id = r.id
         |where f.deleted_at IS NULL
         |order by p.name, e.name, f."key", r.order_index, c.order_index
    """.stripMargin.query[RuleConditionRow].to[List]

  // Row for environments (to ensure we load environments even with no flags)
  private case class EnvironmentRow(
      envId: Int,
      projectId: Int,
      organizationId: Int,
      projectName: String,
      envName: String,
  )

  private def listAllEnvironments: ConnectionIO[List[EnvironmentRow]] =
    sql"""
         |select e.id, p.id as project_id, p.organization_id, p.name as project_name, e.name as env_name
         |from environments e
         |join projects p on p.id = e.project_id
         |order by p.name, e.name
    """.stripMargin.query[EnvironmentRow].to[List]

  private def listAllApiKeys: ConnectionIO[Map[Int, Seq[String]]] =
    sql"""
         |SELECT e.id as env_id, k.token_hash FROM api_keys k
         |JOIN environments e ON e.id = k.environment_id
         |WHERE k.is_primary = true OR (k.valid_until IS NOT NULL AND k.valid_until > now())
    """.stripMargin
      .query[(Int, String)]
      .to[Seq]
      .map(_.groupMap(_._1)(_._2).toMap)

  private case class SegmentConditionRow(
      projectId: Int,
      segmentId: Int,
      ruleIndex: Option[Int],
      matchType: Option[MatchType],
      key: Option[String],
      value: Option[String],
  )

  private def listAllSegments: ConnectionIO[Map[Int, Seq[Segment]]] =
    sql"""
         |select p.id as project_id, s.id as segment_id,
         |sr.rule_index, sr.match_type, sr.key, sr.value
         |from projects p
         |join segments s on s.project_id = p.id
         |left join segment_rules sr on sr.segment_id = s.id
         |order by p.id, s.id, sr.rule_index
    """.stripMargin
      .query[SegmentConditionRow]
      .to[List]
      .map { rows =>
        rows
          .groupBy(_.projectId)
          .map { case (projectId, projectRows) =>
            val segments = projectRows
              .groupBy(_.segmentId)
              .map { case (segmentId, segmentRows) =>
                // Group conditions by rule_index to form SegmentRules
                val rules = segmentRows.flatMap { row =>
                  for {
                    ruleIdx   <- row.ruleIndex
                    matchType <- row.matchType
                    key       <- row.key
                    value     <- row.value
                  } yield (ruleIdx, MatchCondition(key, value, matchType))
                }
                  .groupBy(_._1) // Group by rule_index
                  .toSeq
                  .sortBy(_._1) // Sort by rule_index
                  .map { case (_, conditions) =>
                    SegmentRule(conditions.map(_._2))
                  }
                Segment(segmentId, rules)
              }
              .toSeq
            projectId -> segments
          }
      }

  override def getByApiKey(apiKey: String): ConnectionIO[Option[Environment]] = {
    val tokenHash = Crypto.sha256(apiKey)
    for {
      // Find the environment ID for this API key (lookup by hash)
      // Accept both primary keys AND rotating-out keys that haven't expired yet
      envIdOpt <- sql"""
        SELECT k.environment_id FROM api_keys k
        WHERE k.token_hash = $tokenHash
          AND (k.is_primary = true OR (k.valid_until IS NOT NULL AND k.valid_until > now()))
      """.query[Int].option

      result <- envIdOpt match {
        case None        => org.typelevel.doobie.free.connection.pure(Option.empty[Environment])
        case Some(envId) =>
          for {
            envRow     <- getEnvironmentById(envId)
            flagRows   <- getFlagsForEnvironment(envId)
            variants   <- getVariantsForEnvironment(envId)
            rules      <- getRulesForEnvironment(envId)
            apiKeys    <- getApiKeysForEnvironment(envId)
            segmentOpt <- envRow
              .map(e => getSegmentsForProject(e.projectId))
              .getOrElse(org.typelevel.doobie.free.connection.pure(Seq.empty))
          } yield envRow.map { env =>
            buildEnvironment(env, flagRows, variants, rules, apiKeys, segmentOpt)
          }
      }
    } yield result
  }

  private def getEnvironmentById(envId: Int): ConnectionIO[Option[EnvironmentRow]] =
    sql"""
      select e.id, p.id as project_id, p.organization_id, p.name as project_name, e.name as env_name
      from environments e
      join projects p on p.id = e.project_id
      where e.id = $envId
    """.query[EnvironmentRow].option

  private def getFlagsForEnvironment(envId: Int): ConnectionIO[List[FlagRow]] =
    sql"""
      select p.name as project_name, e.id as env_id, e.name as env_name, f."key" as flag_key, f.flag_value_type,
      COALESCE(v.default_value, 'false'),
      COALESCE(v.variants_attribute, 'user_id'),
      COALESCE(v.enabled, false)
      from environments e
      join projects p on p.id = e.project_id
      join feature_flags f on f.project_id = p.id
      left join flag_values v on v.environment_id = e.id and v.feature_flag_id = f.id
      where e.id = $envId
        and f.deleted_at IS NULL
      order by f."key"
    """.query[FlagRow].to[List]

  private def getVariantsForEnvironment(envId: Int): ConnectionIO[List[VariantRow]] =
    sql"""
      select e.id as env_id, p.name as project_name, e.name as env_name, f."key" as flag_key,
      fv.name, fv.value, fv.percentage, fv.sort_order
      from environments e
      join projects p on p.id = e.project_id
      join feature_flags f on f.project_id = p.id
      join flag_values v on v.environment_id = e.id and v.feature_flag_id = f.id
      join flag_variants fv on fv.flag_value_id = v.id
      where e.id = $envId
        and f.deleted_at IS NULL
      order by f."key", fv.sort_order
    """.query[VariantRow].to[List]

  private def getRulesForEnvironment(envId: Int): ConnectionIO[List[RuleConditionRow]] =
    sql"""
      select e.id as env_id, p.name as project_name, e.name as env_name, f."key" as flag_key,
      r.id as rule_id, r.order_index as rule_order_index, r.segment_id, r.flag_value,
      c.match_type, c.key, c.value, c.order_index as condition_order_index
      from environments e
      join projects p on p.id = e.project_id
      join feature_flags f on f.project_id = p.id
      join flag_values v on v.environment_id = e.id and v.feature_flag_id = f.id
      join flag_match_rules r on r.flag_value_id = v.id
      left join flag_rule_conditions c on c.flag_rule_id = r.id
      where e.id = $envId
        and f.deleted_at IS NULL
      order by f."key", r.order_index, c.order_index
    """.query[RuleConditionRow].to[List]

  private def getApiKeysForEnvironment(envId: Int): ConnectionIO[Seq[String]] =
    sql"""
      SELECT k.token_hash FROM api_keys k
      WHERE k.environment_id = $envId
        AND (k.is_primary = true OR (k.valid_until IS NOT NULL AND k.valid_until > now()))
    """.query[String].to[Seq]

  private def getSegmentsForProject(projectId: Int): ConnectionIO[Seq[Segment]] =
    sql"""
      select p.id as project_id, s.id as segment_id,
      sr.rule_index, sr.match_type, sr.key, sr.value
      from projects p
      join segments s on s.project_id = p.id
      left join segment_rules sr on sr.segment_id = s.id
      where p.id = $projectId
      order by s.id, sr.rule_index
    """
      .query[SegmentConditionRow]
      .to[List]
      .map { rows =>
        rows
          .groupBy(_.segmentId)
          .map { case (segmentId, segmentRows) =>
            val rules = segmentRows.flatMap { row =>
              for {
                ruleIdx   <- row.ruleIndex
                matchType <- row.matchType
                key       <- row.key
                value     <- row.value
              } yield (ruleIdx, MatchCondition(key, value, matchType))
            }
              .groupBy(_._1)
              .toSeq
              .sortBy(_._1)
              .map { case (_, conditions) =>
                SegmentRule(conditions.map(_._2))
              }
            Segment(segmentId, rules)
          }
          .toSeq
      }

  private def buildEnvironment(
      envRow: EnvironmentRow,
      flagRows: List[FlagRow],
      variantRows: List[VariantRow],
      ruleRows: List[RuleConditionRow],
      apiKeys: Seq[String],
      segments: Seq[Segment],
  ): Environment = {
    // Group rule rows by flag key
    val rulesByFlag: Map[String, Seq[FlagRule]] = ruleRows
      .groupBy(_.flagKey)
      .map { case (flagKey, rows) =>
        val rules = rows
          .groupBy(r => (r.ruleId, r.ruleOrderIndex, r.segmentId, r.flagValue))
          .toSeq
          .sortBy(_._1._2)
          .map { case ((_, _, segmentId, flagValue), conditionRows) =>
            val ruleCondition: FlagRuleCondition = segmentId match {
              case Some(sid) =>
                FlagRuleCondition.Segment(sid)
              case None =>
                val conditions = conditionRows.flatMap { row =>
                  for {
                    matchType <- row.conditionMatchType
                    condKey   <- row.conditionKey
                    condValue <- row.conditionValue
                    orderIdx  <- row.conditionOrderIndex
                  } yield (orderIdx, MatchCondition(condKey, condValue, matchType))
                }
                  .sortBy(_._1)
                  .map(_._2)
                FlagRuleCondition.Conditions(conditions)
            }
            FlagRule(ruleCondition, flagValue)
          }
        flagKey -> rules
      }

    // Group variant rows by flag key
    val variantsByFlag: Map[String, Seq[Variant]] = variantRows
      .groupBy(_.flagKey)
      .map { case (flagKey, rows) =>
        flagKey -> rows.sortBy(_.sortOrder).map(r => Variant(r.variantName, r.variantValue, r.percentage))
      }

    // Build flags
    val flags = flagRows.map { row =>
      val rules        = rulesByFlag.getOrElse(row.flagKey, Seq.empty)
      val variantsList = variantsByFlag.getOrElse(row.flagKey, Seq.empty)
      val variants     =
        if variantsList.nonEmpty then Some(Variants(variantsList, row.variantsAttribute))
        else None
      Flag(
        row.flagKey,
        row.flagValueType,
        row.flagDefaultValue,
        rules,
        variants,
        row.enabled,
      )
    }.sortBy(_.key)

    Environment(
      envRow.envId,
      envRow.projectId,
      envRow.organizationId,
      envRow.projectName,
      envRow.envName,
      apiKeys,
      flags,
      segments,
    )
  }

  override def listAll: ConnectionIO[List[Environment]] =
    for {
      envRows     <- listAllEnvironments
      flagRows    <- listAllFlags
      variantRows <- listAllVariants
      ruleRows    <- listAllRulesWithConditions
      apiKeys     <- listAllApiKeys
      segments    <- listAllSegments
    } yield {
      // Group rule rows by (envId, flagKey) to build FlagRules
      val rulesByFlag: Map[(Int, String), Seq[FlagRule]] = ruleRows
        .groupBy(r => (r.envId, r.flagKey))
        .map { case (key, rows) =>
          val rules = rows
            .groupBy(r => (r.ruleId, r.ruleOrderIndex, r.segmentId, r.flagValue))
            .toSeq
            .sortBy(_._1._2) // Sort by rule order index
            .map { case ((_, _, segmentId, flagValue), conditionRows) =>
              val ruleCondition: FlagRuleCondition = segmentId match {
                case Some(sid) =>
                  FlagRuleCondition.Segment(sid)
                case None =>
                  val conditions = conditionRows.flatMap { row =>
                    for {
                      matchType <- row.conditionMatchType
                      condKey   <- row.conditionKey
                      condValue <- row.conditionValue
                      orderIdx  <- row.conditionOrderIndex
                    } yield (orderIdx, MatchCondition(condKey, condValue, matchType))
                  }
                    .sortBy(_._1)
                    .map(_._2)
                  FlagRuleCondition.Conditions(conditions)
              }
              FlagRule(ruleCondition, flagValue)
            }
          key -> rules
        }

      // Group variant rows by (envId, flagKey)
      val variantsByFlag: Map[(Int, String), Seq[Variant]] = variantRows
        .groupBy(r => (r.envId, r.flagKey))
        .map { case (key, rows) =>
          key -> rows.sortBy(_.sortOrder).map(r => Variant(r.variantName, r.variantValue, r.percentage))
        }

      // Group flag rows by envId
      val flagsByEnv: Map[Int, Seq[Flag]] = flagRows
        .groupBy(_.envId)
        .map { case (envId, rows) =>
          val flags = rows.map { row =>
            val rules        = rulesByFlag.getOrElse((envId, row.flagKey), Seq.empty)
            val variantsList = variantsByFlag.getOrElse((envId, row.flagKey), Seq.empty)
            val variants     =
              if variantsList.nonEmpty then Some(Variants(variantsList, row.variantsAttribute))
              else None
            Flag(
              row.flagKey,
              row.flagValueType,
              row.flagDefaultValue,
              rules,
              variants,
              row.enabled,
            )
          }.sortBy(_.key)
          envId -> flags
        }

      // Build environments from envRows (ensures all environments are included, even with no flags)
      envRows.map { envRow =>
        val flags              = flagsByEnv.getOrElse(envRow.envId, Seq.empty)
        val apiKeysForEnv      = apiKeys.getOrElse(envRow.envId, Seq())
        val segmentsForProject = segments.getOrElse(envRow.projectId, Seq())
        Environment(
          envRow.envId,
          envRow.projectId,
          envRow.organizationId,
          envRow.projectName,
          envRow.envName,
          apiKeysForEnv,
          flags,
          segmentsForProject,
        )
      }
    }

  override def updateApiKeyLastUsed(apiKey: String): ConnectionIO[Unit] = {
    val tokenHash = Crypto.sha256(apiKey)
    sql"""
      UPDATE api_keys SET last_used_at = now()
      WHERE token_hash = $tokenHash
    """.update.run.void
  }

  override def recordObservedKeys(projectId: Int, keys: Set[String]): ConnectionIO[Unit] =
    if keys.isEmpty then ().pure[ConnectionIO]
    else
      keys.toList.traverse_ { key =>
        sql"""
          INSERT INTO observed_context_keys (project_id, key, last_seen_at)
          VALUES ($projectId, $key, now())
          ON CONFLICT (project_id, key) DO UPDATE SET last_seen_at = now()
        """.update.run.void
      }
}
