package yipada.admin.email

import cats.Applicative
import cats.syntax.all.*
import org.typelevel.log4cats.Logger

/** Errors that can occur during email operations. */
enum EmailError {
  case SendFailed(message: String)
  case InvalidRecipient(message: String)
  case RateLimited
  case ServiceUnavailable
}

/** Data for password reset emails. */
case class PasswordResetEmailData(
    recipientEmail: String,
    resetUrl: String,
)

/** Data for invitation emails. */
case class InvitationEmailData(
    recipientEmail: String,
    inviteUrl: String,
    organizationName: String,
    inviterFirstName: String,
    inviterLastName: String,
)

/** Data for email confirmation emails. */
case class EmailConfirmationData(
    recipientEmail: String,
    confirmUrl: String,
    firstName: String,
)

/**
 * Service for sending transactional emails.
 */
trait EmailService[F[_]] {

  /** Whether emails are actually delivered, rather than only logged. */
  def isEnabled: Boolean

  /** Send a password reset email. */
  def sendPasswordReset(data: PasswordResetEmailData): F[Either[EmailError, Unit]]

  /** Send an organization invitation email. */
  def sendInvitation(data: InvitationEmailData): F[Either[EmailError, Unit]]

  /** Send an email confirmation/verification email. */
  def sendEmailConfirmation(data: EmailConfirmationData): F[Either[EmailError, Unit]]
}

/**
 * No-op implementation that logs but doesn't send emails.
 * Used when email is not configured.
 */
class NoopEmailService[F[_]: Applicative: Logger] extends EmailService[F] {

  private val logger = Logger[F]

  val isEnabled: Boolean = false

  def sendPasswordReset(data: PasswordResetEmailData): F[Either[EmailError, Unit]] =
    logger.info(s"[NoopEmail] Password reset email for ${data.recipientEmail}: ${data.resetUrl}") *>
      Right(()).pure[F]

  def sendInvitation(data: InvitationEmailData): F[Either[EmailError, Unit]] =
    logger.info(
      s"[NoopEmail] Invitation email for ${data.recipientEmail} to ${data.organizationName}: ${data.inviteUrl}"
    ) *>
      Right(()).pure[F]

  def sendEmailConfirmation(data: EmailConfirmationData): F[Either[EmailError, Unit]] =
    logger.info(s"[NoopEmail] Email confirmation for ${data.recipientEmail}: ${data.confirmUrl}") *>
      Right(()).pure[F]
}

object NoopEmailService {
  def apply[F[_]: Applicative: Logger]: NoopEmailService[F] = new NoopEmailService[F]
}
