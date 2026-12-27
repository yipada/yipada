package yipada.admin.auth

import cats.effect.*
import cats.syntax.all.*
import io.circe.*
import io.circe.parser.*
import org.http4s.*
import org.http4s.circe.*
import org.http4s.client.Client
import pdi.jwt.exceptions.{JwtException, JwtExpirationException}
import pdi.jwt.{JwtAlgorithm, JwtCirce, JwtClaim, JwtOptions}
import yipada.core.model.Email

import java.security.{KeyFactory, PublicKey}
import java.util.Base64
import scala.concurrent.duration.*

sealed trait JwtError extends Throwable {
  def message: String
  override def getMessage: String = message
}

object JwtError {
  case class InvalidToken(message: String)     extends JwtError
  case class ExpiredToken(message: String)     extends JwtError
  case class InvalidSignature(message: String) extends JwtError
  case class MissingClaims(message: String)    extends JwtError
  case class JwksError(message: String)        extends JwtError
}

/** User identity extracted from OIDC token (no roles - those are in the DB) */
case class OidcUser(
    externalId: String,
    email: Email,
    firstName: String,
    lastName: String,
    emailVerified: Boolean,
    nonce: Option[String] = None,
)

case class JwkKey(
    kty: String,
    kid: String,
    use: Option[String],
    n: String,
    e: String,
    alg: Option[String],
)

object JwkKey {
  given Decoder[JwkKey] = Decoder.forProduct6("kty", "kid", "use", "n", "e", "alg")(JwkKey.apply)
}

case class JwksResponse(keys: List[JwkKey])

object JwksResponse {
  given Decoder[JwksResponse] = Decoder.forProduct1("keys")(JwksResponse.apply)
}

/**
 * Validates OIDC JWTs and extracts user identity. Roles are looked up from the database, not the
 * token.
 */
