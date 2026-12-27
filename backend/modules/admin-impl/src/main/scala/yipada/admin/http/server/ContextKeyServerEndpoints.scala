package yipada.admin.http.server

import cats.effect.Async
import cats.syntax.all.*
import cats.~>
import org.typelevel.doobie.ConnectionIO
import sttp.tapir.server.ServerEndpoint
import yipada.admin.auth.{Action, AuthenticatedUser}
import yipada.admin.db.ContextKeySuggestionsRepo
import yipada.admin.http.endpoints.BaseEndpoints.ErrorResponse
import yipada.admin.http.endpoints.ContextKeyEndpoints

class ContextKeyServerEndpoints[F[_]: Async](
    repo: ContextKeySuggestionsRepo[ConnectionIO],
    permissionChecks: PermissionChecks[F],
    securityLogic: String => F[Either[ErrorResponse, AuthenticatedUser]],
    transact: ConnectionIO ~> F,
) {

  val listSuggestions: ServerEndpoint[Any, F] =
    ContextKeyEndpoints.listSuggestions
      .serverSecurityLogic(securityLogic)
      .serverLogic { user => (orgId, projectId) =>
        permissionChecks.requireProjectPermission(user, orgId, projectId)(
          Action.Project.Read
        ) {
          transact(repo.getSuggestions(orgId, projectId)).map(Right(_))
        }
      }

  val all: List[ServerEndpoint[Any, F]] = List(listSuggestions)
}
