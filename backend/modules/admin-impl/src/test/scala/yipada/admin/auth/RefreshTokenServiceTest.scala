package yipada.admin.auth

import cats.effect.IO
import cats.effect.testing.scalatest.AsyncIOSpec
import org.http4s.SameSite
import org.scalamock.scalatest.AsyncMockFactory
import org.scalatest.flatspec.AsyncFlatSpec
import org.scalatest.matchers.should.Matchers
import org.scalatest.{EitherValues, OptionValues}
import org.typelevel.doobie.ConnectionIO
import org.typelevel.doobie.free.connection.pure as connPure
import org.typelevel.log4cats.Logger
import org.typelevel.log4cats.noop.NoOpLogger
import yipada.admin.DbSupport
import yipada.admin.db.{RefreshTokenRecord, RefreshTokenRepo}
import yipada.core.model.{RefreshTokenId, UserId}
import yipada.test.TestSupport

import java.time.Instant
import scala.concurrent.duration.*

class RefreshTokenServiceTest
    extends AsyncFlatSpec
    with AsyncIOSpec
    with Matchers
    with EitherValues
    with OptionValues
    with AsyncMockFactory
    with TestSupport
    with DbSupport {

  given Logger[IO] = NoOpLogger[IO]

  private val testConfig = RefreshTokenConfig(
    ttl = 7.days,
    cookieName = "test_refresh_token",
    cookiePath = "/api/test",
    secure = true,
  )

  private def createService(repo: RefreshTokenRepo[ConnectionIO]): RefreshTokenService[IO] =
    RefreshTokenService[IO](repo, testTransact, testConfig)

  // Fixtures
  val userId1  = userId(1)
  val tokenId1 = refreshTokenId(42)

  // ==================== createToken tests ====================

  "createToken" should "return a cookie with the configured name" in {
    val repo    = mock[RefreshTokenRepo[ConnectionIO]]
    val service = createService(repo)

    (repo.store).expects(userId1, *, *).returning(connPure(tokenId1)).once()

    service.createToken(userId1).asserting { cookie =>
      cookie.name shouldBe testConfig.cookieName
      cookie.path.value shouldBe testConfig.cookiePath
      cookie.maxAge.value shouldBe testConfig.ttl.toSeconds
      cookie.httpOnly shouldBe true
      cookie.secure shouldBe testConfig.secure
      cookie.sameSite.value shouldBe SameSite.Lax
      cookie.content should not be empty
    }
  }

  it should "generate different tokens on each call" in {
    val repo    = mock[RefreshTokenRepo[ConnectionIO]]
    val service = createService(repo)

    (repo.store).expects(userId1, *, *).returning(connPure(tokenId1)).twice()

    for {
      cookie1 <- service.createToken(userId1)
      cookie2 <- service.createToken(userId1)
    } yield cookie1.content should not equal cookie2.content
  }

  it should "generate URL-safe base64 tokens" in {
    val repo    = mock[RefreshTokenRepo[ConnectionIO]]
    val service = createService(repo)

    (repo.store).expects(userId1, *, *).returning(connPure(tokenId1)).once()

    service.createToken(userId1).asserting { cookie =>
      // URL-safe base64 doesn't contain +, /, or =
      cookie.content should not include "+"
      cookie.content should not include "/"
      cookie.content should not include "="
    }
  }

  // ==================== validateAndRotate tests ====================

  "validateAndRotate" should "return Left(InvalidToken) for unknown token" in {
    val repo    = mock[RefreshTokenRepo[ConnectionIO]]
    val service = createService(repo)

    (repo.findByHash).expects(*).returning(connPure(None)).once()

    service.validateAndRotate("unknown-token").asserting { result =>
      result.left.value shouldBe RefreshTokenError.InvalidToken
    }
  }

  it should "return Right with userId for valid token" in {
    val repo      = mock[RefreshTokenRepo[ConnectionIO]]
    val service   = createService(repo)
    val expiresAt = Instant.now().plusSeconds(3600)

    (repo.findByHash)
      .expects(*)
      .returning(connPure(Some(RefreshTokenRecord(tokenId1, userId1, expiresAt, None))))
      .once()
    (repo.revoke).expects(tokenId1).returning(connPure(true)).once()
    (repo.store).expects(userId1, *, *).returning(connPure(refreshTokenId(2))).once()

    service.validateAndRotate("valid-token").asserting { result =>
      val (userId, cookie) = result.value

      userId shouldBe userId1
      cookie.name shouldBe testConfig.cookieName
      cookie.content should not be empty
    }
  }

  it should "return Left(ExpiredToken) when token is expired" in {
    val repo      = mock[RefreshTokenRepo[ConnectionIO]]
    val service   = createService(repo)
    val expiredAt = Instant.now().minusSeconds(60)

    (repo.findByHash)
      .expects(*)
      .returning(connPure(Some(RefreshTokenRecord(tokenId1, userId1, expiredAt, None))))
      .once()

    service.validateAndRotate("expired-token").asserting { result =>
      result.left.value shouldBe RefreshTokenError.ExpiredToken
    }
  }

  it should "return Left(InvalidToken) when revoked token is within grace period" in {
    val repo      = mock[RefreshTokenRepo[ConnectionIO]]
    val service   = createService(repo)
    val expiresAt = Instant.now().plusSeconds(3600)
    val revokedAt = Instant.now().minusSeconds(10) // 10s ago — within 30s grace period

    (repo.findByHash)
      .expects(*)
      .returning(connPure(Some(RefreshTokenRecord(tokenId1, userId1, expiresAt, Some(revokedAt)))))
      .once()
    // No revokeAllForUser call expected — grace period protects the user

    service.validateAndRotate("revoked-token").asserting { result =>
      result.left.value shouldBe RefreshTokenError.InvalidToken
    }
  }

  it should "revoke all user sessions when revoked token is outside grace period" in {
    val repo      = mock[RefreshTokenRepo[ConnectionIO]]
    val service   = createService(repo)
    val expiresAt = Instant.now().plusSeconds(3600)
    val revokedAt = Instant.now().minusSeconds(60) // 60s ago — well outside 30s grace period

    (repo.findByHash)
      .expects(*)
      .returning(connPure(Some(RefreshTokenRecord(tokenId1, userId1, expiresAt, Some(revokedAt)))))
      .once()
    (repo.revokeAllForUser).expects(userId1).returning(connPure(())).once()

    service.validateAndRotate("revoked-token").asserting { result =>
      result.left.value shouldBe RefreshTokenError.ReuseDetected
    }
  }

  it should "return Left(InvalidToken) when token rotation loses a race" in {
    val repo      = mock[RefreshTokenRepo[ConnectionIO]]
    val service   = createService(repo)
    val expiresAt = Instant.now().plusSeconds(3600)

    (repo.findByHash)
      .expects(*)
      .returning(connPure(Some(RefreshTokenRecord(tokenId1, userId1, expiresAt, None))))
      .once()
    (repo.revoke).expects(tokenId1).returning(connPure(false)).once()
    // No revokeAllForUser call expected — this is unambiguously a concurrent race

    service.validateAndRotate("racy-token").asserting { result =>
      result.left.value shouldBe RefreshTokenError.InvalidToken
    }
  }

  // ==================== replaceAllForUser tests ====================

  "replaceAllForUser" should "delete the old tokens and return a cookie with a new one" in {
    val repo    = mock[RefreshTokenRepo[ConnectionIO]]
    val service = createService(repo)

    inSequence {
      (repo.deleteAllForUser).expects(userId1).returning(connPure(())).once()
      (repo.store).expects(userId1, *, *).returning(connPure(tokenId1)).once()
    }

    service.replaceAllForUser(userId1).asserting { cookie =>
      cookie.name shouldBe testConfig.cookieName
      cookie.content should not be empty
    }
  }

  // ==================== revokeAllForUser tests ====================

  "revokeAllForUser" should "complete successfully" in {
    val repo    = mock[RefreshTokenRepo[ConnectionIO]]
    val service = createService(repo)

    (repo.revokeAllForUser).expects(userId1).returning(connPure(())).once()

    service.revokeAllForUser(userId(1)).asserting { _ =>
      succeed
    }
  }

  // ==================== clearCookie tests ====================

  "clearCookie" should "clear the cookie" in {
    val repo    = mock[RefreshTokenRepo[ConnectionIO]]
    val service = createService(repo)

    val cleared = service.clearCookie

    cleared.maxAge.value shouldBe 0
    cleared.content shouldBe empty
    cleared.name shouldBe testConfig.cookieName
    cleared.path.value shouldBe testConfig.cookiePath
    cleared.httpOnly shouldBe true
  }

  // ==================== Configuration tests ====================

  "RefreshTokenService with insecure config" should "return non-secure cookie" in {
    val insecureConfig  = testConfig.copy(secure = false)
    val repo            = mock[RefreshTokenRepo[ConnectionIO]]
    val insecureService = RefreshTokenService[IO](repo, testTransact, insecureConfig)

    (repo.store).expects(userId1, *, *).returning(connPure(tokenId1)).once()

    insecureService.createToken(userId(1)).asserting { cookie =>
      cookie.secure shouldBe false
    }
  }

  "RefreshTokenService with short TTL" should "set correct maxAge" in {
    val shortTtlConfig  = testConfig.copy(ttl = 1.hour)
    val repo            = mock[RefreshTokenRepo[ConnectionIO]]
    val shortTtlService = RefreshTokenService[IO](repo, testTransact, shortTtlConfig)

    (repo.store).expects(userId1, *, *).returning(connPure(tokenId1)).once()

    shortTtlService.createToken(userId1).asserting { cookie =>
      cookie.maxAge.value shouldBe 3600 // 1 hour in seconds
    }
  }
}
