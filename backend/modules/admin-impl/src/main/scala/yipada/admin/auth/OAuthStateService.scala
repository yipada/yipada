package yipada.admin.auth

import cats.effect.Async
import cats.syntax.all.*

import java.security.{MessageDigest, SecureRandom}
import java.util.Base64
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec
import scala.concurrent.duration.*

/**
 * Service for managing OAuth state tokens (CSRF protection).
 *
 * Uses HMAC-signed stateless tokens that can be validated by any server instance.
 * Token format: base64url(nonce):timestamp:base64url(payload):hmac_signature
 * Empty payload uses empty string: nonce:timestamp::signature
 */
class OAuthStateService[F[_]: Async](secret: String, ttl: FiniteDuration = 5.minutes) {

  private val random = new SecureRandom()
  // Derive a purpose-specific key so the JWT signing secret is never used directly for OAuth state tokens.
  private val secretKey = {
    val mac = Mac.getInstance("HmacSHA256")
    mac.init(new SecretKeySpec(secret.getBytes("UTF-8"), "HmacSHA256"))
    new SecretKeySpec(mac.doFinal("oauth-state-v1".getBytes("UTF-8")), "HmacSHA256")
  }

  /** Generate a new signed state token with no payload. */
  def generateState: F[String] = generateState(Map.empty)

  /** Generate a new signed state token with key-value payload. */
  def generateState(payload: Map[String, String]): F[String] =
    Async[F].delay {
      val nonce = new Array[Byte](16)
      random.nextBytes(nonce)
      val nonceB64   = Base64.getUrlEncoder.withoutPadding.encodeToString(nonce)
      val timestamp  = System.currentTimeMillis()
      val payloadB64 = encodePayload(payload)
      val signature  = sign(s"$nonceB64:$timestamp:$payloadB64")
      s"$nonceB64:$timestamp:$payloadB64:$signature"
    }

  /**
   * Generate a state token bound to the initiating browser. Returns the state and a random binding value. The caller
   * must set the binding value in a cookie on the browser that starts the flow; only a hash of it is embedded in the
   * state. A forged or replayed callback in another browser (login CSRF) then fails [[validateBoundState]].
   */
  def generateBoundState(payload: Map[String, String]): F[(String, String)] =
    Async[F].delay {
      val bytes = new Array[Byte](32)
      random.nextBytes(bytes)
      Base64.getUrlEncoder.withoutPadding.encodeToString(bytes)
    }.flatMap { binding =>
      generateState(payload + (OAuthStateService.BindingKey -> yipada.core.Crypto.sha256(binding))).map(_ -> binding)
    }

  /** Derive a stable secret value (e.g. a PKCE verifier or nonce) from a binding value and a purpose label. */
  def deriveFromBinding(purpose: String, binding: String): String =
    sign(s"derive:$purpose:$binding")

  /** Validate a state token and require that the browser's binding cookie matches the hash inside the state. */
  def validateBoundState(state: String, binding: Option[String]): F[Option[Map[String, String]]] =
    validateStateWithPayload(state).map(_.filter { payload =>
      (for {
        b        <- binding
        expected <- payload.get(OAuthStateService.BindingKey)
      } yield MessageDigest.isEqual(yipada.core.Crypto.sha256(b).getBytes, expected.getBytes)).getOrElse(false)
    })

  /** Validate a state token. Returns true if signature is valid and not expired. */
  def validateState(state: String): F[Boolean] =
    validateStateWithPayload(state).map(_.isDefined)

  /** Validate a state token and return its payload. Returns None if invalid/expired. */
  def validateStateWithPayload(state: String): F[Option[Map[String, String]]] =
    Async[F].delay {
      state.split(":", -1) match {
        // New 4-segment format: nonce:timestamp:payload:signature
        case Array(nonce, ts, payloadB64, sig) =>
          val expectedSig = sign(s"$nonce:$ts:$payloadB64")
          val validSig    = MessageDigest.isEqual(sig.getBytes, expectedSig.getBytes)
          val validTime   = System.currentTimeMillis() - ts.toLong < ttl.toMillis
          if validSig && validTime then Some(decodePayload(payloadB64))
          else None
        // Legacy 3-segment format: nonce:timestamp:signature (no payload)
        case Array(nonce, ts, sig) =>
          val expectedSig = sign(s"$nonce:$ts")
          val validSig    = MessageDigest.isEqual(sig.getBytes, expectedSig.getBytes)
          val validTime   = System.currentTimeMillis() - ts.toLong < ttl.toMillis
          if validSig && validTime then Some(Map.empty)
          else None
        case _ => None
      }
    }
      .handleError(_ => None)

  private def sign(data: String): String = {
    val mac = Mac.getInstance("HmacSHA256")
    mac.init(secretKey)
    Base64.getUrlEncoder.withoutPadding.encodeToString(mac.doFinal(data.getBytes("UTF-8")))
  }

  private def encodePayload(payload: Map[String, String]): String =
    if payload.isEmpty then ""
    else {
      val json = payload.map { case (k, v) => s"$k=$v" }.mkString("&")
      Base64.getUrlEncoder.withoutPadding.encodeToString(json.getBytes("UTF-8"))
    }

  private def decodePayload(encoded: String): Map[String, String] =
    if encoded.isEmpty then Map.empty
    else {
      val decoded = new String(Base64.getUrlDecoder.decode(encoded), "UTF-8")
      decoded
        .split("&")
        .flatMap { pair =>
          pair.split("=", 2) match {
            case Array(k, v) => Some(k -> v)
            case _           => None
          }
        }
        .toMap
    }
}

object OAuthStateService {
  private[auth] val BindingKey = "bind"

  def create[F[_]: Async](secret: String): F[OAuthStateService[F]] =
    Async[F].pure(new OAuthStateService[F](secret))
}
