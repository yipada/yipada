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
import yipada.admin.db.{AuditLogRepo, EventOutboxRepo, FeatureFlagRepo}
import yipada.admin.events.{EventType, EventTypes}
import yipada.admin.http.Codecs.given
import yipada.admin.http.endpoints.BaseEndpoints.ErrorResponse
import yipada.admin.http.endpoints.FeatureFlagEndpoints
import yipada.admin.http.endpoints.FeatureFlagEndpoints.{PaginatedDeletedFlagsResponse, PaginatedFlagsResponse}
import yipada.admin.model.{AuditAction, EntityType}
import yipada.core.db.RepositoryError
import yipada.core.model.{FeatureFlagId, OrgId, ProjectId, given}

class FeatureFlagServerEndpoints[F[_]: Async: UUIDGen](
    repo: FeatureFlagRepo[ConnectionIO],
    auditRepo: AuditLogRepo[ConnectionIO],
    outboxRepo: EventOutboxRepo[ConnectionIO],
    permissionChecks: PermissionChecks[F],
    securityLogic: String => F[Either[ErrorResponse, AuthenticatedUser]],
    transact: ConnectionIO ~> F,
    resolveProjectNames: (OrgId, ProjectId) => ConnectionIO[(Option[String], Option[String])] = (_, _) =>
      (none[String], none[String]).pure[ConnectionIO],
) {

  val listFlags: ServerEndpoint[Any, F] =
    FeatureFlagEndpoints.listFlags
      .serverSecurityLogic(securityLogic)
      .serverLogic { user => (orgId, projectId, search, limit, offset) =>
        permissionChecks.requireProjectPermission(user, orgId, projectId)(Action.Project.Read) {
          transact(
            repo.listByProjectIdPaginated(orgId, projectId, search, limit.getOrElse(50), offset.getOrElse(0))
          ).map { case (items, total) => Right(PaginatedFlagsResponse(items, total)) }
        }
      }

  val getFlag: ServerEndpoint[Any, F] =
    FeatureFlagEndpoints.getFlag
      .serverSecurityLogic(securityLogic)
      .serverLogic { user => (orgId, projectId, flagId) =>
        permissionChecks.requireProjectPermission(user, orgId, projectId)(Action.Project.Read) {
          transact(repo.getById(orgId, projectId, flagId)).map {
            case Some(flag) => Right(flag)
            case None       => Left(ErrorResponse("Not found"))
          }
        }
      }

  val createFlag: ServerEndpoint[Any, F] =
    FeatureFlagEndpoints.createFlag
      .serverSecurityLogic(securityLogic)
      .serverLogic { user => (orgId, projectId, flagData) =>
        permissionChecks.requireProjectPermission(user, orgId, projectId)(Action.Project.FlagManage) {
          for {
            eventId    <- UUIDGen[F].randomUUID.map(_.toString)
            occurredAt <- cats.effect.Clock[F].realTimeInstant
            result     <- transact {
              for {
                result <- repo.insert(orgId, projectId, flagData)
                _      <- result match {
                  case Right(flagId) =>
                    for {
                      names <- resolveProjectNames(orgId, projectId)
                      (orgName, projectName) = names
                      _ <- auditRepo
                        .insert(
                          organizationId = Some(orgId),
                          projectId = Some(projectId),
                          userId = user.id,
                          action = AuditAction.Create,
                          entityType = EntityType.Flag,
                          entityId = flagId.value,
                          beforeValue = None,
                          afterValue = Some(flagData.asJson.noSpaces),
                        )
                        .void
                      _ <- enqueueFlagEvent(
                        orgId = orgId,
                        projectId = projectId,
                        flagId = flagId,
                        user = user,
                        eventType = EventTypes.FlagCreated,
                        eventId = eventId,
                        occurredAt = occurredAt,
                        orgName = orgName,
                        projectName = projectName,
                        payload = Json.obj(
                          "flag" -> OutboxEventHelper
                            .flagJson(flagId, Some(flagData.key.toString), Some(flagData.name)),
                          "after" -> flagData.asJson,
                        ),
                      )
                    } yield ()
                  case Left(_) => ().pure[ConnectionIO]
                }
              } yield result
            }
          } yield result match {
            case Right(flagId) => Right(flagId)
            case Left(_)       => Left(ErrorResponse(s"Feature flag with key '${flagData.key}' already exists"))
          }
        }
      }

  val updateFlag: ServerEndpoint[Any, F] =
    FeatureFlagEndpoints.updateFlag
      .serverSecurityLogic(securityLogic)
      .serverLogic { user => (orgId, projectId, flagId, flagData) =>
        permissionChecks.requireProjectPermission(user, orgId, projectId)(Action.Project.FlagManage) {
          transact(repo.getById(orgId, projectId, flagId)).flatMap {
            case None           => Async[F].pure(Left(ErrorResponse("Not found")))
            case Some(existing) =>
              // Key and type are immutable after creation
              if existing.data.key != flagData.key then
                Async[F].pure(Left(ErrorResponse("Flag key cannot be changed after creation")))
              else if existing.data.flagValueType != flagData.flagValueType then
                Async[F].pure(Left(ErrorResponse("Flag value type cannot be changed after creation")))
              else
                for {
                  eventId    <- UUIDGen[F].randomUUID.map(_.toString)
                  occurredAt <- cats.effect.Clock[F].realTimeInstant
                  result     <- transact {
                    for {
                      result <- repo.update(orgId, projectId, flagId, flagData)
                      _      <- result match {
                        case Right(_) =>
                          for {
                            names <- resolveProjectNames(orgId, projectId)
                            (orgName, projectName) = names
                            _ <- auditRepo
                              .insert(
                                organizationId = Some(orgId),
                                projectId = Some(projectId),
                                userId = user.id,
                                action = AuditAction.Update,
                                entityType = EntityType.Flag,
                                entityId = flagId.value,
                                beforeValue = Some(existing.data.asJson.noSpaces),
                                afterValue = Some(flagData.asJson.noSpaces),
                              )
                              .void
                            _ <- enqueueFlagEvent(
                              orgId = orgId,
                              projectId = projectId,
                              flagId = flagId,
                              user = user,
                              eventType = EventTypes.FlagUpdated,
                              eventId = eventId,
                              occurredAt = occurredAt,
                              orgName = orgName,
                              projectName = projectName,
                              payload = Json.obj(
                                "flag" -> OutboxEventHelper
                                  .flagJson(flagId, Some(flagData.key.toString), Some(flagData.name)),
                                "before" -> existing.data.asJson,
                                "after"  -> flagData.asJson,
                              ),
                            )
                          } yield ()
                        case Left(_) => ().pure[ConnectionIO]
                      }
                    } yield result
                  }
                } yield result match {
                  case Right(_) => Right(())
                  case Left(_)  => Left(ErrorResponse(s"Feature flag with key '${flagData.key}' already exists"))
                }
          }
        }
      }

  val deleteFlag: ServerEndpoint[Any, F] =
    FeatureFlagEndpoints.deleteFlag
      .serverSecurityLogic(securityLogic)
      .serverLogic { user => (orgId, projectId, flagId) =>
        permissionChecks.requireProjectPermission(user, orgId, projectId)(Action.Project.FlagManage) {
          for {
            eventId    <- UUIDGen[F].randomUUID.map(_.toString)
            occurredAt <- cats.effect.Clock[F].realTimeInstant
            deleted    <- transact {
              for {
                before  <- repo.getById(orgId, projectId, flagId)
                deleted <- repo.delete(orgId, projectId, flagId, user.id)
                _       <-
                  if deleted then
                    for {
                      names <- resolveProjectNames(orgId, projectId)
                      (orgName, projectName) = names
                      _ <- auditRepo
                        .insert(
                          organizationId = Some(orgId),
                          projectId = Some(projectId),
                          userId = user.id,
                          action = AuditAction.Delete,
                          entityType = EntityType.Flag,
                          entityId = flagId.value,
                          beforeValue = before.map(_.data.asJson.noSpaces),
                          afterValue = None,
                        )
                        .void
                      _ <- enqueueFlagEvent(
                        orgId = orgId,
                        projectId = projectId,
                        flagId = flagId,
                        user = user,
                        eventType = EventTypes.FlagDeleted,
                        eventId = eventId,
                        occurredAt = occurredAt,
                        orgName = orgName,
                        projectName = projectName,
                        payload = Json.obj(
                          "flag" -> OutboxEventHelper
                            .flagJson(flagId, before.map(_.data.key.toString), before.map(_.data.name)),
                          "before" -> before.map(_.data).asJson,
                        ),
                      )
                    } yield ()
                  else ().pure[ConnectionIO]
              } yield deleted
            }
          } yield if deleted then Right(()) else Left(ErrorResponse("Not found"))
        }
      }

  val listDeletedFlags: ServerEndpoint[Any, F] =
    FeatureFlagEndpoints.listDeletedFlags
      .serverSecurityLogic(securityLogic)
      .serverLogic { user => (orgId, projectId, search, limit, offset) =>
        permissionChecks.requireProjectPermission(user, orgId, projectId)(Action.Project.FlagManage) {
          transact(
            repo.listDeletedByProjectIdPaginated(orgId, projectId, search, limit.getOrElse(50), offset.getOrElse(0))
          ).map { case (items, total) => Right(PaginatedDeletedFlagsResponse(items, total)) }
        }
      }

  val restoreFlag: ServerEndpoint[Any, F] =
    FeatureFlagEndpoints.restoreFlag
      .serverSecurityLogic(securityLogic)
      .serverLogic { user => (orgId, projectId, flagId) =>
        permissionChecks.requireProjectPermission(user, orgId, projectId)(Action.Project.FlagManage) {
          for {
            eventId    <- UUIDGen[F].randomUUID.map(_.toString)
            occurredAt <- cats.effect.Clock[F].realTimeInstant
            result     <- transact {
              repo.restore(orgId, projectId, flagId).flatMap {
                case ok @ Right(true) =>
                  for {
                    flagOpt <- repo.getById(orgId, projectId, flagId)
                    names   <- resolveProjectNames(orgId, projectId)
                    (orgName, projectName) = names
                    _ <- auditRepo.insert(
                      organizationId = Some(orgId),
                      projectId = Some(projectId),
                      userId = user.id,
                      action = AuditAction.Create,
                      entityType = EntityType.Flag,
                      entityId = flagId.value,
                      beforeValue = None,
                      afterValue = flagOpt.map(_.data.asJson.noSpaces),
                    )
                    _ <- enqueueFlagEvent(
                      orgId = orgId,
                      projectId = projectId,
                      flagId = flagId,
                      user = user,
                      eventType = EventTypes.FlagCreated,
                      eventId = eventId,
                      occurredAt = occurredAt,
                      orgName = orgName,
                      projectName = projectName,
                      payload = Json.obj(
                        "flag" -> OutboxEventHelper
                          .flagJson(flagId, flagOpt.map(_.data.key.toString), flagOpt.map(_.data.name)),
                        "after" -> flagOpt.map(_.data).asJson,
                      ),
                    )
                  } yield ok
                case other => other.pure[ConnectionIO]
              }
            }
          } yield result match {
            case Right(true)                                        => Right(())
            case Right(false)                                       => Left(ErrorResponse("Deleted flag not found"))
            case Left(_: RepositoryError.UniqueConstraintViolation) =>
              Left(ErrorResponse("An active flag with the same key already exists"))
            case Left(err) => Left(ErrorResponse(err.userMessage))
          }
        }
      }

  val all: List[ServerEndpoint[Any, F]] = List(
    listFlags,
    listDeletedFlags,
    getFlag,
    createFlag,
    updateFlag,
    deleteFlag,
    restoreFlag,
  )

  private def enqueueFlagEvent(
      orgId: OrgId,
      projectId: ProjectId,
      flagId: FeatureFlagId,
      user: AuthenticatedUser,
      eventType: EventType,
      eventId: String,
      occurredAt: java.time.Instant,
      orgName: Option[String],
      projectName: Option[String],
      payload: Json,
  ): ConnectionIO[Unit] =
    OutboxEventHelper.enqueueFlagEvent(
      outboxRepo,
      orgId,
      projectId,
      flagId,
      environmentId = None,
      user,
      eventType,
      eventId,
      occurredAt,
      orgName = orgName,
      projectName = projectName,
      payload = payload,
    )

}