class JwtValidator[F[_]: Async](
    httpClient: Client[F],
    config: OidcConfig,
    jwksUri: F[String],
    jwksCacheTtl: FiniteDuration = 1.hour,
    // An unknown kid triggers at most one refetch per this interval (the IdP may have rotated its keys).
    minRefetchInterval: FiniteDuration = 1.minute,
) {
  private val UnknownKeyPrefix = "Unknown key id: "

  // Cached JWKS keys with refresh mechanism
  private case class CachedJwks(keys: Map[String, PublicKey], expiresAt: Long, fetchedAt: Long)

  private val cacheRef: Ref[F, Option[CachedJwks]] =
    Ref.unsafe[F, Option[CachedJwks]](None)

  private def fetchJwks: F[Map[String, PublicKey]] =
    for {
      uri      <- jwksUri.flatMap(u => Async[F].fromEither(Uri.fromString(u)))
      response <- httpClient.expect[Json](uri)
      rawKeys  <- Async[F].fromEither(
        response.hcursor
          .downField("keys")
          .as[List[Json]]
          .leftMap(e => JwtError.JwksError(s"Failed to parse JWKS: ${e.message}"))
      )
      // Only RSA keys are usable (RS256); skip EC/OKP or malformed entries instead of failing the whole document.
      jwks = rawKeys.flatMap(_.as[JwkKey].toOption).filter(_.kty == "RSA")
      keys <- jwks.traverse { jwk =>
        Async[F].delay {
          val publicKey = rsaPublicKey(jwk.n, jwk.e)
          jwk.kid -> publicKey
        }
      }
    } yield keys.toMap

  private def rsaPublicKey(n: String, e: String): PublicKey = {
    import java.math.BigInteger
    val modulus  = new BigInteger(1, Base64.getUrlDecoder.decode(n))
    val exponent = new BigInteger(1, Base64.getUrlDecoder.decode(e))
    val spec     = new java.security.spec.RSAPublicKeySpec(modulus, exponent)
    KeyFactory.getInstance("RSA").generatePublic(spec)
  }

  private def getJwks(forceRefresh: Boolean): F[Map[String, PublicKey]] =
    for {
      now    <- Async[F].realTime.map(_.toMillis)
      cached <- cacheRef.get
      keys   <- cached match {
        case Some(c) if forceRefresh && now - c.fetchedAt < minRefetchInterval.toMillis => Async[F].pure(c.keys)
        case Some(c) if !forceRefresh && c.expiresAt > now                              => Async[F].pure(c.keys)
        case _                                                                          =>
          for {
            newKeys <- fetchJwks
            expiresAt = now + jwksCacheTtl.toMillis
            _ <- cacheRef.set(Some(CachedJwks(newKeys, expiresAt, now)))
          } yield newKeys
      }
    } yield keys

  def validate(token: String): F[Either[JwtError, OidcUser]] =
    (for {
      keys    <- getJwks(forceRefresh = false)
      decoded <- decodeAndValidate(token, keys).handleErrorWith {
        case JwtError.InvalidToken(msg) if msg.startsWith(UnknownKeyPrefix) =>
          getJwks(forceRefresh = true).flatMap(decodeAndValidate(token, _))
        case e => Async[F].raiseError(e)
      }
      user <- extractUser(decoded)
    } yield user).attempt.map {
      case Right(user)           => Right(user)
      case Left(e: JwtError)     => Left(e)
      case Left(e: JwtException) => Left(JwtError.InvalidToken(e.getMessage))
      case Left(e)               => Left(JwtError.InvalidToken(e.getMessage))
    }

  private def decodeAndValidate(token: String, keys: Map[String, PublicKey]): F[JwtClaim] =
    Async[F].fromEither {
      def validateIssuer(claim: JwtClaim): Either[JwtError, Unit] =
        claim.issuer match {
          case Some(iss) if iss == config.issuerUrl => Right(())
          case Some(iss)                            =>
            Left(JwtError.InvalidToken(s"Invalid issuer: $iss, expected: ${config.issuerUrl}"))
          case None => Left(JwtError.MissingClaims("Missing issuer claim"))
        }

      def validateAudience(claim: JwtClaim): Either[JwtError, Unit] =
        config.audience match {
          case None              => Right(())
          case Some(expectedAud) =>
            claim.audience match {
              case Some(auds) if auds.contains(expectedAud) => Right(())
              case Some(auds)                               =>
                Left(JwtError.InvalidToken(s"Invalid audience: ${auds.mkString(",")}, expected: $expectedAud"))
              case None => Left(JwtError.MissingClaims("Missing audience claim"))
            }
        }

      for {
        header <- JwtCirce
          .decodeAll(token, JwtOptions(signature = false))
          .map(_._1)
          .toEither
          .leftMap(_ => JwtError.InvalidToken("Cannot decode JWT header"))
        kid       <- header.keyId.toRight(JwtError.InvalidToken("JWT missing 'kid' header"))
        publicKey <- keys.get(kid).toRight(JwtError.InvalidToken(s"$UnknownKeyPrefix$kid"))
        claim     <- JwtCirce
          .decode(token, publicKey, Seq(JwtAlgorithm.RS256))
          .toEither
          .leftMap {
            case e: JwtExpirationException => JwtError.ExpiredToken(e.getMessage)
            case e                         => JwtError.InvalidSignature(e.getMessage)
          }
        _ <- validateIssuer(claim)
        _ <- validateAudience(claim)
      } yield claim
    }

  private def extractUser(claim: JwtClaim): F[OidcUser] =
    Async[F].fromEither {
      // jwt-scala puts standard claims (sub, iss, exp, etc.) in separate fields,
      // non-standard claims go into claim.content
      val sub = claim.subject.toRight(JwtError.MissingClaims("Missing subject claim"))

      sub.flatMap { externalId =>
        parse(claim.content).flatMap { json =>
          val cursor = json.hcursor

          for {
            rawEmail  <- cursor.get[String]("email").orElse(cursor.get[String]("preferred_username"))
            email     <- Email.fromString(rawEmail).left.map(DecodingFailure(_, cursor.history))
            firstName <- cursor.get[String]("given_name").orElse(Right(""))
            lastName  <- cursor.get[String]("family_name").orElse(Right(""))
            // Default to false when the claim is absent: an IdP that does not assert
            // email_verified is treated as unverified (fail closed).
            emailVerified <- cursor.get[Boolean]("email_verified").orElse(Right(false))
          } yield OidcUser(
            externalId = externalId,
            email = email,
            firstName = firstName,
            lastName = lastName,
            emailVerified = emailVerified,
            nonce = cursor.get[String]("nonce").toOption,
          )
        }.leftMap(e => JwtError.MissingClaims(s"Failed to extract user claims: ${e.getMessage}"))
      }
    }
}
