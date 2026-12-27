package yipada.admin.db

import yipada.admin.model.EmailConfirmationToken
import yipada.core.model.{EmailConfirmationTokenId, UserId}

import java.time.Instant

trait EmailConfirmationRepo[F[_]] {

  /** Create a new email confirmation token. Invalidates any existing tokens for the user/email. */
  def create(
      userId: UserId,
      email: String,
      expiresAt: Instant,
  ): F[Either[String, (EmailConfirmationTokenId, String)]]

  def getByToken(token: String): F[Option[EmailConfirmationToken]]

  def markConfirmed(id: EmailConfirmationTokenId): F[Boolean]

  /** Delete expired or confirmed tokens older than the given cutoff */
  def deleteExpired(cutoff: Instant): F[Int]
}
