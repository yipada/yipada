package yipada.admin.db.psql

import cats.effect.Clock
import org.typelevel.doobie.*
import org.typelevel.doobie.implicits.*
import yipada.admin.db.EmailConfirmationRepo
import yipada.admin.model.EmailConfirmationToken
import yipada.core.model.{EmailConfirmationTokenId, UserId}

import java.security.SecureRandom
import java.time.Instant
import java.util.Base64

class EmailConfirmationRepoPsql(clock: Clock[ConnectionIO] = Clock[ConnectionIO])
    extends EmailConfirmationRepo[ConnectionIO]
    with DoobieOps {

  private def generateToken(): String = {
    val bytes = new Array[Byte](48) // 48 bytes = 64 base64 chars
    SecureRandom.getInstanceStrong.nextBytes(bytes)
    Base64.getUrlEncoder.withoutPadding.encodeToString(bytes)
  }

  override def create(
      userId: UserId,
      email: String,
      expiresAt: Instant,
  ): ConnectionIO[Either[String, (EmailConfirmationTokenId, String)]] =
    clock.realTimeInstant.flatMap { ts =>
      val token = generateToken()

      // First, invalidate any existing unused tokens for this user/email
      val invalidateExisting =
        sql"""UPDATE email_confirmation_tokens
             |SET confirmed_at = $ts
             |WHERE user_id = $userId AND email = $email AND confirmed_at IS NULL""".stripMargin.update.run

      val insertToken =
        sql"""INSERT INTO email_confirmation_tokens
             |(user_id, email, token, created_at, expires_at)
             |VALUES ($userId, $email, $token, $ts, $expiresAt)""".stripMargin.update
          .withUniqueGeneratedKeys[EmailConfirmationTokenId]("id")

      for {
        _  <- invalidateExisting
        id <- insertToken
      } yield Right((id, token))
    }

  override def getByToken(token: String): ConnectionIO[Option[EmailConfirmationToken]] =
    sql"""SELECT id, user_id, email, token, created_at, expires_at, confirmed_at
         |FROM email_confirmation_tokens
         |WHERE token = $token""".stripMargin
      .query[EmailConfirmationToken]
      .option

  override def markConfirmed(id: EmailConfirmationTokenId): ConnectionIO[Boolean] =
    clock.realTimeInstant.flatMap { ts =>
      sql"""UPDATE email_confirmation_tokens
           |SET confirmed_at = $ts
           |WHERE id = $id AND confirmed_at IS NULL""".stripMargin.update.run
        .map(_ > 0)
    }

  override def deleteExpired(cutoff: Instant): ConnectionIO[Int] =
    sql"""DELETE FROM email_confirmation_tokens
         |WHERE expires_at < $cutoff OR confirmed_at IS NOT NULL""".stripMargin.update.run
}
