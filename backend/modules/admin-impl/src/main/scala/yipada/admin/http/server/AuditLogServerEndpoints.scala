package yipada.admin.http.server

import cats.effect.Async
import cats.syntax.all.*
import cats.~>
import org.typelevel.doobie.ConnectionIO
import sttp.tapir.server.ServerEndpoint
import yipada.admin.auth.{Action, AuthenticatedUser}
import yipada.admin.db.AuditLogRepo
import yipada.admin.http.endpoints.BaseEndpoints.ErrorResponse
import yipada.admin.http.endpoints.{AuditLogEndpoints, AuditLogEntry, AuditLogUser}
import yipada.admin.model.AuditEntryWithUser

class AuditLogServerEndpoints[F[_]: Async](
    repo: AuditLogRepo[ConnectionIO],
    permissionChecks: PermissionChecks[F],
    securityLogic: String => F[Either[ErrorResponse, AuthenticatedUser]],
    transact: ConnectionIO ~> F,
) {

  private def toApiEntry(entry: AuditEntryWithUser): AuditLogEntry =
    AuditLogEntry(
      id = entry.id,
      timestamp = entry.timestamp,
      user = entry.user.map(u => AuditLogUser(u.firstName, u.lastName, u.email)),
      action = entry.action,
      entityType = entry.entityType,
      entityId = entry.entityId,
      beforeValue = entry.beforeValue,
      afterValue = entry.afterValue,
    )

  val listAuditLog: ServerEndpoint[Any, F] =
    AuditLogEndpoints.listAuditLog
      .serverSecurityLogic(securityLogic)
      .serverLogic { user => (orgId, projectId, limit, offset) =>
        permissionChecks.requireProjectPermission(user, orgId, projectId)(
          Action.Project.AuditLogRead
        ) {
          transact(repo.listByProjectWithUser(orgId, projectId, limit.getOrElse(50), offset.getOrElse(0)))
            .map(entries => Right(entries.map(toApiEntry)))
        }
      }

  val all: List[ServerEndpoint[Any, F]] = List(
    listAuditLog
  )
}
