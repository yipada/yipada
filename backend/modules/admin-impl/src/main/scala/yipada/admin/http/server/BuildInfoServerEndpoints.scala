package yipada.admin.http.server

import cats.effect.Async
import cats.syntax.all.*
import cats.~>
import org.typelevel.doobie.ConnectionIO
import sttp.tapir.server.ServerEndpoint
import yipada.admin.auth.AuthenticatedUser
import yipada.admin.db.SystemAdminRepo
import yipada.admin.http.endpoints.BaseEndpoints.ErrorResponse
import yipada.admin.http.endpoints.BuildInfoEndpoints
import yipada.admin.http.endpoints.BuildInfoEndpoints.VersionResponse
import yipada.buildinfo.BuildInfo

/**
 * Serves the backend version (git commit) and build time to system admins.
 *
 * The git commit is read at runtime from the deployment environment (the `GIT_SHA` build arg is
 * exposed as `SENTRY_RELEASE`); the build time is compiled in by the
 * Docker build (`BUILD_TIME`), and missing in a build made any other way.
 */
class BuildInfoServerEndpoints[F[_]: Async](
    systemAdminRepo: SystemAdminRepo[ConnectionIO],
    securityLogic: String => F[Either[ErrorResponse, AuthenticatedUser]],
    transact: ConnectionIO ~> F,
    buildTime: Option[String] = BuildInfo.buildTime
) {

  private val gitSha: String =
    sys.env.get("GIT_SHA").orElse(sys.env.get("SENTRY_RELEASE")).filter(_.nonEmpty).getOrElse("dev")

  private def requireSystemAdmin[A](
      user: AuthenticatedUser
  )(action: => F[Either[ErrorResponse, A]]): F[Either[ErrorResponse, A]] =
    transact(systemAdminRepo.isSystemAdmin(user.id)).flatMap {
      case true  => action
      case false => Async[F].pure(Left(ErrorResponse("System admin access required")))
    }

  val getVersion: ServerEndpoint[Any, F] =
    BuildInfoEndpoints.getVersion
      .serverSecurityLogic(securityLogic)
      .serverLogic { user => _ =>
        requireSystemAdmin(user) {
          Async[F].pure(Right(VersionResponse(version = gitSha, buildTime = buildTime)))
        }
      }

  val all = List(getVersion)
}
