package yipada.admin.http.server

import cats.effect.Async
import cats.syntax.all.*
import cats.~>
import org.typelevel.doobie.ConnectionIO
import sttp.tapir.server.ServerEndpoint
import yipada.admin.auth.{AuthMode, PasswordAuth, PasswordPolicy}
import yipada.admin.db.{SystemAdminRepo, UserRepo}
import yipada.admin.http.endpoints.BaseEndpoints.ErrorResponse
import yipada.admin.http.endpoints.{SetupEndpoints, SetupResponse, SetupStatusResponse}

class SetupServerEndpoints[F[_]: Async](
    userRepo: UserRepo[ConnectionIO],
    systemAdminRepo: SystemAdminRepo[ConnectionIO],
    passwordAuth: PasswordAuth[F],
    authMode: AuthMode,
    emailEnabled: Boolean,
    transact: ConnectionIO ~> F,
) {

  // Password setup creates the first admin. With OIDC the first admin is named in OIDC_ADMIN_EMAILS instead.
  private def isSetupRequired: F[Boolean] =
    authMode match {
      case AuthMode.Oidc   => Async[F].pure(false)
      case AuthMode.Simple => transact(userRepo.list).map(_.isEmpty)
    }

  val status: ServerEndpoint[Any, F] =
    SetupEndpoints.status.serverLogic { _ =>
      isSetupRequired.map { required =>
        Right(
          SetupStatusResponse(
            setupRequired = required,
            message =
              if required then "No users exist. Initial setup is required."
              else "Setup complete. System is ready to use.",
            authMode = authMode match {
              case AuthMode.Oidc   => "oidc"
              case AuthMode.Simple => "password"
            },
            emailEnabled = emailEnabled,
          )
        )
      }
    }

  val setup: ServerEndpoint[Any, F] =
    SetupEndpoints.setup.serverLogic { request =>
      isSetupRequired.flatMap {
        case false =>
          Async[F].pure(Left(ErrorResponse("Setup already complete. Users exist in the system.")))
        case true =>
          PasswordPolicy.validate(request.password) match {
            case Left(err) => Async[F].pure(Left(ErrorResponse(err)))
            case Right(_)  =>
              for {
                hash   <- passwordAuth.hashPassword(request.password)
                result <- transact {
                  for {
                    // Create user
                    userIdEither <- userRepo.createPasswordUser(
                      request.email,
                      hash,
                      request.firstName,
                      request.lastName,
                    )
                    finalResult <- userIdEither match {
                      case Left(error) =>
                        error.asLeft[SetupResponse].pure[ConnectionIO]
                      case Right(userId) =>
                        // Mark setup user as email-verified and system admin
                        (userRepo.setEmailVerified(userId, verified = true) >>
                          systemAdminRepo.addSystemAdmin(userId)).as(
                          SetupResponse(
                            userId = userId,
                            message = "User created successfully. You can now log in and create your organization.",
                          ).asRight[String]
                        )
                    }
                  } yield finalResult
                }
              } yield result.left.map(ErrorResponse(_))
          }
      }
    }

  val all: List[ServerEndpoint[Any, F]] = List(status, setup)
}
