package yipada.admin.http.server

import cats.effect.Async
import cats.effect.std.UUIDGen
import cats.syntax.all.*
import cats.~>
import io.circe.Json
import io.circe.syntax.*
import org.typelevel.doobie.ConnectionIO
import sttp.tapir.server.ServerEndpoint
import yipada.admin.auth.{Action, AuthenticatedUser}
import yipada.admin.db.{
  AuditLogRepo,
  EventOutboxRepo,
  FeatureFlagRepo,
  FlagRulesRepo,
  FlagRulesVersionRepo,
  SegmentRepo,
}
import yipada.admin.events.{EventType, EventTypes}
import yipada.admin.http.Codecs.given
import yipada.admin.http.endpoints.BaseEndpoints.ErrorResponse
import yipada.admin.http.endpoints.FlagRulesEndpoints
import yipada.admin.model.{AuditAction, EntityType}
import yipada.core.model.{
  EnvId,
  FeatureFlagId,
  FlagRules,
  FlagValueType,
  MatchType,
  OrgId,
  ProjectId,
  RuleCondition,
  given,
}

class FlagRulesServerEndpoints[F[_]: Async: UUIDGen](
    repo: FlagRulesRepo[ConnectionIO],
    flagRepo: FeatureFlagRepo[ConnectionIO],
    auditRepo: AuditLogRepo[ConnectionIO],
    versionRepo: FlagRulesVersionRepo[ConnectionIO],
    outboxRepo: EventOutboxRepo[ConnectionIO],
    segmentRepo: SegmentRepo[ConnectionIO],
    permissionChecks: PermissionChecks[F],
    securityLogic: String => F[Either[ErrorResponse, AuthenticatedUser]],
    transact: ConnectionIO ~> F,
    resolveRuleContextNames: (OrgId, ProjectId, EnvId) => ConnectionIO[
      (Option[String], Option[String], Option[String])
    ] = (_, _, _) => (none[String], none[String], none[String]).pure[ConnectionIO],
) {

  private def validateJsonObject(value: String, fieldName: String): Either[ErrorResponse, Unit] =
    io.circe.parser.parse(value) match {
      case Left(err)                     => Left(ErrorResponse(s"$fieldName: Invalid JSON - ${err.message}"))
      case Right(json) if !json.isObject => Left(ErrorResponse(s"$fieldName: Value must be a JSON object"))
      case Right(_)                      => Right(())
    }

  private def validateFlagRules(flagRules: FlagRules, flagValueType: FlagValueType): Either[ErrorResponse, Unit] =
    for {
      _ <- validateDefaultValue(flagRules, flagValueType)
      _ <- validateRuleJsonValues(flagRules, flagValueType)
      _ <- validateVariantJsonValues(flagRules, flagValueType)
      _ <- Either.cond(
        !flagRules.matchRules.exists(_.flagValue.trim.isEmpty),
        (),
        ErrorResponse("All rules must have a return value set"),
      )
      _ <- Either.cond(
        !flagRules.matchRules.exists { rule =>
          rule.condition match {
            case RuleCondition.MatchConditions(conditions) =>
              conditions.exists(c => c.key.trim.isEmpty || c.value.trim.isEmpty)
            case RuleCondition.MatchSegment(_) => false
          }
        },
        (),
        ErrorResponse("All rule conditions must have a trait key and value set"),
      )
      _ <- Either.cond(
        !flagRules.matchRules.exists { rule =>
          rule.condition match {
            case RuleCondition.MatchConditions(conditions) =>
              conditions.exists(c => c.matchType == MatchType.MatchesRegex && !isValidRegex(c.value))
            case RuleCondition.MatchSegment(_) => false
          }
        },
        (),
        ErrorResponse("A rule condition has an invalid regular expression"),
      )
      _ <- validateVariants(flagRules)
    } yield ()

  private def isValidRegex(pattern: String): Boolean =
    try { java.util.regex.Pattern.compile(pattern); true }
    catch { case _: java.util.regex.PatternSyntaxException => false }

  private def validateDefaultValue(flagRules: FlagRules, flagValueType: FlagValueType): Either[ErrorResponse, Unit] =
    flagValueType match {
      case FlagValueType.Boolean => Right(())
      case FlagValueType.Object  =>
        if (flagRules.defaultValue.trim.isEmpty) Left(ErrorResponse("Default value is required"))
        else validateJsonObject(flagRules.defaultValue, "Default value")
      case _ =>
        Either.cond(flagRules.defaultValue.trim.nonEmpty, (), ErrorResponse("Default value is required"))
    }

  private def validateRuleJsonValues(flagRules: FlagRules, flagValueType: FlagValueType): Either[ErrorResponse, Unit] =
    if (flagValueType != FlagValueType.Object) Right(())
    else {
      flagRules.matchRules.zipWithIndex.foldLeft[Either[ErrorResponse, Unit]](Right(())) { case (acc, (rule, idx)) =>
        acc.flatMap(_ => validateJsonObject(rule.flagValue, s"Rule ${idx + 1} return value"))
      }
    }

  private def validateVariantJsonValues(
      flagRules: FlagRules,
      flagValueType: FlagValueType,
  ): Either[ErrorResponse, Unit] =
    if (flagValueType != FlagValueType.Object) Right(())
    else {
      flagRules.variants match {
        case None           => Right(())
        case Some(variants) =>
          variants.variants.foldLeft[Either[ErrorResponse, Unit]](Right(())) { case (acc, variant) =>
            acc.flatMap { _ =>
              if (variant.value.isEmpty) Right(())
              else validateJsonObject(variant.value, s"Variant '${variant.name}' value")
            }
          }
      }
    }

  private def validateVariants(flagRules: FlagRules): Either[ErrorResponse, Unit] =
    flagRules.variants match {
      case None           => Right(())
      case Some(variants) =>
        val names = variants.variants.map(_.name.trim.toLowerCase)
        if (variants.attribute.trim.isEmpty)
          Left(ErrorResponse("Target attribute must be set"))
        else if (variants.variants.exists(_.name.trim.isEmpty)) Left(ErrorResponse("All variants must have a name"))
        else if (variants.variants.exists(_.value.isEmpty)) Left(ErrorResponse("All variants must have a value"))
        else if (names.distinct.size != names.size) Left(ErrorResponse("Variant names must be unique"))
        else Right(())
    }

  val getFlagRules: ServerEndpoint[Any, F] =
    FlagRulesEndpoints.getFlagRules
      .serverSecurityLogic(securityLogic)
      .serverLogic { user => (orgId, projectId, flagId, envId) =>
        permissionChecks.requireProjectPermission(user, orgId, projectId)(
          Action.Project.Read
        ) {
          transact(repo.getById(orgId, projectId, envId, flagId)).map(Right(_))
        }
      }

  val upsertFlagRules: ServerEndpoint[Any, F] =
    FlagRulesEndpoints.upsertFlagRules
      .serverSecurityLogic(securityLogic)
      .serverLogic { user => (orgId, projectId, flagId, envId, flagRules) =>
        permissionChecks.requireEnvPermission(
          user,
          orgId,
          projectId,
          envId,
        )(Action.Env.FlagRuleManage) {
          transact(flagRepo.getById(orgId, projectId, flagId)).flatMap {
            case None       => Async[F].pure(Left(ErrorResponse("Flag not found")))
            case Some(flag) =>
              validateFlagRules(flagRules, flag.data.flagValueType) match {
                case Left(err) => Async[F].pure(Left(err))
                case Right(_)  =>
                  val correctedRules =
                    (flag.data.flagValueType, flagRules.matchRules.isEmpty, flagRules.variants) match {
                      case (FlagValueType.Boolean, true, None) if flagRules.defaultValue == "false" =>
                        flagRules.copy(defaultValue = "true")
                      case _ => flagRules
                    }
                  for {
                    eventId    <- UUIDGen[F].randomUUID.map(_.toString)
                    occurredAt <- cats.effect.Clock[F].realTimeInstant
                    result     <- transact {
                      for {
                        before <- repo.getById(orgId, projectId, envId, flagId)
                        saved  <- repo.upsert(orgId, projectId, envId, flagId, correctedRules)
                        result <- saved.traverse { id =>
                          for {
                            names    <- resolveRuleContextNames(orgId, projectId, envId)
                            segments <- segmentRepo.listByProjectId(orgId, projectId)
                            (orgName, projectName, envName) = names
                            segmentsMap = segments.map(s => s.id.value.toString -> s.data.name).toMap
                            action      = if before.isDefined then AuditAction.Update else AuditAction.Create
                            eventType   =
                              if before.isDefined then EventTypes.FlagRulesUpdated else EventTypes.FlagRulesCreated
                            _ <- auditRepo.insert(
                              organizationId = Some(orgId),
                              projectId = Some(projectId),
                              userId = user.id,
                              action = action,
                              entityType = EntityType.FlagRules,
                              entityId = id,
                              beforeValue = before.map(_.asJson.noSpaces),
                              afterValue = Some(correctedRules.asJson.noSpaces),
                            )
                            _ <- versionRepo.insert(flagId, envId, correctedRules, user.id)
                            _ <- enqueueFlagEvent(
                              orgId = orgId,
                              projectId = projectId,
                              flagId = flagId,
                              envId = envId,
                              user = user,
                              eventType = eventType,
                              eventId = eventId,
                              occurredAt = occurredAt,
                              orgName = orgName,
                              projectName = projectName,
                              envName = envName,
                              payload = Json.obj(
                                "flag" -> OutboxEventHelper
                                  .flagJson(flagId, Some(flag.data.key.toString), Some(flag.data.name)),
                                "before"   -> before.asJson,
                                "after"    -> correctedRules.asJson,
                                "segments" -> segmentsMap.asJson,
                              ),
                            )
                          } yield ()
                        }
                      } yield result
                    }
                  } yield result.leftMap(ErrorResponse(_))
              }
          }
        }
      }

  val getEnabledStatus: ServerEndpoint[Any, F] =
    FlagRulesEndpoints.getEnabledStatus
      .serverSecurityLogic(securityLogic)
      .serverLogic { user => (orgId, projectId) =>
        permissionChecks.requireProjectPermission(user, orgId, projectId)(
          Action.Project.Read
        ) {
          transact(repo.getEnabledStatusByProject(orgId, projectId)).map(Right(_))
        }
      }

  val all: List[ServerEndpoint[Any, F]] = List(
    getFlagRules,
    upsertFlagRules,
    getEnabledStatus,
  )

  private def enqueueFlagEvent(
      orgId: OrgId,
      projectId: ProjectId,
      flagId: FeatureFlagId,
      envId: EnvId,
      user: AuthenticatedUser,
      eventType: EventType,
      eventId: String,
      occurredAt: java.time.Instant,
      orgName: Option[String],
      projectName: Option[String],
      envName: Option[String],
      payload: Json,
  ): ConnectionIO[Unit] =
    OutboxEventHelper.enqueueFlagEvent(
      outboxRepo,
      orgId,
      projectId,
      flagId,
      environmentId = Some(envId),
      user,
      eventType,
      eventId,
      occurredAt,
      orgName = orgName,
      projectName = projectName,
      envName = envName,
      payload = payload,
    )

}
