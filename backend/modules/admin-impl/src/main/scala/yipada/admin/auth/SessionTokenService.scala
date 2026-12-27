package yipada.admin.auth

import cats.effect.Sync
import cats.syntax.all.*
import io.circe.*
import io.circe.generic.semiauto.*
import io.circe.syntax.*
import pdi.jwt.{JwtAlgorithm, JwtCirce, JwtClaim}
import yipada.admin.http.Codecs.given
import yipada.admin.http.SessionTokenResponse
import yipada.core.model.UserId

import java.time.Instant
import scala.concurrent.duration.FiniteDuration

/** Payload stored in the session JWT token. */
case class SessionPayload(
    userId: UserId,
    email: String,
    authMethod: String,
    issuedAtEpochMillis: Long = 0L,
) {

  /**
   * Whether the token was issued after the user's sessions were last invalidated. Compared in milliseconds: with whole
   * seconds, a login in the same second as a logout would be rejected.
   */
  def isIssuedAfter(invalidBefore: Instant): Boolean =
    Instant.ofEpochMilli(issuedAtEpochMillis).isAfter(invalidBefore)
}

object SessionPayload {
  given Encoder[SessionPayload] = deriveEncoder
  given Decoder[SessionPayload] = Decoder.instance { c =>
    for {
      userId <- c.downField("userId").as[UserId]
      email  <- c.downField("email").as[String]
      auth   <- c.downField("authMethod").as[String]
      iat    <- c.downField("issuedAtEpochMillis").as[Long].orElse(Right(0L))
    } yield SessionPayload(userId, email, auth, iat)
  }
}

/** Error types for session token operations. */
enum SessionError {
  case InvalidToken(message: String)
  case ExpiredToken
  case InvalidatedToken
  case MalformedPayload(message: String)
}

/** Service for creating and validating session JWT tokens. */
trait SessionTokenService[F[_]] {

  /** Create a new session token for the authenticated user. */
  def createToken(user: AuthenticatedUser): F[SessionTokenResponse]

  /** Validate a session token and extract the payload. */
  def validateToken(token: String): F[Either[SessionError, SessionPayload]]
}

object SessionTokenService {
  def apply[F[_]: Sync](secret: String, ttl: FiniteDuration): SessionTokenService[F] =
    apply(secret, ttl, _ => Sync[F].pure(true))

  def apply[F[_]: Sync](
      secret: String,
      ttl: FiniteDuration,
      isSessionValid: SessionPayload => F[Boolean],
  ): SessionTokenService[F] =
    new SessionTokenService[F] {
      private val algorithm  = JwtAlgorithm.HS256
      private val ttlSeconds = ttl.toSeconds

      override def createToken(user: AuthenticatedUser): F[SessionTokenResponse] =
        Sync[F].delay {
          val now     = Instant.now()
          val payload = SessionPayload(
            userId = user.id,
            email = user.email,
            authMethod = user.authMethod.toString.toLowerCase,
            issuedAtEpochMillis = now.toEpochMilli,
          )
          val claim = JwtClaim(
            content = payload.asJson.noSpaces,
            issuedAt = Some(now.getEpochSecond),
            expiration = Some(now.plusSeconds(ttlSeconds).getEpochSecond),
            subject = Some(user.id.toString),
          )
          val token = JwtCirce.encode(claim, secret, algorithm)
          SessionTokenResponse(
            accessToken = token,
            expiresIn = ttlSeconds,
          )
        }

      override def validateToken(token: String): F[Either[SessionError, SessionPayload]] =
        Sync[F].delay {
          JwtCirce.decode(token, secret, Seq(algorithm)) match {
            case scala.util.Success(claim) =>
              if claim.expiration.exists(_ < Instant.now().getEpochSecond) then Left(SessionError.ExpiredToken)
              else
                io.circe.parser.decode[SessionPayload](claim.content) match {
                  case Right(payload) => Right(payload)
                  case Left(err)      => Left(SessionError.MalformedPayload(err.getMessage))
                }
            case scala.util.Failure(e) =>
              Left(SessionError.InvalidToken(e.getMessage))
          }
        }.flatMap {
          case Right(payload) =>
            isSessionValid(payload).map {
              case true  => Right(payload)
              case false => Left(SessionError.InvalidatedToken)
            }
          case Left(err) => Sync[F].pure(Left(err))
        }
    }
}
