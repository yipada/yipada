package yipada.admin.db

import yipada.admin.model.PasswordResetToken
import yipada.core.model.{PasswordResetTokenId, UserId}

import java.time.Instant

trait PasswordResetRepo[F[_]] {

  /** Create a new password reset token. Invalidates any existing tokens for the user. */
  def create(
      userId: UserId,
      createdBy: UserId,
      expiresAt: Instant,
  ): F[Either[String, (PasswordResetTokenId, String)]]

  def getByToken(token: String): F[Option[PasswordResetToken]]

  def markUsed(id: PasswordResetTokenId): F[Boolean]

  /** Delete expired or used tokens older than the given cutoff */
  def deleteExpired(cutoff: Instant): F[Int]
}
