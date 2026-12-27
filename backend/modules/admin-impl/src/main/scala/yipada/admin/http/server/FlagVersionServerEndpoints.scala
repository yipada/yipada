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
import yipada.admin.db.{AuditLogRepo, EventOutboxRepo, FlagRulesRepo, FlagRulesVersionRepo}
import yipada.admin.events.{EventType, EventTypes}
import yipada.admin.http.Codecs.given
import yipada.admin.http.endpoints.BaseEndpoints.ErrorResponse
import yipada.admin.http.endpoints.FlagVersionEndpoints
import yipada.admin.http.endpoints.FlagVersionEndpoints.PaginatedVersionsResponse
import yipada.admin.model.{AuditAction, EntityType}
import yipada.core.model.{EnvId, FeatureFlagId, OrgId, ProjectId, given}

class FlagVersionServerEndpoints[F[_]: Async: UUIDGen](
    versionRepo: FlagRulesVersionRepo[ConnectionIO],
    rulesRepo: FlagRulesRepo[ConnectionIO],
    auditRepo: AuditLogRepo[ConnectionIO],
    outboxRepo: EventOutboxRepo[ConnectionIO],
    permissionChecks: PermissionChecks[F],
    securityLogic: String => F[Either[ErrorResponse, AuthenticatedUser]],
    transact: ConnectionIO ~> F,
    resolveRuleContextNames: (OrgId, ProjectId, EnvId) => ConnectionIO[
      (Option[String], Option[String], Option[String])
    ] = (_, _, _) => (none[String], none[String], none[String]).pure[ConnectionIO],
    resolveFlagDisplay: (OrgId, ProjectId, FeatureFlagId) => ConnectionIO[Option[(String, String)]] = (_, _, _) =>
      none[(String, String)].pure[ConnectionIO],
) {

  val listVersions: ServerEndpoint[Any, F] =
    FlagVersionEndpoints.listVersions
      .serverSecurityLogic(securityLogic)
      .serverLogic { user => (orgId, projectId, flagId, envId, limit, offset) =>
        permissionChecks.requireProjectPermission(user, orgId, projectId)(Action.Project.Read) {
          transact(versionRepo.list(orgId, projectId, envId, flagId, limit.getOrElse(20), offset.getOrElse(0))).map {
            case (items, total) => Right(PaginatedVersionsResponse(items, total))
          }
        }
      }

  val rollbackToVersion: ServerEndpoint[Any, F] =
    FlagVersionEndpoints.rollbackToVersion
      .serverSecurityLogic(securityLogic)
      .serverLogic { user => (orgId, projectId, flagId, envId, version) =>
        permissionChecks.requireEnvPermission(user, orgId, projectId, envId)(Action.Env.FlagRuleManage) {
          transact(versionRepo.get(orgId, projectId, envId, flagId, version)).flatMap {
            case None                => Async[F].pure(Left(ErrorResponse(s"Version $version not found")))
            case Some(targetVersion) =>
              val flagRules = targetVersion.snapshot
              for {
                eventId    <- UUIDGen[F].randomUUID.map(_.toString)
                occurredAt <- cats.effect.Clock[F].realTimeInstant
                result     <- transact {
                  for {
                    before <- rulesRepo.getById(orgId, projectId, envId, flagId)
                    saved  <- rulesRepo.upsert(orgId, projectId, envId, flagId, flagRules)
                    result <- saved.traverse { id =>
                      for {
                        names <- resolveRuleContextNames(orgId, projectId, envId)
                        (orgName, projectName, envName) = names
                        flagDisplay <- resolveFlagDisplay(orgId, projectId, flagId)
                        _           <- auditRepo.insert(
                          organizationId = Some(orgId),
                          projectId = Some(projectId),
                          userId = user.id,
                          action = AuditAction.Update,
                          entityType = EntityType.FlagRules,
                          entityId = id,
                          beforeValue = before.map(_.asJson.noSpaces),
                          afterValue = Some(flagRules.asJson.noSpaces),
                        )
                        _ <- versionRepo.insert(flagId, envId, flagRules, user.id)
                        _ <- enqueueFlagEvent(
                          orgId = orgId,
                          projectId = projectId,
                          flagId = flagId,
                          envId = envId,
                          user = user,
                          eventType = EventTypes.FlagRulesUpdated,
                          eventId = eventId,
                          occurredAt = occurredAt,
                          orgName = orgName,
                          projectName = projectName,
                          envName = envName,
                          payload = Json.obj(
                            "flag" -> OutboxEventHelper.flagJson(
                              flagId,
                              flagDisplay.map(_._1),
                              flagDisplay.map(_._2),
                            ),
                            "before" -> before.asJson,
                            "after"  -> flagRules.asJson,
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

  val all: List[ServerEndpoint[Any, F]] = List(
    listVersions,
    rollbackToVersion,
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
