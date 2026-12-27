package yipada.admin.auth

import cats.effect.Sync
import cats.syntax.all.*
import cats.~>
import org.http4s.{ResponseCookie, SameSite}
import org.typelevel.doobie.ConnectionIO
import org.typelevel.doobie.implicits.*
import org.typelevel.log4cats.Logger
import yipada.admin.db.RefreshTokenRepo
import yipada.core.model.UserId

import java.security.{MessageDigest, SecureRandom}
import java.time.{Duration, Instant}
import java.util.Base64
import scala.concurrent.duration.FiniteDuration

/** Error types for refresh token operations. */
enum RefreshTokenError {
  case InvalidToken
  case ExpiredToken
  case RevokedToken
  case ReuseDetected
}

/** Configuration for refresh tokens. */
case class RefreshTokenConfig(
    ttl: FiniteDuration,
    cookieName: String = "refresh_token",
    cookiePath: String = "/api/v1/auth",
    secure: Boolean = true,
    cookieDomain: Option[String] = None, // e.g., ".yipada.dev" for cross-subdomain auth
)

/** Service for managing refresh tokens with httpOnly cookies. */
trait RefreshTokenService[F[_]] {

  /** Create a new refresh token for a user, returns the cookie to set. */
  def createToken(userId: UserId): F[ResponseCookie]

  /** Validate a refresh token and return the user ID. Rotates the token. */
  def validateAndRotate(token: String): F[Either[RefreshTokenError, (UserId, ResponseCookie)]]

  /** Revoke all refresh tokens for a user. */
  def revokeAllForUser(userId: UserId): F[Unit]

  /**
   * Delete all refresh tokens for a user and create a new one, returns the cookie to set. The old tokens are deleted
   * instead of revoked: another device that still uses one would otherwise trigger reuse detection, which revokes the new
   * token too.
   */
  def replaceAllForUser(userId: UserId): F[ResponseCookie]

  /** Create a cookie that clears the refresh token. */
  def clearCookie: ResponseCookie
}

object RefreshTokenService {
  def apply[F[_]: Sync: Logger](
      repo: RefreshTokenRepo[ConnectionIO],
      transact: ConnectionIO ~> F,
      config: RefreshTokenConfig,
  ): RefreshTokenService[F] =
    new RefreshTokenService[F] {
      private val random     = new SecureRandom()
      private val ttlSeconds = config.ttl.toSeconds
      private val ttlMillis  = config.ttl.toMillis

      private def generateToken: F[String] =
        Sync[F].delay {
          val bytes = new Array[Byte](32)
          random.nextBytes(bytes)
          Base64.getUrlEncoder.withoutPadding().encodeToString(bytes)
        }

      private def hashToken(token: String): String = {
        val digest = MessageDigest.getInstance("SHA-256")
        val hash   = digest.digest(token.getBytes("UTF-8"))
        hash.map("%02x".format(_)).mkString
      }

      private def createCookie(token: String): ResponseCookie =
        ResponseCookie(
          name = config.cookieName,
          content = token,
          path = Some(config.cookiePath),
          domain = config.cookieDomain,
          maxAge = Some(ttlSeconds),
          secure = config.secure,
          httpOnly = true,
          sameSite = Some(SameSite.Lax),
        )

      override def createToken(userId: UserId): F[ResponseCookie] =
        for {
          token <- generateToken
          tokenHash = hashToken(token)
          expiresAt <- Sync[F].delay(Instant.now().plusMillis(ttlMillis))
          _         <- transact(repo.store(userId, tokenHash, expiresAt))
        } yield createCookie(token)

      override def validateAndRotate(token: String): F[Either[RefreshTokenError, (UserId, ResponseCookie)]] = {
        val tokenHash = hashToken(token)
        for {
          now         <- Sync[F].delay(Instant.now())
          newRawToken <- generateToken
          newTokenHash = hashToken(newRawToken)
          newExpiresAt = now.plusMillis(ttlMillis)
          // Run all DB ops in a single transaction so revoke+store is atomic
          result <- transact {
            repo.findByHash(tokenHash).flatMap {
              case None =>
                (Left((RefreshTokenError.InvalidToken, "Refresh token not found in database")): Either[
                  (RefreshTokenError, String),
                  (UserId, ResponseCookie),
                ]).pure[ConnectionIO]
              case Some(record) if record.revokedAt.nonEmpty =>
                val secondsSinceRevoked =
                  record.revokedAt.fold(0L)(revokedAt => Duration.between(revokedAt, now).getSeconds)
                if (secondsSinceRevoked < 30)
                  Left(
                    (
                      RefreshTokenError.InvalidToken,
                      "Refresh token already rotated (benign race, within grace period)",
                    )
                  ).pure[ConnectionIO]
                else
                  repo
                    .revokeAllForUser(record.userId)
                    .as(
                      Left(
                        (
                          RefreshTokenError.ReuseDetected,
                          s"Refresh token reuse detected for user ${record.userId}, revoking all tokens",
                        )
                      )
                    )
              case Some(record) if !record.expiresAt.isAfter(now) =>
                Left((RefreshTokenError.ExpiredToken, "Refresh token expired")).pure[ConnectionIO]
              case Some(record) =>
                repo.revoke(record.id).flatMap {
                  case false =>
                    Left(
                      (RefreshTokenError.InvalidToken, "Refresh token concurrent revoke race")
                    ).pure[ConnectionIO]
                  case true =>
                    repo
                      .store(record.userId, newTokenHash, newExpiresAt)
                      .as(Right((record.userId, createCookie(newRawToken))))
                }
            }
          }
          _ <- result match {
            case Left((_, msg)) => Logger[F].warn(msg)
            case Right(_)       => Sync[F].unit
          }
        } yield result.leftMap(_._1)
      }

      override def revokeAllForUser(userId: UserId): F[Unit] =
        transact(repo.revokeAllForUser(userId))

      override def replaceAllForUser(userId: UserId): F[ResponseCookie] =
        for {
          token     <- generateToken
          expiresAt <- Sync[F].delay(Instant.now().plusMillis(ttlMillis))
          _         <- transact(repo.deleteAllForUser(userId) >> repo.store(userId, hashToken(token), expiresAt))
        } yield createCookie(token)

      override def clearCookie: ResponseCookie =
        ResponseCookie(
          name = config.cookieName,
          content = "",
          path = Some(config.cookiePath),
          domain = config.cookieDomain,
          maxAge = Some(0), // Immediate expiry
          secure = config.secure,
          httpOnly = true,
          sameSite = Some(SameSite.Lax),
        )
    }
}
