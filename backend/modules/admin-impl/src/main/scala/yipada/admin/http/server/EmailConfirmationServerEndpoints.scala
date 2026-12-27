package yipada.admin.http.server

import cats.effect.{Async, Clock}
import cats.syntax.all.*
import cats.~>
import org.typelevel.doobie.ConnectionIO
import org.typelevel.log4cats.Logger
import sttp.tapir.server.ServerEndpoint
import yipada.admin.auth.AuthenticatedUser
import yipada.admin.db.{EmailConfirmationRepo, UserRepo}
import yipada.admin.email.{EmailConfirmationData, EmailService}
import yipada.admin.http.endpoints.*
import yipada.admin.http.endpoints.BaseEndpoints.ErrorResponse

import java.time.Instant
import java.time.temporal.ChronoUnit

class EmailConfirmationServerEndpoints[F[_]: Async: Logger](
    emailConfirmationRepo: EmailConfirmationRepo[ConnectionIO],
    userRepo: UserRepo[ConnectionIO],
    emailService: EmailService[F],
    securityLogic: String => F[Either[ErrorResponse, AuthenticatedUser]],
    transact: ConnectionIO ~> F,
    baseUrl: String = "",
) {

  private val logger          = Logger[F]
  private val expirationHours = 24

  // ============================================================================
  // AUTHENTICATED ENDPOINTS
  // ============================================================================

  val requestConfirmation: ServerEndpoint[Any, F] =
    EmailConfirmationEndpoints.requestConfirmation
      .serverSecurityLogic(securityLogic)
      .serverLogic { user => _ =>
        // Get user details to get their email and first name
        transact(userRepo.getById(user.id)).flatMap {
          case None =>
            Async[F].pure(Left(ErrorResponse("User not found")))
          case Some(userRecord) =>
            // Check if already verified
            transact(userRepo.isEmailVerified(user.id)).flatMap { isVerified =>
              if isVerified then Async[F].pure(Left(ErrorResponse("Email is already verified")))
              else {
                val expiresAt = Instant.now().plus(expirationHours, ChronoUnit.HOURS)
                transact(
                  emailConfirmationRepo.create(user.id, userRecord.data.details.email.value, expiresAt)
                ).flatMap {
                  case Right((_, token)) =>
                    val confirmUrl = s"$baseUrl/confirm-email/$token"
                    // Send confirmation email
                    val emailData = EmailConfirmationData(
                      recipientEmail = userRecord.data.details.email.value,
                      confirmUrl = confirmUrl,
                      firstName = userRecord.data.details.firstName,
                    )
                    emailService
                      .sendEmailConfirmation(emailData)
                      .flatMap {
                        case Right(_) =>
                          logger.info(s"Email confirmation sent to ${userRecord.data.details.email}")
                        case Left(err) =>
                          logger.warn(s"Failed to send email confirmation: $err")
                      }
                      .as(Right(()))
                  case Left(err) =>
                    Async[F].pure(Left(ErrorResponse(err)))
                }
              }
            }
        }
      }

  val getVerificationStatus: ServerEndpoint[Any, F] =
    EmailConfirmationEndpoints.getVerificationStatus
      .serverSecurityLogic(securityLogic)
      .serverLogic { user => _ =>
        transact(userRepo.isEmailVerified(user.id)).map { verified =>
          Right(EmailVerificationStatusResponse(verified))
        }
      }

  // ============================================================================
  // PUBLIC ENDPOINTS
  // ============================================================================

  val getConfirmationInfo: ServerEndpoint[Any, F] =
    EmailConfirmationEndpoints.getConfirmationInfo.serverLogic { token =>
      Clock[F].realTimeInstant.flatMap { ts =>
        transact(emailConfirmationRepo.getByToken(token)).map {
          case None =>
            Left(ErrorResponse("Confirmation link not found"))
          case Some(confirmToken) =>
            Right(
              EmailConfirmationInfoResponse(
                email = confirmToken.email,
                expired = confirmToken.isExpired(ts),
                confirmed = confirmToken.isConfirmed,
              )
            )
        }
      }
    }

  val confirmEmail: ServerEndpoint[Any, F] =
    EmailConfirmationEndpoints.confirmEmail.serverLogic { token =>
      Clock[F].realTimeInstant.flatMap { ts =>
        transact(emailConfirmationRepo.getByToken(token)).flatMap {
          case None =>
            Async[F].pure(Left(ErrorResponse("Confirmation link not found")))
          case Some(confirmToken) if confirmToken.isExpired(ts) =>
            Async[F].pure(Left(ErrorResponse("This confirmation link has expired")))
          case Some(confirmToken) if confirmToken.isConfirmed =>
            // Already confirmed - still mark email as verified (idempotent) and return success
            transact(userRepo.setEmailVerified(confirmToken.userId, true)).map { _ =>
              Right(ConfirmEmailResponse(success = true, message = "Email confirmed successfully"))
            }
          case Some(confirmToken) =>
            transact {
              for {
                _        <- emailConfirmationRepo.markConfirmed(confirmToken.id)
                emailSet <- userRepo.setEmailVerified(confirmToken.userId, true)
              } yield emailSet
            }.map { emailSet =>
              if emailSet then Right(ConfirmEmailResponse(success = true, message = "Email confirmed successfully"))
              else Left(ErrorResponse("Failed to confirm email"))
            }
        }
      }
    }

  val all: List[ServerEndpoint[Any, F]] = List(
    requestConfirmation,
    getVerificationStatus,
    getConfirmationInfo,
    confirmEmail,
  )
}
