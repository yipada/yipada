package yipada.admin.auth

import cats.effect.IO
import cats.effect.testing.scalatest.AsyncIOSpec
import org.scalamock.scalatest.AsyncMockFactory
import org.scalatest.flatspec.AsyncFlatSpec
import org.scalatest.matchers.should.Matchers
import org.typelevel.doobie.ConnectionIO
import org.typelevel.doobie.free.connection.pure as connPure
import yipada.admin.DbSupport
import yipada.admin.db.UserRepo
import yipada.admin.model.*
import yipada.core.model.{Email, UserId}
import yipada.test.TestSupport

class UnifiedAuthTest
    extends AsyncFlatSpec
    with AsyncIOSpec
    with Matchers
    with AsyncMockFactory
    with TestSupport
    with DbSupport {

  // Test fixtures
  private val testUserId = userId(42)
  private val testEmail  = Email.fromStringUnsafe("test@example.com")
  orgId(1)
  groupId(10)

  User(
    id = testUserId,
    data = UserData(
      externalId = Some("ext-123"),
      authMethod = AuthMethod.Oidc,
      details = UserDetails(
        email = testEmail,
        firstName = "Test",
        lastName = "User",
      ),
    ),
  )

  private val testPasswordUser = User(
    id = testUserId,
    data = UserData(
      externalId = None,
      authMethod = AuthMethod.Password,
      details = UserDetails(
        email = testEmail,
        firstName = "Test",
        lastName = "User",
      ),
    ),
  )

  private val testSessionPayload = SessionPayload(
    userId = testUserId,
    email = testEmail.value,
    authMethod = "password",
  )

  // Mock service implementations
  class MockSessionService(result: Either[SessionError, SessionPayload]) extends SessionTokenService[IO] {
    override def createToken(user: AuthenticatedUser): IO[yipada.admin.http.SessionTokenResponse] =
      IO.pure(yipada.admin.http.SessionTokenResponse("token", 3600))
    override def validateToken(token: String): IO[Either[SessionError, SessionPayload]] =
      IO.pure(result)
  }

  // ==================== Simple Mode Tests ====================

  "UnifiedAuth" should "accept valid session token" in {
    val sessionService = new MockSessionService(Right(testSessionPayload))
    val userRepo       = mock[UserRepo[ConnectionIO]]

    (userRepo.getById).expects(testUserId).returning(connPure(Some(testPasswordUser))).once()

    val auth = UnifiedAuth[IO](sessionService, userRepo, testTransact)

    auth.securityLogic("valid-token").asserting { result =>
      result shouldBe a[Right[?, ?]]
      val user = result.toOption.get
      user.id shouldBe testUserId
      user.email shouldBe testEmail.value
      user.authMethod shouldBe AuthMethod.Password
    }
  }

  it should "reject invalid session token" in {
    val sessionService = new MockSessionService(Left(SessionError.InvalidToken("bad token")))
    val userRepo       = mock[UserRepo[ConnectionIO]]

    val auth = UnifiedAuth[IO](sessionService, userRepo, testTransact)

    auth.securityLogic("invalid-token").asserting { result =>
      result shouldBe a[Left[?, ?]]
      result.swap.toOption.get.message shouldBe "Invalid token"
    }
  }

  it should "reject expired session token" in {
    val sessionService = new MockSessionService(Left(SessionError.ExpiredToken))
    val userRepo       = mock[UserRepo[ConnectionIO]]

    val auth = UnifiedAuth[IO](sessionService, userRepo, testTransact)

    auth.securityLogic("expired-token").asserting { result =>
      result shouldBe a[Left[?, ?]]
      result.swap.toOption.get.message shouldBe "Token expired"
    }
  }

  it should "reject invalidated session token" in {
    val sessionService = new MockSessionService(Left(SessionError.InvalidatedToken))
    val userRepo       = mock[UserRepo[ConnectionIO]]

    val auth = UnifiedAuth[IO](sessionService, userRepo, testTransact)

    auth.securityLogic("invalidated-token").asserting { result =>
      result shouldBe a[Left[?, ?]]
      result.swap.toOption.get.message shouldBe "Session expired, please log in again"
    }
  }

  it should "return error when user not found" in {
    val sessionService = new MockSessionService(Right(testSessionPayload))
    val userRepo       = mock[UserRepo[ConnectionIO]]

    (userRepo.getById).expects(testUserId).returning(connPure(None)).once()

    val auth = UnifiedAuth[IO](sessionService, userRepo, testTransact)

    auth.securityLogic("valid-token").asserting { result =>
      result shouldBe a[Left[?, ?]]
      result.swap.toOption.get.message shouldBe "User not found"
    }
  }
}
