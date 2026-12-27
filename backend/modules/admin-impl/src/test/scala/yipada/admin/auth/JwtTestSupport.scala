package yipada.admin.auth

import cats.effect.IO
import io.circe.*
import io.circe.syntax.*
import org.http4s.*
import org.http4s.circe.*
import org.http4s.client.Client
import pdi.jwt.{JwtAlgorithm, JwtCirce, JwtClaim, JwtHeader}

import java.security.interfaces.RSAPublicKey
import java.security.{KeyPair, KeyPairGenerator}
import java.util.Base64

trait JwtTestSupport {

  val testIssuer: String   = "https://test-issuer.example.com"
  val testAudience: String = "test-audience"
  val testKid: String      = "test-key-1"

  // Generate RSA key pair lazily (once per test class)
  lazy val testKeyPair: KeyPair = {
    val gen = KeyPairGenerator.getInstance("RSA")
    gen.initialize(2048)
    gen.generateKeyPair()
  }

  /** Create JWKS JSON response containing the test public key */
  def createJwksJson(keyPair: KeyPair = testKeyPair, kid: String = testKid): Json = {
    val publicKey = keyPair.getPublic.asInstanceOf[RSAPublicKey]
    val n = Base64.getUrlEncoder.withoutPadding().encodeToString(publicKey.getModulus.toByteArray.dropWhile(_ == 0))
    val e = Base64.getUrlEncoder.withoutPadding().encodeToString(publicKey.getPublicExponent.toByteArray)

    Json.obj(
      "keys" -> Json.arr(
        Json.obj(
          "kty" -> "RSA".asJson,
          "kid" -> kid.asJson,
          "use" -> "sig".asJson,
          "n"   -> n.asJson,
          "e"   -> e.asJson,
          "alg" -> "RS256".asJson,
        )
      )
    )
  }

  /**
   * Create a valid JWT with the given claims.
   *
   * `emailVerified` controls the `email_verified` claim: `Some(b)` includes it, `None`
   * omits it entirely (to exercise the missing-claim path).
   */
  def createJwt(
      subject: String,
      email: String,
      issuer: String = testIssuer,
      audience: Option[String] = Some(testAudience),
      expired: Boolean = false,
      kid: String = testKid,
      firstName: String = "Test",
      lastName: String = "User",
      usePreferredUsername: Boolean = false,
      emailVerified: Option[Boolean] = None,
      nonce: Option[String] = None,
  ): String = {
    val now = java.time.Instant.now()
    val exp = if expired then now.minusSeconds(3600) else now.plusSeconds(3600)
    val iat = now.minusSeconds(60)

    val baseFields = List(
      (if usePreferredUsername then "preferred_username" else "email") -> email.asJson,
      "given_name"                                                     -> firstName.asJson,
      "family_name"                                                    -> lastName.asJson,
    )
    val withVerified = emailVerified.fold(baseFields)(v => baseFields :+ ("email_verified" -> v.asJson))
    val contentJson  = Json.obj(nonce.fold(withVerified)(n => withVerified :+ ("nonce" -> n.asJson))*)

    val claim = JwtClaim(
      subject = Some(subject),
      issuer = Some(issuer),
      audience = audience.map(Set(_)),
      expiration = Some(exp.getEpochSecond),
      issuedAt = Some(iat.getEpochSecond),
      content = contentJson.noSpaces,
    )

    val header = JwtHeader(
      algorithm = Some(JwtAlgorithm.RS256),
      typ = Some("JWT"),
      keyId = Some(kid),
    )

    JwtCirce.encode(header, claim, testKeyPair.getPrivate)
  }

  /** Create a JWT without a subject claim */
  def createJwtWithoutSubject(
      email: String,
      issuer: String = testIssuer,
  ): String = {
    val now = java.time.Instant.now()
    val exp = now.plusSeconds(3600)

    val contentJson = Json.obj("email" -> email.asJson)

    val claim = JwtClaim(
      subject = None,
      issuer = Some(issuer),
      audience = Some(Set(testAudience)),
      expiration = Some(exp.getEpochSecond),
      content = contentJson.noSpaces,
    )

    val header = JwtHeader(
      algorithm = Some(JwtAlgorithm.RS256),
      typ = Some("JWT"),
      keyId = Some(testKid),
    )

    JwtCirce.encode(header, claim, testKeyPair.getPrivate)
  }

  /** Create a JWT with minimal claims (missing optional fields) */
  def createMinimalJwt(
      subject: String,
      email: String,
      issuer: String = testIssuer,
  ): String = {
    val now = java.time.Instant.now()
    val exp = now.plusSeconds(3600)

    // Only email, no firstName/lastName
    val contentJson = Json.obj("email" -> email.asJson)

    val claim = JwtClaim(
      subject = Some(subject),
      issuer = Some(issuer),
      audience = Some(Set(testAudience)),
      expiration = Some(exp.getEpochSecond),
      content = contentJson.noSpaces,
    )

    val header = JwtHeader(
      algorithm = Some(JwtAlgorithm.RS256),
      typ = Some("JWT"),
      keyId = Some(testKid),
    )

    JwtCirce.encode(header, claim, testKeyPair.getPrivate)
  }

  /** Create a mock HTTP client that returns JWKS JSON */
  def mockHttpClient(jwksJson: Json): Client[IO] =
    Client.fromHttpApp(HttpApp[IO] { _ =>
      IO.pure(Response[IO](Status.Ok).withEntity(jwksJson))
    })

  /** Create a mock HTTP client that fails */
  def failingHttpClient(error: Throwable): Client[IO] =
    Client.fromHttpApp(HttpApp[IO] { _ =>
      IO.raiseError(error)
    })

  /** Create OidcConfig for tests */
  def testOidcConfig(
      issuerUrl: String = testIssuer,
      clientId: String = testAudience,
  ): OidcConfig =
    OidcConfig(
      issuerUrl = issuerUrl,
      clientId = clientId,
      clientSecret = "test-secret",
      redirectUrl = "https://api.example.com/api/v1/auth/oidc/callback",
      frontendUrl = "https://app.example.com",
    )

  val testJwksUri: cats.effect.IO[String] = cats.effect.IO.pure("https://test-issuer.example.com/jwks")
}
