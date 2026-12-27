package yipada.admin.http.server

import cats.data.EitherT
import cats.effect.Async
import cats.effect.std.UUIDGen
import cats.syntax.all.*
import cats.~>
import io.circe.Json
import io.circe.syntax.*
import org.typelevel.doobie.ConnectionIO
import sttp.tapir.server.ServerEndpoint
import yipada.admin.auth.{Action, AuthenticatedUser, PermissionScope, PermissionService}
import yipada.admin.db.{AuditLogRepo, EnvironmentRepo, EventOutboxRepo, ProjectRepo}
import yipada.admin.events.EventTypes
import yipada.admin.http.Codecs.given
import yipada.admin.http.endpoints.BaseEndpoints.ErrorResponse
import yipada.admin.http.endpoints.ProjectEndpoints
import yipada.admin.model.{AuditAction, EntityType}
import yipada.core.model.{EnvId, OrgId, ProjectId, given}

class ProjectServerEndpoints[F[_]: Async: UUIDGen](
    projectRepo: ProjectRepo[ConnectionIO],
    envRepo: EnvironmentRepo[ConnectionIO],
    auditRepo: AuditLogRepo[ConnectionIO],
    outboxRepo: EventOutboxRepo[ConnectionIO],
    apiKeyEndpoints: ApiKeyServerEndpoints[F],
    permissionChecks: PermissionChecks[F],
    permissionService: PermissionService[F],
    securityLogic: String => F[Either[ErrorResponse, AuthenticatedUser]],
    transact: ConnectionIO ~> F,
    resolveOrgName: OrgId => ConnectionIO[Option[String]] = _ => none[String].pure[ConnectionIO],
) {

  val listProjects: ServerEndpoint[Any, F] =
    ProjectEndpoints.listProjects
      .serverSecurityLogic(securityLogic)
      .serverLogic { user => orgId =>
        // Filter projects by project:read permission
        for {
          allProjects <- transact(projectRepo.list(orgId))
          permissions <- permissionService.getPermissions(user.id)
          visibleProjects = allProjects.filter { project =>
            // User has ProjectRead if:
            // 1. They have it at org level (covers all projects), OR
            // 2. They have it at project level, OR
            // 3. They have it at environment level (implies project access)
            permissions.exists { p =>
              val idOrgId     = orgId
              val idProjectId = project.id
              p.action == Action.Project.Read && (p.scope match {
                case PermissionScope.Organization(o)        => o == idOrgId
                case PermissionScope.Project(o, pid)        => o == idOrgId && pid == idProjectId
                case PermissionScope.Environment(o, pid, _) => o == idOrgId && pid == idProjectId
              })
            }
          }
        } yield
          if visibleProjects.isEmpty && allProjects.nonEmpty then
            // User has no access to any projects in this org
            Right(List.empty)
          else Right(visibleProjects)
      }

  val getProject: ServerEndpoint[Any, F] =
    ProjectEndpoints.getProject
      .serverSecurityLogic(securityLogic)
      .serverLogic { user => (orgId, projectId) =>
        permissionChecks.requireProjectPermission(user, orgId, projectId)(
          Action.Project.Read
        ) {
          transact(projectRepo.getById(orgId, projectId)).map {
            case Some(project) => Right(project)
            case None          => Left(ErrorResponse("Not found"))
          }
        }
      }

  val createProject: ServerEndpoint[Any, F] =
    ProjectEndpoints.createProject
      .serverSecurityLogic(securityLogic)
      .serverLogic { user => (orgId, request) =>
        val projectData = request.toProjectData
        val envs        = request.environments.getOrElse(Nil)
        // Any org member can create projects (requires ProjectCreate at org level)
        permissionChecks.requireOrgPermission(user, orgId)(Action.Org.ProjectCreate) {
          val createOp = for {
            pid <- EitherT(projectRepo.insert(orgId, projectData))
              .leftMap(_ => s"Project with name '${projectData.name}' already exists")
            _ <- EitherT.liftF[ConnectionIO, String, Unit](
              auditRepo
                .insert(
                  organizationId = Some(orgId),
                  projectId = Some(pid),
                  userId = user.id,
                  action = AuditAction.Create,
                  entityType = EntityType.Project,
                  entityId = pid.value,
                  beforeValue = None,
                  afterValue = Some(projectData.asJson.noSpaces),
                )
                .void
            )
            envIds <- envs.traverse { envData =>
              EitherT(envRepo.insert(orgId, pid, envData))
                .leftMap(_ => s"Environment with name '${envData.name}' already exists")
                .flatTap { eid =>
                  EitherT.liftF[ConnectionIO, String, Unit](
                    auditRepo
                      .insert(
                        organizationId = Some(orgId),
                        projectId = Some(pid),
                        userId = user.id,
                        action = AuditAction.Create,
                        entityType = EntityType.Environment,
                        entityId = eid.value,
                        beforeValue = None,
                        afterValue = Some(envData.asJson.noSpaces),
                      )
                      .void
                  )
                }
            }
          } yield (pid, envIds)

          transact(createOp.value).flatMap {
            case Right((pid, envIds)) =>
              // Auto-create API keys for each environment (best-effort, outside transaction)
              envIds.traverse_ { eid =>
                apiKeyEndpoints.createApiKeyInternal(orgId, pid, eid, user).void
              }.as(Right(pid))
            case Left(errMsg) =>
              Async[F].pure(Left(ErrorResponse(errMsg)))
          }
        }
      }

  val updateProject: ServerEndpoint[Any, F] =
    ProjectEndpoints.updateProject
      .serverSecurityLogic(securityLogic)
      .serverLogic { user => (orgId, projectId, projectData) =>
        permissionChecks.requireProjectPermission(user, orgId, projectId)(
          Action.Project.Manage
        ) {
          for {
            eventId    <- UUIDGen[F].randomUUID.map(_.toString)
            occurredAt <- cats.effect.Clock[F].realTimeInstant
            result     <- transact {
              for {
                before <- projectRepo.getById(orgId, projectId)
                result <- projectRepo.update(orgId, projectId, projectData)
                _      <- result match {
                  case Right(_) =>
                    for {
                      orgName <- resolveOrgName(orgId)
                      _       <- auditRepo.insert(
                        organizationId = Some(orgId),
                        projectId = Some(projectId),
                        userId = user.id,
                        action = AuditAction.Update,
                        entityType = EntityType.Project,
                        entityId = projectId.value,
                        beforeValue = before.map(_.data.asJson.noSpaces),
                        afterValue = Some(projectData.asJson.noSpaces),
                      )
                      _ <- OutboxEventHelper.enqueueEvent(
                        outboxRepo = outboxRepo,
                        orgId = orgId,
                        projectId = projectId,
                        environmentId = None,
                        user = user,
                        eventType = EventTypes.ProjectUpdated,
                        eventId = eventId,
                        occurredAt = occurredAt,
                        resourceType = "project",
                        resourceId = projectId.value,
                        orgName = orgName,
                        projectName = before.map(_.data.name).orElse(Some(projectData.name)),
                        payload = Json.obj(
                          "before" -> before.map(_.data).asJson,
                          "after"  -> projectData.asJson,
                        ),
                      )
                    } yield ()
                  case Left(_) => ().pure[ConnectionIO]
                }
              } yield result
            }
          } yield result match {
            case Right(_) => Right(())
            case Left(_)  => Left(ErrorResponse(s"Project with name '${projectData.name}' already exists"))
          }
        }
      }

  val deleteProject: ServerEndpoint[Any, F] =
    ProjectEndpoints.deleteProject
      .serverSecurityLogic(securityLogic)
      .serverLogic { user => (orgId, projectId) =>
        permissionChecks.requireProjectPermission(user, orgId, projectId)(
          Action.Project.Manage
        ) {
          transact {
            for {
              before  <- projectRepo.getById(orgId, projectId)
              deleted <- projectRepo.delete(orgId, projectId)
              _       <-
                if deleted then
                  auditRepo.insert(
                    organizationId = Some(orgId),
                    projectId = None, // Project no longer exists after deletion
                    userId = user.id,
                    action = AuditAction.Delete,
                    entityType = EntityType.Project,
                    entityId = projectId.value,
                    beforeValue = before.map(_.data.asJson.noSpaces),
                    afterValue = None,
                  )
                else ().pure[ConnectionIO]
            } yield deleted
          }.map {
            case true  => Right(())
            case false => Left(ErrorResponse("Not found"))
          }
        }
      }

  val all: List[ServerEndpoint[Any, F]] = List(
    listProjects,
    getProject,
    createProject,
    updateProject,
    deleteProject,
  )
}
