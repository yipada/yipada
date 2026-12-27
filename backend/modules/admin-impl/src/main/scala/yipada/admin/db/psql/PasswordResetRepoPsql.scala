package yipada.admin.db.psql

import cats.effect.Clock
import org.typelevel.doobie.*
import org.typelevel.doobie.implicits.*
import yipada.admin.db.PasswordResetRepo
import yipada.admin.model.PasswordResetToken
import yipada.core.model.{PasswordResetTokenId, UserId}

import java.security.SecureRandom
import java.time.Instant
import java.util.Base64

class PasswordResetRepoPsql(clock: Clock[ConnectionIO] = Clock[ConnectionIO])
    extends PasswordResetRepo[ConnectionIO]
    with DoobieOps {

  private def generateToken(): String = {
    val bytes = new Array[Byte](48) // 48 bytes = 64 base64 chars
    SecureRandom.getInstanceStrong.nextBytes(bytes)
    Base64.getUrlEncoder.withoutPadding.encodeToString(bytes)
  }

  override def create(
      userId: UserId,
      createdBy: UserId,
      expiresAt: Instant,
  ): ConnectionIO[Either[String, (PasswordResetTokenId, String)]] =
    clock.realTimeInstant.flatMap { ts =>
      val token = generateToken()

      // First, invalidate any existing unused tokens for this user
      val invalidateExisting =
        sql"""UPDATE password_reset_tokens
             |SET used_at = $ts
             |WHERE user_id = $userId AND used_at IS NULL""".stripMargin.update.run

      val insertToken =
        sql"""INSERT INTO password_reset_tokens
             |(user_id, token, created_by, created_at, expires_at)
             |VALUES ($userId, $token, $createdBy, $ts, $expiresAt)""".stripMargin.update
          .withUniqueGeneratedKeys[PasswordResetTokenId]("id")

      for {
        _  <- invalidateExisting
        id <- insertToken
      } yield Right((id, token))
    }

  override def getByToken(token: String): ConnectionIO[Option[PasswordResetToken]] =
    sql"""SELECT id, user_id, token, created_by, created_at, expires_at, used_at
         |FROM password_reset_tokens
         |WHERE token = $token""".stripMargin
      .query[PasswordResetToken]
      .option

  override def markUsed(id: PasswordResetTokenId): ConnectionIO[Boolean] =
    clock.realTimeInstant.flatMap { ts =>
      sql"""UPDATE password_reset_tokens
           |SET used_at = $ts
           |WHERE id = $id AND used_at IS NULL""".stripMargin.update.run
        .map(_ > 0)
    }

  override def deleteExpired(cutoff: Instant): ConnectionIO[Int] =
    sql"""DELETE FROM password_reset_tokens
         |WHERE expires_at < $cutoff OR used_at IS NOT NULL""".stripMargin.update.run
}
