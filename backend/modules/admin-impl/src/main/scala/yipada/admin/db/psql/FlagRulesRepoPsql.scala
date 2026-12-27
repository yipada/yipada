package yipada.admin.db.psql

import cats.data.OptionT
import cats.effect.Clock
import cats.syntax.all.*
import org.typelevel.doobie.*
import org.typelevel.doobie.implicits.*
import yipada.admin.db.FlagRulesRepo
import yipada.core.model.*

class FlagRulesRepoPsql(clock: Clock[ConnectionIO] = Clock[ConnectionIO])
    extends FlagRulesRepo[ConnectionIO]
    with DoobieOps {

  private case class RuleRow(id: Int, segmentId: Option[SegmentId], flagValue: String, orderIndex: Int)
  private case class ConditionRow(ruleId: Int, matchType: MatchType, key: String, value: String, orderIndex: Int)
  private case class VariantRow(name: String, value: String, percentage: Int, sortOrder: Int)

  private def upsertVariants(flagValueId: Int, variants: Option[Variants]): ConnectionIO[Unit] =
    // Delete existing variants
    sql"delete from flag_variants where flag_value_id = $flagValueId".update.run.void *>
      // Insert new variants
      variants
        .map(_.variants.toList)
        .getOrElse(List.empty)
        .zipWithIndex
        .traverse { case (variant, idx) =>
          sql"""
        |insert into flag_variants (flag_value_id, name, value, percentage, sort_order)
        |values ($flagValueId, ${variant.name}, ${variant.value}, ${variant.percentage}, $idx)
        """.stripMargin.update.run
        }
        .void

  private def upsertRules(flagValueId: Int, rules: FlagRules): ConnectionIO[Unit] =
    // First, delete all existing conditions (cascade from rule deletion won't help since we delete rules)
    sql"""
      |delete from flag_rule_conditions
      |where flag_rule_id in (select id from flag_match_rules where flag_value_id = $flagValueId)
    """.stripMargin.update.run.void *>
      // Then delete all existing rules for this flag value
      sql"delete from flag_match_rules where flag_value_id = $flagValueId".update.run.void *>
      // Insert new rules and their conditions
      rules.matchRules.toList.zipWithIndex.traverse { case (rule, ruleIdx) =>
        rule.condition match {
          case RuleCondition.MatchSegment(segmentId) =>
            // Segment-based rule: store segment_id, no conditions
            sql"""
              |insert into flag_match_rules (flag_value_id, segment_id, flag_value, order_index)
              |values ($flagValueId, $segmentId, ${rule.flagValue}, $ruleIdx)
            """.stripMargin.update.run.void

          case RuleCondition.MatchConditions(conditions) =>
            // Conditions-based rule: no segment_id, store conditions
            sql"""
              |insert into flag_match_rules (flag_value_id, segment_id, flag_value, order_index)
              |values ($flagValueId, ${Option.empty[Int]}, ${rule.flagValue}, $ruleIdx)
            """.stripMargin.update.withUniqueGeneratedKeys[Int]("id").flatMap { ruleId =>
              conditions.toList.zipWithIndex.traverse { case (cond, condIdx) =>
                sql"""
                  |insert into flag_rule_conditions (flag_rule_id, match_type, key, value, order_index)
                  |values ($ruleId, ${cond.matchType}, ${cond.key}, ${cond.value}, $condIdx)
                """.stripMargin.update.run
              }.void
            }
        }
      }.void

  private def allSegmentsInProject(orgId: OrgId, projectId: ProjectId, rules: FlagRules): ConnectionIO[Boolean] = {
    val segmentIds = rules.matchRules.toList.map(_.condition).collect { case RuleCondition.MatchSegment(id) => id }
    segmentIds.distinct.toNel match {
      case None      => true.pure[ConnectionIO]
      case Some(ids) =>
        (fr"""SELECT COUNT(*)
             |FROM segments s
             |JOIN projects p ON s.project_id = p.id
             |WHERE s.project_id = $projectId
             |  AND p.organization_id = $orgId
             |  AND""".stripMargin ++ Fragments.in(fr"s.id", ids))
          .query[Int]
          .unique
          .map(_ == ids.size)
    }
  }

  override def upsert(
      orgId: OrgId,
      projectId: ProjectId,
      envId: EnvId,
      flagId: FeatureFlagId,
      data: FlagRules,
  ): ConnectionIO[Either[String, Int]] =
    allSegmentsInProject(orgId, projectId, data).flatMap {
      case true  => upsertValidated(orgId, projectId, envId, flagId, data).map(Right(_))
      case false => Left("Segment not found").pure[ConnectionIO]
    }

  private def upsertValidated(
      orgId: OrgId,
      projectId: ProjectId,
      envId: EnvId,
      flagId: FeatureFlagId,
      data: FlagRules,
  ): ConnectionIO[Int] = {
    val variantsAttribute = data.variants.map(_.attribute).getOrElse("user_id")
    val enabled           = data.enabled

    clock.realTimeInstant.flatMap { ts =>
      // Validate that flag and env belong to the project and project belongs to org
      sql"""
      |INSERT INTO flag_values (feature_flag_id, environment_id, default_value, variants_attribute, enabled, created_at, updated_at)
      |SELECT $flagId, $envId, ${data.defaultValue}, $variantsAttribute, $enabled, $ts, $ts
      |FROM feature_flags ff
      |JOIN projects p ON ff.project_id = p.id
      |JOIN environments e ON e.project_id = p.id
      |WHERE ff.id = $flagId
      |  AND ff.project_id = $projectId
      |  AND e.id = $envId
      |  AND e.project_id = $projectId
      |  AND p.organization_id = $orgId
      |ON CONFLICT (feature_flag_id, environment_id)
      |DO UPDATE SET default_value = ${data.defaultValue},
      |              variants_attribute = $variantsAttribute,
      |              enabled = $enabled,
      |              updated_at = $ts
      """.stripMargin.update.withUniqueGeneratedKeys[Int]("id")
    }.flatMap { flagValueId =>
      upsertRules(flagValueId, data) *>
        upsertVariants(flagValueId, data.variants).map(_ => flagValueId)
    }
  }

  override def getById(
      orgId: OrgId,
      projectId: ProjectId,
      envId: EnvId,
      flagId: FeatureFlagId,
  ): org.typelevel.doobie.ConnectionIO[Option[FlagRules]] =
    OptionT {
      sql"""
      |SELECT s.id, s.default_value, s.variants_attribute, s.enabled
      |FROM flag_values s
      |JOIN feature_flags ff ON s.feature_flag_id = ff.id
      |JOIN projects p ON ff.project_id = p.id
      |JOIN environments e ON s.environment_id = e.id
      |WHERE s.feature_flag_id = $flagId
      |  AND s.environment_id = $envId
      |  AND ff.project_id = $projectId
      |  AND e.project_id = $projectId
      |  AND p.organization_id = $orgId
      |  AND ff.deleted_at IS NULL
      """.stripMargin.query[(Int, String, String, Boolean)].option
    }.semiflatMap { case (flagValueId, defaultValue, variantsAttribute, enabled) =>
      // Get all rules for this flag value
      val rulesQuery = sql"""
          |select id, segment_id, flag_value, order_index
          |from flag_match_rules
          |where flag_value_id = $flagValueId
          |order by order_index
        """.stripMargin
        .query[RuleRow]
        .to[List]
        .flatMap { ruleRows =>
          // Get all conditions for all rules in one query
          val ruleIds = ruleRows.map(_.id)
          if ruleIds.isEmpty then List.empty[MatchRule].pure[ConnectionIO]
          else
            ruleIds.toNel match {
              case None      => List.empty[MatchRule].pure[ConnectionIO]
              case Some(nel) =>
                sql"""
                  |select flag_rule_id, match_type, key, value, order_index
                  |from flag_rule_conditions
                  |where ${Fragments.in(fr"flag_rule_id", nel)}
                  |order by flag_rule_id, order_index
                """.stripMargin.query[ConditionRow].to[List].map { conditionRows =>
                  import cats.data.NonEmptyList
                  // Group conditions by rule ID
                  val conditionsByRule = conditionRows.groupBy(_.ruleId)
                  // Build MatchRules
                  ruleRows.map { ruleRow =>
                    val ruleCondition: RuleCondition = ruleRow.segmentId match {
                      case Some(segmentId) =>
                        RuleCondition.MatchSegment(segmentId)
                      case None =>
                        val conditions = conditionsByRule
                          .getOrElse(ruleRow.id, List.empty)
                          .sortBy(_.orderIndex)
                          .map(c => MatchCondition(c.key, c.value, c.matchType))
                        // NonEmptyList.fromList returns None if empty, but we require non-empty
                        NonEmptyList.fromList(conditions) match {
                          case Some(nel) => RuleCondition.MatchConditions(nel)
                          case None      =>
                            // Fallback: create a dummy condition if somehow empty (shouldn't happen)
                            RuleCondition.MatchConditions(NonEmptyList.one(MatchCondition("", "", MatchType.Equals)))
                        }
                    }
                    MatchRule(condition = ruleCondition, flagValue = ruleRow.flagValue)
                  }
                }
            }
        }

      // Get all variants for this flag value
      val variantsQuery = sql"""
          |select name, value, percentage, sort_order
          |from flag_variants
          |where flag_value_id = $flagValueId
          |order by sort_order
        """.stripMargin.query[VariantRow].to[List]

      (rulesQuery, variantsQuery).mapN { (rules, variantRows) =>
        val variants =
          if variantRows.nonEmpty then
            Some(
              Variants(
                variants = variantRows.map(v => Variant(v.name, v.value, v.percentage)),
                attribute = variantsAttribute,
              )
            )
          else None

        FlagRules(enabled = enabled, defaultValue = defaultValue, matchRules = rules, variants = variants)
      }
    }.value

  override def getEnabledStatusByProject(orgId: OrgId, projectId: ProjectId): ConnectionIO[List[FlagEnabledStatus]] =
    sql"""
      |SELECT fv.feature_flag_id, fv.environment_id, fv.enabled,
      |       COUNT(DISTINCT fmr.id) > 0, COUNT(DISTINCT fvar.id) > 0
      |FROM flag_values fv
      |JOIN feature_flags ff ON fv.feature_flag_id = ff.id
      |JOIN projects p ON ff.project_id = p.id
      |LEFT JOIN flag_match_rules fmr ON fv.id = fmr.flag_value_id
      |LEFT JOIN flag_variants fvar ON fv.id = fvar.flag_value_id
      |WHERE ff.project_id = $projectId
      |  AND p.organization_id = $orgId
      |  AND ff.deleted_at IS NULL
      |GROUP BY fv.feature_flag_id, fv.environment_id, fv.enabled
    """.stripMargin
      .query[(FeatureFlagId, EnvId, Boolean, Boolean, Boolean)]
      .to[List]
      .map(_.map { case (flagId, envId, enabled, hasTargetingRules, hasRollout) =>
        FlagEnabledStatus(flagId, envId, enabled, hasTargetingRules, hasRollout)
      })
}
