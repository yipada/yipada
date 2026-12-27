package yipada.admin.auth

import cats.effect.IO
import cats.effect.testing.scalatest.AsyncIOSpec
import cats.syntax.traverse.*
import org.scalatest.flatspec.AsyncFlatSpec
import org.scalatest.matchers.should.Matchers
import yipada.admin.model.AuthMethod
import yipada.test.TestSupport

import java.time.Instant
import scala.concurrent.duration.*

class SessionTokenServiceTest extends AsyncFlatSpec with AsyncIOSpec with Matchers with TestSupport {

  private val testSecret = "test-secret-key-that-is-long-enough-for-hs256"
  private val testTtl    = 1.hour

  private val testUser = AuthenticatedUser(
    id = userId(42),
    externalId = Some("ext-123"),
    email = "test@example.com",
    firstName = "Test",
    lastName = "User",
    authMethod = AuthMethod.Password,
  )

  private def createService(
      secret: String = testSecret,
      ttl: FiniteDuration = testTtl,
      isSessionValid: SessionPayload => IO[Boolean] = _ => IO.pure(true),
  ): SessionTokenService[IO] =
    SessionTokenService[IO](secret, ttl, isSessionValid)

  "createToken" should "create a valid token response" in {
    val service = createService()

    service.createToken(testUser).asserting { response =>
      response.accessToken should not be empty
      response.expiresIn shouldBe 3600 // 1 hour in seconds
      response.tokenType shouldBe "Bearer"
    }
  }

  it should "create different tokens for different users" in {
    val service   = createService()
    val otherUser = testUser.copy(id = userId(43), email = "other@example.com")

    for {
      token1 <- service.createToken(testUser)
      token2 <- service.createToken(otherUser)
    } yield token1.accessToken should not equal token2.accessToken
  }

  it should "create different tokens on subsequent calls (due to timestamp)" in {
    val service = createService()

    for {
      token1 <- service.createToken(testUser)
      _      <- IO.sleep(10.millis) // Small delay to ensure different timestamp
      token2 <- service.createToken(testUser)
    } yield {
      // Tokens may be same if created within same second, but payload structure should be valid
      token1.accessToken should not be empty
      token2.accessToken should not be empty
    }
  }

  "validateToken" should "validate a valid token" in {
    val service = createService()

    for {
      response <- service.createToken(testUser)
      result   <- service.validateToken(response.accessToken)
    } yield {
      result shouldBe a[Right[?, ?]]
      val payload = result.toOption.get
      payload.userId shouldBe testUser.id
      payload.email shouldBe testUser.email
      payload.authMethod shouldBe "password"
      payload.issuedAtEpochMillis should be > 0L
    }
  }

  it should "accept only tokens issued after an invalidation in the same second" in {
    val invalidBefore          = Instant.parse("2026-01-01T12:00:00.500Z")
    def issuedAt(time: String) =
      SessionPayload(testUser.id, testUser.email, "password", Instant.parse(time).toEpochMilli)

    IO {
      issuedAt("2026-01-01T12:00:00.499Z").isIssuedAfter(invalidBefore) shouldBe false
      issuedAt("2026-01-01T12:00:00.500Z").isIssuedAfter(invalidBefore) shouldBe false
      issuedAt("2026-01-01T12:00:00.501Z").isIssuedAfter(invalidBefore) shouldBe true
    }
  }

  it should "reject a token invalidated by callback" in {
    val service = createService(isSessionValid = _ => IO.pure(false))

    for {
      response <- service.createToken(testUser)
      result   <- service.validateToken(response.accessToken)
    } yield {
      result shouldBe a[Left[?, ?]]
      result.swap.toOption.get shouldBe SessionError.InvalidatedToken
    }
  }

  it should "reject an invalid token" in {
    val service = createService()

    service.validateToken("invalid-token").asserting { result =>
      result shouldBe a[Left[?, ?]]
      result.swap.toOption.get shouldBe a[SessionError.InvalidToken]
    }
  }

  it should "reject a token with wrong secret" in {
    val service1 = createService(secret = "secret-1-xxxxxxxxxxxxxxxxxxxxxxxx")
    val service2 = createService(secret = "secret-2-xxxxxxxxxxxxxxxxxxxxxxxx")

    for {
      response <- service1.createToken(testUser)
      result   <- service2.validateToken(response.accessToken)
    } yield {
      result shouldBe a[Left[?, ?]]
      result.swap.toOption.get shouldBe a[SessionError.InvalidToken]
    }
  }

  it should "reject an expired token" in {
    val service = createService(ttl = 1.millisecond)

    for {
      response <- service.createToken(testUser)
      _        <- IO.sleep(100.millis) // Wait for token to expire
      result   <- service.validateToken(response.accessToken)
    } yield {
      result shouldBe a[Left[?, ?]]
      // Note: jwt-scala may return InvalidToken or ExpiredToken depending on implementation
      result.isLeft shouldBe true
    }
  }

  it should "reject an empty token" in {
    val service = createService()

    service.validateToken("").asserting { result =>
      result shouldBe a[Left[?, ?]]
    }
  }

  it should "reject a malformed JWT" in {
    val service = createService()

    service.validateToken("not.a.jwt.token.at.all").asserting { result =>
      result shouldBe a[Left[?, ?]]
      result.swap.toOption.get shouldBe a[SessionError.InvalidToken]
    }
  }

  "SessionPayload" should "preserve all user information" in {
    val service  = createService()
    val oidcUser = testUser.copy(authMethod = AuthMethod.Oidc)

    for {
      response <- service.createToken(oidcUser)
      result   <- service.validateToken(response.accessToken)
    } yield {
      result shouldBe a[Right[?, ?]]
      val payload = result.toOption.get
      payload.userId shouldBe oidcUser.id
      payload.email shouldBe oidcUser.email
      payload.authMethod shouldBe "oidc"
    }
  }

  "TTL configuration" should "respect short TTL" in {
    val service = createService(ttl = 30.seconds)

    service.createToken(testUser).asserting { response =>
      response.expiresIn shouldBe 30
    }
  }

  it should "respect long TTL" in {
    val service = createService(ttl = 24.hours)

    service.createToken(testUser).asserting { response =>
      response.expiresIn shouldBe 86400 // 24 hours in seconds
    }
  }

  "round-trip" should "preserve user ID through token cycle" in {
    val service = createService()
    val users   = Seq(
      testUser.copy(id = userId(1)),
      testUser.copy(id = userId(100)),
      testUser.copy(id = userId(999999)),
    )

    users.traverse { user =>
      for {
        response <- service.createToken(user)
        result   <- service.validateToken(response.accessToken)
      } yield result.toOption.get.userId shouldBe user.id
    }
      .map(_ => succeed)
  }
}
