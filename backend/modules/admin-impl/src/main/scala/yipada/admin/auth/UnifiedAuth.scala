package yipada.admin.auth

import cats.effect.Async
import cats.syntax.all.*
import cats.~>
import org.typelevel.doobie.ConnectionIO
import yipada.admin.db.UserRepo
import yipada.admin.http.endpoints.BaseEndpoints.ErrorResponse

/** How users sign in. Chosen per instance, never per user. */
enum AuthMode {
  case Simple // Email and password; users are created in the app
  case Oidc   // Single sign-on through an OIDC identity provider; users are provisioned on first login
}

/**
 * Authenticates API requests with the session tokens issued by this server, in both auth modes. In OIDC mode the
 * session is created after a successful OIDC login (see [[OidcLoginService]]).
 */
class UnifiedAuth[F[_]: Async](
    sessionService: SessionTokenService[F],
    userRepo: UserRepo[ConnectionIO],
    transact: ConnectionIO ~> F,
) {

  /** Security logic function for use with Tapir serverSecurityLogic. */
  val securityLogic: String => F[Either[ErrorResponse, AuthenticatedUser]] = validateSessionToken

  /** Validate a session token and return the authenticated user. Exposed for reuse by AuthServerEndpoints. */
  def validateSessionToken(token: String): F[Either[ErrorResponse, AuthenticatedUser]] =
    sessionService.validateToken(token).flatMap {
      case Left(SessionError.ExpiredToken) =>
        Async[F].pure(Left(ErrorResponse("Token expired")))
      case Left(SessionError.InvalidatedToken) =>
        Async[F].pure(Left(ErrorResponse("Session expired, please log in again")))
      case Left(SessionError.InvalidToken(_)) =>
        Async[F].pure(Left(ErrorResponse("Invalid token")))
      case Left(SessionError.MalformedPayload(_)) =>
        Async[F].pure(Left(ErrorResponse("Malformed token")))
      case Right(payload) =>
        transact(userRepo.getById(payload.userId)).map {
          case None       => Left(ErrorResponse("User not found"))
          case Some(user) =>
            Right(
              AuthenticatedUser(
                id = user.id,
                externalId = user.data.externalId,
                email = user.data.details.email.value,
                firstName = user.data.details.firstName,
                lastName = user.data.details.lastName,
                authMethod = user.data.authMethod,
              )
            )
        }
    }

}

object UnifiedAuth {

  def apply[F[_]: Async](
      sessionService: SessionTokenService[F],
      userRepo: UserRepo[ConnectionIO],
      transact: ConnectionIO ~> F,
  ): UnifiedAuth[F] = new UnifiedAuth(sessionService, userRepo, transact)
}
