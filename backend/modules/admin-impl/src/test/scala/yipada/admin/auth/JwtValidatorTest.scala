package yipada.admin.auth

import cats.effect.IO
import cats.effect.testing.scalatest.AsyncIOSpec
import org.http4s.circe.*
import org.scalatest.flatspec.AsyncFlatSpec
import org.scalatest.matchers.should.Matchers
import yipada.test.TestSupport

import scala.concurrent.duration.*

class JwtValidatorTest extends AsyncFlatSpec with AsyncIOSpec with Matchers with TestSupport with JwtTestSupport {

  private def createValidator(
      issuer: String = testIssuer,
      clientId: String = testAudience,
      jwksJson: io.circe.Json = createJwksJson(),
  ): JwtValidator[IO] =
    new JwtValidator[IO](
      httpClient = mockHttpClient(jwksJson),
      config = testOidcConfig(issuerUrl = issuer, clientId = clientId),
      jwksUri = testJwksUri,
      jwksCacheTtl = 1.hour,
    )

  // ==================== Valid Token Tests ====================

  "validate" should "accept valid token with correct issuer" in {
    val validator = createValidator()
    val token     = createJwt(subject = "user-123", email = "test@example.com")

    validator.validate(token).asserting { result =>
      result shouldBe a[Right[?, ?]]
      val user = result.toOption.get
      user.externalId shouldBe "user-123"
      user.email.value shouldBe "test@example.com"
      user.firstName shouldBe "Test"
      user.lastName shouldBe "User"
    }
  }

  it should "accept token with valid audience when configured" in {
    val validator = createValidator()
    val token     = createJwt(
      subject = "user-123",
      email = "test@example.com",
      audience = Some(testAudience),
    )

    validator.validate(token).asserting { result =>
      result shouldBe a[Right[?, ?]]
      result.toOption.get.externalId shouldBe "user-123"
    }
  }

  // ==================== Invalid Token Tests ====================

  it should "reject expired token" in {
    val validator = createValidator()
    val token     = createJwt(subject = "user-123", email = "test@example.com", expired = true)

    validator.validate(token).asserting { result =>
      result shouldBe a[Left[?, ?]]
      // Either ExpiredToken or InvalidToken depending on jwt-scala implementation
      val error = result.swap.toOption.get
      (error.isInstanceOf[JwtError.ExpiredToken] || error.isInstanceOf[JwtError.InvalidToken]) shouldBe true
    }
  }

  it should "reject token with wrong issuer" in {
    val validator = createValidator(issuer = "https://correct-issuer.com")
    val token     = createJwt(
      subject = "user-123",
      email = "test@example.com",
      issuer = "https://wrong-issuer.com",
    )

    validator.validate(token).asserting { result =>
      result shouldBe a[Left[?, ?]]
      result.swap.toOption.get shouldBe a[JwtError.InvalidToken]
      result.swap.toOption.get.message should include("Invalid issuer")
    }
  }

  it should "reject token with wrong audience" in {
    val validator = createValidator(clientId = "expected-audience")
    val token     = createJwt(
      subject = "user-123",
      email = "test@example.com",
      audience = Some("wrong-audience"),
    )

    validator.validate(token).asserting { result =>
      result shouldBe a[Left[?, ?]]
      result.swap.toOption.get shouldBe a[JwtError.InvalidToken]
      result.swap.toOption.get.message should include("Invalid audience")
    }
  }

  it should "reject token with missing audience when required" in {
    val validator = createValidator(clientId = "required-audience")
    val token     = createJwt(
      subject = "user-123",
      email = "test@example.com",
      audience = None,
    )

    validator.validate(token).asserting { result =>
      result shouldBe a[Left[?, ?]]
      result.swap.toOption.get shouldBe a[JwtError.MissingClaims]
      result.swap.toOption.get.message should include("audience")
    }
  }

  it should "reject token with missing subject" in {
    val validator = createValidator()
    val token     = createJwtWithoutSubject(email = "test@example.com")

    validator.validate(token).asserting { result =>
      result shouldBe a[Left[?, ?]]
      result.swap.toOption.get shouldBe a[JwtError.MissingClaims]
      result.swap.toOption.get.message should include("subject")
    }
  }

  it should "reject token with unknown kid" in {
    val validator = createValidator()
    val token     = createJwt(
      subject = "user-123",
      email = "test@example.com",
      kid = "unknown-key-id",
    )

    validator.validate(token).asserting { result =>
      result shouldBe a[Left[?, ?]]
      result.swap.toOption.get shouldBe a[JwtError.InvalidToken]
      result.swap.toOption.get.message should include("Unknown key id")
    }
  }

  it should "reject malformed token" in {
    val validator = createValidator()

    validator.validate("not.a.valid.jwt.token").asserting { result =>
      result shouldBe a[Left[?, ?]]
      result.swap.toOption.get shouldBe a[JwtError.InvalidToken]
    }
  }

  it should "reject empty token" in {
    val validator = createValidator()

    validator.validate("").asserting { result =>
      result shouldBe a[Left[?, ?]]
      result.swap.toOption.get shouldBe a[JwtError.InvalidToken]
    }
  }

