package yipada.admin.http.server

import cats.effect.{Async, Clock}
import cats.syntax.all.*
import cats.~>
import org.typelevel.doobie.ConnectionIO
import org.typelevel.log4cats.Logger
import sttp.tapir.server.ServerEndpoint
import yipada.admin.auth.{PasswordAuth, PasswordPolicy, RefreshTokenService}
import yipada.admin.db.{PasswordResetRepo, SessionInvalidationRepo, UserRepo}
import yipada.admin.email.{EmailService, PasswordResetEmailData}
import yipada.admin.http.endpoints.*
import yipada.admin.http.endpoints.BaseEndpoints.ErrorResponse
import yipada.admin.model.AuthMethod

import java.time.Instant
import java.time.temporal.ChronoUnit

object PasswordResetServerEndpoints {
  val expirationHours: Long = 24

  def resetUrl(baseUrl: String, token: String): String = s"$baseUrl/reset-password/$token"
}

class PasswordResetServerEndpoints[F[_]: Async: Logger](
    passwordResetRepo: PasswordResetRepo[ConnectionIO],
    userRepo: UserRepo[ConnectionIO],
    passwordAuth: PasswordAuth[F],
    emailService: EmailService[F],
    refreshTokenService: RefreshTokenService[F],
    sessionInvalidationRepo: SessionInvalidationRepo[ConnectionIO],
    transact: ConnectionIO ~> F,
    baseUrl: String = "",
) {

  private val logger = Logger[F]

  // ============================================================================
  // PUBLIC ENDPOINTS
  // ============================================================================

  /**
   * Request a password reset email (self-service).
   * Always returns success to prevent email enumeration.
   */
  val requestPasswordReset: ServerEndpoint[Any, F] =
    PasswordResetEndpoints.requestPasswordReset.serverLogic { request =>
      // Look up user by email - silently succeed if not found or not password auth
      transact(userRepo.findByEmail(request.email)).flatMap {
        case Some(user) if user.data.authMethod == AuthMethod.Password =>
          val expiresAt = Instant.now().plus(PasswordResetServerEndpoints.expirationHours, ChronoUnit.HOURS)
          transact(passwordResetRepo.create(user.id, user.id, expiresAt)).flatMap {
            case Right((_, token)) =>
              val resetUrl  = PasswordResetServerEndpoints.resetUrl(baseUrl, token)
              val emailData = PasswordResetEmailData(
                recipientEmail = user.data.details.email.value,
                resetUrl = resetUrl,
              )
              emailService
                .sendPasswordReset(emailData)
                .flatMap {
                  case Right(_) if !emailService.isEnabled =>
                    Async[F].unit
                  case Right(_) =>
                    logger.info(s"Password reset email sent to ${user.data.details.email}")
                  case Left(err) =>
                    logger.warn(s"Failed to send password reset email: $err")
                }
                .as(Right(()))
            case Left(err) =>
              logger.warn(s"Failed to create password reset token: $err") >>
                Async[F].pure(Right(()))
          }
        case Some(_) =>
          // User exists but uses OAuth - silently succeed
          logger.debug(s"Password reset requested for OAuth user: ${request.email}") >>
            Async[F].pure(Right(()))
        case None =>
          // User not found - silently succeed to prevent email enumeration
          logger.debug(s"Password reset requested for non-existent email: ${request.email}") >>
            Async[F].pure(Right(()))
      }
    }

  val getPasswordResetInfo: ServerEndpoint[Any, F] =
    PasswordResetEndpoints.getPasswordResetInfo.serverLogic { token =>
      Clock[F].realTimeInstant.flatMap { ts =>
        transact {
          for {
            tokenOpt <- passwordResetRepo.getByToken(token)
            result   <- tokenOpt match {
              case None             => None.pure[ConnectionIO]
              case Some(resetToken) =>
                userRepo.getById(resetToken.userId).map { userOpt =>
                  userOpt.map { user =>
                    PasswordResetInfoResponse(
                      email = user.data.details.email.value,
                      expired = resetToken.isExpired(ts),
                      used = resetToken.isUsed,
                    )
                  }
                }
            }
          } yield result
        }.map {
          case Some(info) => Right(info)
          case None       => Left(ErrorResponse("Reset link not found"))
        }
      }
    }

  val setPassword: ServerEndpoint[Any, F] =
    PasswordResetEndpoints.setPassword.serverLogic { case (token, request) =>
      Clock[F].realTimeInstant.flatMap { ts =>
        transact(passwordResetRepo.getByToken(token)).flatMap {
          case None =>
            Async[F].pure(Left(ErrorResponse("Reset link not found")))
          case Some(resetToken) if resetToken.isUsed =>
            Async[F].pure(Left(ErrorResponse("This reset link has already been used")))
          case Some(resetToken) if resetToken.isExpired(ts) =>
            Async[F].pure(Left(ErrorResponse("This reset link has expired")))
          case Some(resetToken) =>
            // Validate password
            PasswordPolicy.validate(request.newPassword) match {
              case Left(err) => Async[F].pure(Left(ErrorResponse(err)))
              case Right(_)  =>
                for {
                  hash   <- passwordAuth.hashPassword(request.newPassword)
                  result <- transact {
                    for {
                      updated <- userRepo.setPasswordHash(resetToken.userId, hash)
                      _       <- if updated then passwordResetRepo.markUsed(resetToken.id) else false.pure[ConnectionIO]
                    } yield updated
                  }
                  // A password reset is a compromise-response action: revoke every
                  // refresh token and invalidate every outstanding access token so a
                  // pre-reset session cannot survive the reset.
                  _ <-
                    if result then
                      refreshTokenService.revokeAllForUser(resetToken.userId) >>
                        transact(sessionInvalidationRepo.invalidateAllForUser(resetToken.userId, ts))
                    else Async[F].unit
                } yield
                  if result then Right(SetPasswordResponse(success = true, message = "Password updated successfully"))
                  else Left(ErrorResponse("Failed to update password"))
            }
        }
      }
    }

  val all: List[ServerEndpoint[Any, F]] = List(
    requestPasswordReset,
    getPasswordResetInfo,
    setPassword,
  )
}
