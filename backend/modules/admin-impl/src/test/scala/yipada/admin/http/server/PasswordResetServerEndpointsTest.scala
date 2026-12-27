package yipada.admin.http.server

import cats.effect.IO
import cats.effect.testing.scalatest.AsyncIOSpec
import io.circe.parser.decode
import org.scalamock.scalatest.AsyncMockFactory
import org.scalatest.flatspec.AsyncFlatSpec
import org.scalatest.matchers.should.Matchers
import org.typelevel.doobie.ConnectionIO
import org.typelevel.doobie.free.connection.pure as connPure
import org.typelevel.log4cats.Logger
import org.typelevel.log4cats.noop.NoOpLogger
import sttp.client3.*
import sttp.client3.testing.SttpBackendStub
import sttp.monad.MonadError
import sttp.tapir.server.stub.TapirStubInterpreter
import yipada.admin.DbSupport
import yipada.admin.auth.{PasswordAuth, RefreshTokenService}
import yipada.admin.db.{PasswordResetRepo, SessionInvalidationRepo, UserRepo}
import yipada.admin.email.{EmailConfirmationData, EmailError, EmailService, InvitationEmailData, PasswordResetEmailData}
import yipada.admin.http.endpoints.*
import yipada.admin.model.*
import yipada.core.model.Email
import yipada.test.TestSupport

import java.time.Instant
import java.time.temporal.ChronoUnit