  // ==================== User Extraction Tests ====================

  "extractUser" should "use email when present" in {
    val validator = createValidator()
    val token     = createJwt(
      subject = "user-123",
      email = "primary@example.com",
      usePreferredUsername = false,
    )

    validator.validate(token).asserting { result =>
      result shouldBe a[Right[?, ?]]
      result.toOption.get.email.value shouldBe "primary@example.com"
    }
  }

  it should "fallback to preferred_username when email missing" in {
    val validator = createValidator()
    val token     = createJwt(
      subject = "user-123",
      email = "username@example.com",
      usePreferredUsername = true,
    )

    validator.validate(token).asserting { result =>
      result shouldBe a[Right[?, ?]]
      result.toOption.get.email.value shouldBe "username@example.com"
    }
  }

  it should "handle missing firstName and lastName" in {
    val validator = createValidator()
    val token     = createMinimalJwt(subject = "user-123", email = "test@example.com")

    validator.validate(token).asserting { result =>
      result shouldBe a[Right[?, ?]]
      val user = result.toOption.get
      user.email.value shouldBe "test@example.com"
      user.firstName shouldBe ""
      user.lastName shouldBe ""
    }
  }

  it should "extract email_verified when the claim is true" in {
    val validator = createValidator()
    val token     = createJwt(subject = "user-123", email = "test@example.com", emailVerified = Some(true))

    validator.validate(token).asserting { result =>
      result shouldBe a[Right[?, ?]]
      result.toOption.get.emailVerified shouldBe true
    }
  }

  it should "extract email_verified when the claim is false" in {
    val validator = createValidator()
    val token     = createJwt(subject = "user-123", email = "test@example.com", emailVerified = Some(false))

    validator.validate(token).asserting { result =>
      result shouldBe a[Right[?, ?]]
      result.toOption.get.emailVerified shouldBe false
    }
  }

  it should "default email_verified to false when the claim is missing" in {
    val validator = createValidator()
    val token     = createJwt(subject = "user-123", email = "test@example.com", emailVerified = None)

    validator.validate(token).asserting { result =>
      result shouldBe a[Right[?, ?]]
      result.toOption.get.emailVerified shouldBe false
    }
  }

  // ==================== JWKS Caching Tests ====================

  "JWKS caching" should "use cached keys within TTL" in {
    var fetchCount     = 0
    val countingClient = org.http4s.client.Client.fromHttpApp(
      org.http4s.HttpApp[IO] { _ =>
        fetchCount += 1
        IO.pure(org.http4s.Response[IO](org.http4s.Status.Ok).withEntity(createJwksJson()))
      }
    )

    val validator = new JwtValidator[IO](
      httpClient = countingClient,
      config = testOidcConfig(),
      jwksUri = testJwksUri,
      jwksCacheTtl = 1.hour,
    )

    val token = createJwt(subject = "user-123", email = "test@example.com")

    for {
      _ <- validator.validate(token)
      _ <- validator.validate(token)
      _ <- validator.validate(token)
    } yield fetchCount shouldBe 1
  }

  // ==================== JWKS Handling Tests ====================

  private def mutableJwksClient(ref: cats.effect.Ref[IO, io.circe.Json]): org.http4s.client.Client[IO] =
    org.http4s.client.Client.fromHttpApp(
      org.http4s.HttpApp[IO](_ => ref.get.map(j => org.http4s.Response[IO](org.http4s.Status.Ok).withEntity(j)))
    )

  "validate" should "refetch the JWKS when a token carries an unknown kid" in {
    for {
      ref <- IO.ref(createJwksJson(kid = "old-key"))
      validator = new JwtValidator[IO](
        mutableJwksClient(ref),
        testOidcConfig(issuerUrl = testIssuer),
        testJwksUri,
        1.hour,
        0.seconds,
      )
      first  <- validator.validate(createJwt("user-1", "a@example.com", kid = "old-key"))
      _      <- ref.set(createJwksJson(kid = "rotated-key"))
      second <- validator.validate(createJwt("user-1", "a@example.com", kid = "rotated-key"))
    } yield {
      first shouldBe a[Right[?, ?]]
      second shouldBe a[Right[?, ?]]
    }
  }

  it should "ignore non-RSA keys in the JWKS instead of failing" in {
    val ecKey = io.circe.Json.obj(
      "kty" -> io.circe.Json.fromString("EC"),
      "kid" -> io.circe.Json.fromString("ec-1"),
      "crv" -> io.circe.Json.fromString("P-256"),
      "x"   -> io.circe.Json.fromString("abc"),
      "y"   -> io.circe.Json.fromString("def"),
    )
    val rsaKeys = createJwksJson().hcursor.downField("keys").as[List[io.circe.Json]].toOption.get
    val jwks    = io.circe.Json.obj("keys" -> io.circe.Json.arr((ecKey :: rsaKeys)*))

    createValidator(jwksJson = jwks)
      .validate(createJwt("user-1", "a@example.com"))
      .asserting(_ shouldBe a[Right[?, ?]])
  }
}
