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
import yipada.admin.db.{AuditLogRepo, EnvironmentRepo, EventOutboxRepo}
import yipada.admin.events.EventTypes
import yipada.admin.http.Codecs.given
import yipada.admin.http.endpoints.BaseEndpoints.ErrorResponse
import yipada.admin.http.endpoints.EnvironmentEndpoints
import yipada.admin.model.{AuditAction, EntityType}
import yipada.core.model.{OrgId, ProjectId, given}

class EnvironmentServerEndpoints[F[_]: Async: UUIDGen](
    repo: EnvironmentRepo[ConnectionIO],
    auditRepo: AuditLogRepo[ConnectionIO],
    outboxRepo: EventOutboxRepo[ConnectionIO],
    apiKeyEndpoints: ApiKeyServerEndpoints[F],
    permissionChecks: PermissionChecks[F],
    securityLogic: String => F[Either[ErrorResponse, AuthenticatedUser]],
    transact: ConnectionIO ~> F,
    resolveNames: (OrgId, ProjectId) => ConnectionIO[(Option[String], Option[String])] = (_, _) =>
      (none[String], none[String]).pure[ConnectionIO],
) {

  val listEnvironments: ServerEndpoint[Any, F] =
    EnvironmentEndpoints.listEnvironments
      .serverSecurityLogic(securityLogic)
      .serverLogic { user => (orgId, projectId) =>
        permissionChecks.requireProjectPermission(user, orgId, projectId)(
          Action.Project.Read
        ) {
          transact(repo.listByProjectId(orgId, projectId)).map(Right(_))
        }
      }

  val getEnvironment: ServerEndpoint[Any, F] =
    EnvironmentEndpoints.getEnvironment
      .serverSecurityLogic(securityLogic)
      .serverLogic { user => (orgId, projectId, envId) =>
        permissionChecks.requireProjectPermission(user, orgId, projectId)(
          Action.Project.Read
        ) {
          transact(repo.getById(orgId, projectId, envId)).map {
            case Some(env) => Right(env)
            case None      => Left(ErrorResponse("Not found"))
          }
        }
      }

  val createEnvironment: ServerEndpoint[Any, F] =
    EnvironmentEndpoints.createEnvironment
      .serverSecurityLogic(securityLogic)
      .serverLogic { user => (orgId, projectId, envData) =>
        permissionChecks.requireProjectPermission(user, orgId, projectId)(
          Action.Project.EnvCreate
        ) {
          for {
            eventId    <- UUIDGen[F].randomUUID.map(_.toString)
            occurredAt <- cats.effect.Clock[F].realTimeInstant
            result     <- transact {
              for {
                result <- repo.insert(orgId, projectId, envData)
                _      <- result match {
                  case Right(envId) =>
                    for {
                      names <- resolveNames(orgId, projectId)
                      (orgName, projectName) = names
                      _ <- auditRepo.insert(
                        organizationId = Some(orgId),
                        projectId = Some(projectId),
                        userId = user.id,
                        action = AuditAction.Create,
                        entityType = EntityType.Environment,
                        entityId = envId.value,
                        beforeValue = None,
                        afterValue = Some(envData.asJson.noSpaces),
                      )
                      _ <- OutboxEventHelper.enqueueEvent(
                        outboxRepo = outboxRepo,
                        orgId = orgId,
                        projectId = projectId,
                        environmentId = Some(envId),
                        user = user,
                        eventType = EventTypes.EnvironmentCreated,
                        eventId = eventId,
                        occurredAt = occurredAt,
                        resourceType = "environment",
                        resourceId = envId.value,
                        orgName = orgName,
                        projectName = projectName,
                        envName = Some(envData.name),
                        payload = Json.obj(
                          "after" -> envData.asJson
                        ),
                      )
                    } yield ()
                  case Left(_) => ().pure[ConnectionIO]
                }
              } yield result
            }
            finalResult <- result match {
              case Right(envId) =>
                // Auto-create a default API key for the new environment
                apiKeyEndpoints.createApiKeyInternal(orgId, projectId, envId, user).map {
                  case Right(_) => Right(envId)
                  case Left(_)  => Right(envId) // Environment created successfully, ignore API key error
                }
              case Left(_) =>
                Async[F].pure(Left(ErrorResponse(s"Environment with name '${envData.name}' already exists")))
            }
          } yield finalResult
        }
      }

  val updateEnvironment: ServerEndpoint[Any, F] =
    EnvironmentEndpoints.updateEnvironment
      .serverSecurityLogic(securityLogic)
      .serverLogic { user => (orgId, projectId, envId, envData) =>
        permissionChecks.requireEnvPermission(
          user,
          orgId,
          projectId,
          envId,
        )(Action.Env.Manage) {
          for {
            eventId    <- UUIDGen[F].randomUUID.map(_.toString)
            occurredAt <- cats.effect.Clock[F].realTimeInstant
            result     <- transact {
              for {
                before <- repo.getById(orgId, projectId, envId)
                result <- repo.update(orgId, projectId, envId, envData)
                _      <- result match {
                  case Right(_) =>
                    for {
                      names <- resolveNames(orgId, projectId)
                      (orgName, projectName) = names
                      _ <- auditRepo.insert(
                        organizationId = Some(orgId),
                        projectId = Some(projectId),
                        userId = user.id,
                        action = AuditAction.Update,
                        entityType = EntityType.Environment,
                        entityId = envId.value,
                        beforeValue = before.map(_.data.asJson.noSpaces),
                        afterValue = Some(envData.asJson.noSpaces),
                      )
                      _ <- OutboxEventHelper.enqueueEvent(
                        outboxRepo = outboxRepo,
                        orgId = orgId,
                        projectId = projectId,
                        environmentId = Some(envId),
                        user = user,
                        eventType = EventTypes.EnvironmentUpdated,
                        eventId = eventId,
                        occurredAt = occurredAt,
                        resourceType = "environment",
                        resourceId = envId.value,
                        orgName = orgName,
                        projectName = projectName,
                        envName = before.map(_.data.name).orElse(Some(envData.name)),
                        payload = Json.obj(
                          "before" -> before.map(_.data).asJson,
                          "after"  -> envData.asJson,
                        ),
                      )
                    } yield ()
                  case Left(_) => ().pure[ConnectionIO]
                }
              } yield result
            }
          } yield result match {
            case Right(_) => Right(())
            case Left(_)  => Left(ErrorResponse(s"Environment with name '${envData.name}' already exists"))
          }
        }
      }

  val deleteEnvironment: ServerEndpoint[Any, F] =
    EnvironmentEndpoints.deleteEnvironment
      .serverSecurityLogic(securityLogic)
      .serverLogic { user => (orgId, projectId, envId) =>
        permissionChecks.requireEnvPermission(
          user,
          orgId,
          projectId,
          envId,
        )(Action.Env.Manage) {
          for {
            eventId    <- UUIDGen[F].randomUUID.map(_.toString)
            occurredAt <- cats.effect.Clock[F].realTimeInstant
            deleted    <- transact {
              for {
                before  <- repo.getById(orgId, projectId, envId)
                deleted <- repo.delete(orgId, projectId, envId)
                _       <-
                  if deleted then
                    for {
                      names <- resolveNames(orgId, projectId)
                      (orgName, projectName) = names
                      _ <- auditRepo.insert(
                        organizationId = Some(orgId),
                        projectId = Some(projectId),
                        userId = user.id,
                        action = AuditAction.Delete,
                        entityType = EntityType.Environment,
                        entityId = envId.value,
                        beforeValue = before.map(_.data.asJson.noSpaces),
                        afterValue = None,
                      )
                      _ <- OutboxEventHelper.enqueueEvent(
                        outboxRepo = outboxRepo,
                        orgId = orgId,
                        projectId = projectId,
                        environmentId = Some(envId),
                        user = user,
                        eventType = EventTypes.EnvironmentDeleted,
                        eventId = eventId,
                        occurredAt = occurredAt,
                        resourceType = "environment",
                        resourceId = envId.value,
                        orgName = orgName,
                        projectName = projectName,
                        envName = before.map(_.data.name),
                        payload = Json.obj(
                          "before" -> before.map(_.data).asJson
                        ),
                      )
                    } yield ()
                  else ().pure[ConnectionIO]
              } yield deleted
            }
          } yield if deleted then Right(()) else Left(ErrorResponse("Not found"))
        }
      }

  val reorderEnvironments: ServerEndpoint[Any, F] =
    EnvironmentEndpoints.reorderEnvironments
      .serverSecurityLogic(securityLogic)
      .serverLogic { user => (orgId, projectId, envIds) =>
        permissionChecks.requireProjectPermission(user, orgId, projectId)(
          Action.Project.Manage
        ) {
          transact(repo.reorder(orgId, projectId, envIds)).map(_ => Right(()))
        }
      }

  val all: List[ServerEndpoint[Any, F]] = List(
    listEnvironments,
    reorderEnvironments,
    getEnvironment,
    createEnvironment,
    updateEnvironment,
    deleteEnvironment,
  )
}