class PasswordResetServerEndpointsTest
    extends AsyncFlatSpec
    with AsyncIOSpec
    with Matchers
    with AsyncMockFactory
    with TestSupport
    with DbSupport
    with ServerEndpointTestSupport {

  // Provide a no-op logger for tests
  given Logger[IO] = NoOpLogger[IO]

  // Test-specific fixtures
  private val targetUserId = userId(2)
  private val resetTokenId = passwordResetTokenId(1)
  private val testToken    = "reset-token-abc123"
  private val now          = Instant.now()
  private val expiresAt    = now.plus(24, ChronoUnit.HOURS)

  private val testPasswordResetToken = PasswordResetToken(
    id = resetTokenId,
    userId = targetUserId,
    token = testToken,
    createdBy = testUser.id,
    createdAt = now,
    expiresAt = expiresAt,
    usedAt = None,
  )

  private val targetUserData = UserData(
    externalId = None,
    authMethod = AuthMethod.Password,
    details = UserDetails(email = Email.fromStringUnsafe("target@example.com"), firstName = "Target", lastName = "User"),
  )
  private val targetUser = User(id = targetUserId, data = targetUserData)

  private val oidcUser = User(
    id = userId(3),
    data = UserData(
      externalId = Some("oidc-id-123"),
      authMethod = AuthMethod.Oidc,
      details = UserDetails(email = Email.fromStringUnsafe("oidc@example.com"), firstName = "OIDC", lastName = "User"),
    ),
  )

  // Mock PasswordAuth
  private val mockPasswordAuth: PasswordAuth[IO] = new PasswordAuth[IO] {
    override def hashPassword(plainText: String): IO[String]                 = IO.pure("hashed-password")
    override def checkPassword(plainText: String, hash: String): IO[Boolean] = IO.pure(true)
  }

  // Mock EmailService (no-op for tests)
  private val mockEmailService: EmailService[IO] = new EmailService[IO] {
    override val isEnabled: Boolean                                                               = true
    override def sendPasswordReset(data: PasswordResetEmailData): IO[Either[EmailError, Unit]]    = IO.pure(Right(()))
    override def sendInvitation(data: InvitationEmailData): IO[Either[EmailError, Unit]]          = IO.pure(Right(()))
    override def sendEmailConfirmation(data: EmailConfirmationData): IO[Either[EmailError, Unit]] = IO.pure(Right(()))
  }

  // Helper to create endpoints with mocked dependencies
  private def createEndpoints(
      passwordResetRepo: PasswordResetRepo[ConnectionIO],
      userRepo: UserRepo[ConnectionIO] = mock[UserRepo[ConnectionIO]],
      passwordAuth: PasswordAuth[IO] = mockPasswordAuth,
      emailService: EmailService[IO] = mockEmailService,
      refreshTokenService: RefreshTokenService[IO] = mock[RefreshTokenService[IO]],
      sessionInvalidationRepo: SessionInvalidationRepo[ConnectionIO] = mock[SessionInvalidationRepo[ConnectionIO]],
  ): PasswordResetServerEndpoints[IO] =
    PasswordResetServerEndpoints(
      passwordResetRepo,
      userRepo,
      passwordAuth,
      emailService,
      refreshTokenService,
      sessionInvalidationRepo,
      testTransact,
    )

  // ==================== requestPasswordReset tests ====================

  "requestPasswordReset" should "send reset email for password user" in {
    val passwordResetRepo = mock[PasswordResetRepo[ConnectionIO]]
    val userRepo          = mock[UserRepo[ConnectionIO]]

    (userRepo.findByEmail)
      .expects(Email.fromStringUnsafe("target@example.com"))
      .returning(connPure(Some(targetUser)))
      .once()

    (passwordResetRepo.create)
      .expects(targetUserId, targetUserId, *)
      .returning(connPure(Right((resetTokenId, testToken))))
      .once()

    val endpoints = createEndpoints(passwordResetRepo, userRepo)
    val backend   = TapirStubInterpreter(SttpBackendStub(implicitly[MonadError[IO]]))
      .whenServerEndpointRunLogic(endpoints.requestPasswordReset)
      .backend()

    basicRequest
      .post(uri"http://test/api/v1/password-reset/request")
      .header("Content-Type", "application/json")
      .body("""{"email":"target@example.com"}""")
      .send(backend)
      .asserting { response =>
        response.code.code shouldBe 200
      }
  }

  it should "return success even when user not found (prevent email enumeration)" in {
    val passwordResetRepo = mock[PasswordResetRepo[ConnectionIO]]
    val userRepo          = mock[UserRepo[ConnectionIO]]

    (userRepo.findByEmail)
      .expects(Email.fromStringUnsafe("nonexistent@example.com"))
      .returning(connPure(None))
      .once()

    val endpoints = createEndpoints(passwordResetRepo, userRepo)
    val backend   = TapirStubInterpreter(SttpBackendStub(implicitly[MonadError[IO]]))
      .whenServerEndpointRunLogic(endpoints.requestPasswordReset)
      .backend()

    basicRequest
      .post(uri"http://test/api/v1/password-reset/request")
      .header("Content-Type", "application/json")
      .body("""{"email":"nonexistent@example.com"}""")
      .send(backend)
      .asserting { response =>
        response.code.code shouldBe 200
      }
  }

  it should "return success for OIDC user without sending email (prevent enumeration)" in {
    val passwordResetRepo = mock[PasswordResetRepo[ConnectionIO]]
    val userRepo          = mock[UserRepo[ConnectionIO]]

    (userRepo.findByEmail)
      .expects(Email.fromStringUnsafe("oidc@example.com"))
      .returning(connPure(Some(oidcUser)))
      .once()

    val endpoints = createEndpoints(passwordResetRepo, userRepo)
    val backend   = TapirStubInterpreter(SttpBackendStub(implicitly[MonadError[IO]]))
      .whenServerEndpointRunLogic(endpoints.requestPasswordReset)
      .backend()

    basicRequest
      .post(uri"http://test/api/v1/password-reset/request")
      .header("Content-Type", "application/json")
      .body("""{"email":"oidc@example.com"}""")
      .send(backend)
      .asserting { response =>
        response.code.code shouldBe 200
      }
  }

  // ==================== getPasswordResetInfo tests (public endpoint) ====================

  "getPasswordResetInfo" should "return reset info for valid token" in {
    val passwordResetRepo = mock[PasswordResetRepo[ConnectionIO]]
    val userRepo          = mock[UserRepo[ConnectionIO]]

    (passwordResetRepo.getByToken)
      .expects(testToken)
      .returning(connPure(Some(testPasswordResetToken)))
      .once()

    (userRepo.getById)
      .expects(targetUserId)
      .returning(connPure(Some(targetUser)))
      .once()

    val endpoints = createEndpoints(passwordResetRepo, userRepo)
    val backend   = TapirStubInterpreter(SttpBackendStub(implicitly[MonadError[IO]]))
      .whenServerEndpointRunLogic(endpoints.getPasswordResetInfo)
      .backend()

    // Public endpoint - no auth header needed
    basicRequest
      .get(uri"http://test/api/v1/password-reset/$testToken")
      .send(backend)
      .asserting { response =>
        response.code.code shouldBe 200
        val result = decode[PasswordResetInfoResponse](response.body.getOrElse(""))
        result.isRight shouldBe true
        result.toOption.get.email shouldBe "target@example.com"
        result.toOption.get.expired shouldBe false
        result.toOption.get.used shouldBe false
      }
  }

  it should "return error when token not found" in {
    val passwordResetRepo = mock[PasswordResetRepo[ConnectionIO]]

    (passwordResetRepo.getByToken)
      .expects("invalid-token")
      .returning(connPure(None))
      .once()

    val endpoints = createEndpoints(passwordResetRepo)
    val backend   = TapirStubInterpreter(SttpBackendStub(implicitly[MonadError[IO]]))
      .whenServerEndpointRunLogic(endpoints.getPasswordResetInfo)
      .backend()

    basicRequest
      .get(uri"http://test/api/v1/password-reset/invalid-token")
      .send(backend)
      .asserting { response =>
        response.code.code shouldBe 400
        response.body.left.getOrElse("") should include("not found")
      }
  }

  it should "show expired status for expired token" in {
    val passwordResetRepo = mock[PasswordResetRepo[ConnectionIO]]
    val userRepo          = mock[UserRepo[ConnectionIO]]
    val expiredToken      = testPasswordResetToken.copy(expiresAt = now.minus(1, ChronoUnit.HOURS))

    (passwordResetRepo.getByToken)
      .expects(testToken)
      .returning(connPure(Some(expiredToken)))
      .once()

    (userRepo.getById)
      .expects(targetUserId)
      .returning(connPure(Some(targetUser)))
      .once()

    val endpoints = createEndpoints(passwordResetRepo, userRepo)
    val backend   = TapirStubInterpreter(SttpBackendStub(implicitly[MonadError[IO]]))
      .whenServerEndpointRunLogic(endpoints.getPasswordResetInfo)
      .backend()

    basicRequest
      .get(uri"http://test/api/v1/password-reset/$testToken")
      .send(backend)
      .asserting { response =>
        response.code.code shouldBe 200
        val result = decode[PasswordResetInfoResponse](response.body.getOrElse(""))
        result.isRight shouldBe true
        result.toOption.get.expired shouldBe true
      }
  }

  it should "show used status for already used token" in {
    val passwordResetRepo = mock[PasswordResetRepo[ConnectionIO]]
    val userRepo          = mock[UserRepo[ConnectionIO]]
    val usedToken         = testPasswordResetToken.copy(usedAt = Some(now))

    (passwordResetRepo.getByToken)
      .expects(testToken)
      .returning(connPure(Some(usedToken)))
      .once()

    (userRepo.getById)
      .expects(targetUserId)
      .returning(connPure(Some(targetUser)))
      .once()

    val endpoints = createEndpoints(passwordResetRepo, userRepo)
    val backend   = TapirStubInterpreter(SttpBackendStub(implicitly[MonadError[IO]]))
      .whenServerEndpointRunLogic(endpoints.getPasswordResetInfo)
      .backend()

    basicRequest
      .get(uri"http://test/api/v1/password-reset/$testToken")
      .send(backend)
      .asserting { response =>
        response.code.code shouldBe 200
        val result = decode[PasswordResetInfoResponse](response.body.getOrElse(""))
        result.isRight shouldBe true
        result.toOption.get.used shouldBe true
      }
  }

  // ==================== setPassword tests (public endpoint) ====================

  "setPassword" should "set new password and revoke all sessions" in {
    val passwordResetRepo       = mock[PasswordResetRepo[ConnectionIO]]
    val userRepo                = mock[UserRepo[ConnectionIO]]
    val refreshTokenService     = mock[RefreshTokenService[IO]]
    val sessionInvalidationRepo = mock[SessionInvalidationRepo[ConnectionIO]]

    (passwordResetRepo.getByToken)
      .expects(testToken)
      .returning(connPure(Some(testPasswordResetToken)))
      .once()

    (userRepo.setPasswordHash)
      .expects(targetUserId, "hashed-password")
      .returning(connPure(true))
      .once()

    (passwordResetRepo.markUsed)
      .expects(resetTokenId)
      .returning(connPure(true))
      .once()

    // F-004: a completed reset must revoke refresh tokens and invalidate sessions.
    (refreshTokenService.revokeAllForUser)
      .expects(targetUserId)
      .returning(IO.unit)
      .once()

    (sessionInvalidationRepo.invalidateAllForUser)
      .expects(targetUserId, *)
      .returning(connPure(()))
      .once()

    val endpoints = createEndpoints(
      passwordResetRepo,
      userRepo,
      refreshTokenService = refreshTokenService,
      sessionInvalidationRepo = sessionInvalidationRepo,
    )
    val backend = TapirStubInterpreter(SttpBackendStub(implicitly[MonadError[IO]]))
      .whenServerEndpointRunLogic(endpoints.setPassword)
      .backend()

    basicRequest
      .post(uri"http://test/api/v1/password-reset/$testToken")
      .header("Content-Type", "application/json")
      .body("""{"newPassword":"NewPassword123!"}""")
      .send(backend)
      .asserting { response =>
        response.code.code shouldBe 200
        val result = decode[SetPasswordResponse](response.body.getOrElse(""))
        result.isRight shouldBe true
        result.toOption.get.success shouldBe true
      }
  }

  it should "return error when token not found" in {
    val passwordResetRepo = mock[PasswordResetRepo[ConnectionIO]]

    (passwordResetRepo.getByToken)
      .expects(testToken)
      .returning(connPure(None))
      .once()

    val endpoints = createEndpoints(passwordResetRepo)
    val backend   = TapirStubInterpreter(SttpBackendStub(implicitly[MonadError[IO]]))
      .whenServerEndpointRunLogic(endpoints.setPassword)
      .backend()

    basicRequest
      .post(uri"http://test/api/v1/password-reset/$testToken")
      .header("Content-Type", "application/json")
      .body("""{"newPassword":"NewPassword123!"}""")
      .send(backend)
      .asserting { response =>
        response.code.code shouldBe 400
        response.body.left.getOrElse("") should include("not found")
      }
  }

  it should "return error when token already used" in {
    val passwordResetRepo = mock[PasswordResetRepo[ConnectionIO]]
    val usedToken         = testPasswordResetToken.copy(usedAt = Some(now))

    (passwordResetRepo.getByToken)
      .expects(testToken)
      .returning(connPure(Some(usedToken)))
      .once()

    val endpoints = createEndpoints(passwordResetRepo)
    val backend   = TapirStubInterpreter(SttpBackendStub(implicitly[MonadError[IO]]))
      .whenServerEndpointRunLogic(endpoints.setPassword)
      .backend()

    basicRequest
      .post(uri"http://test/api/v1/password-reset/$testToken")
      .header("Content-Type", "application/json")
      .body("""{"newPassword":"NewPassword123!"}""")
      .send(backend)
      .asserting { response =>
        response.code.code shouldBe 400
        response.body.left.getOrElse("") should include("already been used")
      }
  }

  it should "return error when token expired" in {
    val passwordResetRepo = mock[PasswordResetRepo[ConnectionIO]]
    val expiredToken      = testPasswordResetToken.copy(expiresAt = now.minus(1, ChronoUnit.HOURS))

    (passwordResetRepo.getByToken)
      .expects(testToken)
      .returning(connPure(Some(expiredToken)))
      .once()

    val endpoints = createEndpoints(passwordResetRepo)
    val backend   = TapirStubInterpreter(SttpBackendStub(implicitly[MonadError[IO]]))
      .whenServerEndpointRunLogic(endpoints.setPassword)
      .backend()

    basicRequest
      .post(uri"http://test/api/v1/password-reset/$testToken")
      .header("Content-Type", "application/json")
      .body("""{"newPassword":"NewPassword123!"}""")
      .send(backend)
      .asserting { response =>
        response.code.code shouldBe 400
        response.body.left.getOrElse("") should include("expired")
      }
  }
}
