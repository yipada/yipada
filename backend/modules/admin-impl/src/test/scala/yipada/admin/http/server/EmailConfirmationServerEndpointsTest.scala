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
import yipada.admin.db.{EmailConfirmationRepo, UserRepo}
import yipada.admin.email.{EmailConfirmationData, EmailService}
import yipada.admin.http.endpoints.*
import yipada.admin.http.endpoints.BaseEndpoints.ErrorResponse
import yipada.admin.model.*
import yipada.core.model.*
import yipada.test.TestSupport

import java.time.Instant

class EmailConfirmationServerEndpointsTest
    extends AsyncFlatSpec
    with AsyncIOSpec
    with Matchers
    with AsyncMockFactory
    with TestSupport
    with DbSupport
    with ServerEndpointTestSupport {

  given Logger[IO] = NoOpLogger[IO]

  private val now            = Instant.parse("2025-01-01T00:00:00Z")
  private val testUserRecord = User(
    id = userId(1),
    data = UserData(
      externalId = None,
      authMethod = AuthMethod.Password,
      details = UserDetails(Email.fromStringUnsafe("test@example.com"), "Test", "User"),
    ),
  )

  private val testToken = EmailConfirmationToken(
    id = EmailConfirmationTokenId.applyUnsafe(1),
    userId = userId(1),
    email = "test@example.com",
    token = "test-token-123",
    createdAt = now,
    expiresAt = Instant.parse("2099-01-01T00:00:00Z"),
    confirmedAt = None,
  )

  private def createEndpoints(
      emailConfirmationRepo: EmailConfirmationRepo[ConnectionIO],
      userRepo: UserRepo[ConnectionIO] = mock[UserRepo[ConnectionIO]],
      emailService: EmailService[IO] = mock[EmailService[IO]],
      security: String => IO[Either[ErrorResponse, _root_.yipada.admin.auth.AuthenticatedUser]] = authenticatedAs(
        testUser
      ),
  ): EmailConfirmationServerEndpoints[IO] =
    new EmailConfirmationServerEndpoints[IO](
      emailConfirmationRepo,
      userRepo,
      emailService,
      security,
      testTransact,
      "http://test",
    )

  private val publicRequest: RequestT[Empty, String, Any] = basicRequest.response(asStringAlways)

  // ==================== requestConfirmation tests ====================

  "requestConfirmation" should "send the link by email without returning it" in {
    val confirmRepo  = mock[EmailConfirmationRepo[ConnectionIO]]
    val userRepo     = mock[UserRepo[ConnectionIO]]
    val emailService = mock[EmailService[IO]]

    (userRepo.getById).expects(userId(1)).returning(connPure(Some(testUserRecord))).once()
    (userRepo.isEmailVerified).expects(userId(1)).returning(connPure(false)).once()
    (confirmRepo.create)
      .expects(userId(1), "test@example.com", *)
      .returning(connPure(Right((EmailConfirmationTokenId.applyUnsafe(1), "test-token-123"))))
      .once()
    (emailService.sendEmailConfirmation)
      .expects(where((data: EmailConfirmationData) => data.confirmUrl.endsWith("/confirm-email/test-token-123")))
      .returning(IO.pure(Right(())))
      .once()

    val endpoints = createEndpoints(confirmRepo, userRepo, emailService)
    val backend   = TapirStubInterpreter(SttpBackendStub(implicitly[MonadError[IO]]))
      .whenServerEndpointRunLogic(endpoints.requestConfirmation)
      .backend()

    authenticatedRequest
      .post(uri"http://test/api/v1/email-confirmation")
      .send(backend)
      .asserting { response =>
        response.code.code shouldBe 204
        response.body shouldBe empty
      }
  }

  it should "return error when user not found" in {
    val confirmRepo = mock[EmailConfirmationRepo[ConnectionIO]]
    val userRepo    = mock[UserRepo[ConnectionIO]]

    (userRepo.getById).expects(userId(1)).returning(connPure(None)).once()

    val endpoints = createEndpoints(confirmRepo, userRepo)
    val backend   = TapirStubInterpreter(SttpBackendStub(implicitly[MonadError[IO]]))
      .whenServerEndpointRunLogic(endpoints.requestConfirmation)
      .backend()

    authenticatedRequest
      .post(uri"http://test/api/v1/email-confirmation")
      .send(backend)
      .asserting { response =>
        response.code.code shouldBe 400
        response.body should include("User not found")
      }
  }

  it should "return error when already verified" in {
    val confirmRepo = mock[EmailConfirmationRepo[ConnectionIO]]
    val userRepo    = mock[UserRepo[ConnectionIO]]

    (userRepo.getById).expects(userId(1)).returning(connPure(Some(testUserRecord))).once()
    (userRepo.isEmailVerified).expects(userId(1)).returning(connPure(true)).once()

    val endpoints = createEndpoints(confirmRepo, userRepo)
    val backend   = TapirStubInterpreter(SttpBackendStub(implicitly[MonadError[IO]]))
      .whenServerEndpointRunLogic(endpoints.requestConfirmation)
      .backend()

    authenticatedRequest
      .post(uri"http://test/api/v1/email-confirmation")
      .send(backend)
      .asserting { response =>
        response.code.code shouldBe 400
        response.body should include("already verified")
      }
  }

  // ==================== getVerificationStatus tests ====================

  "getVerificationStatus" should "return verified status" in {
    val confirmRepo = mock[EmailConfirmationRepo[ConnectionIO]]
    val userRepo    = mock[UserRepo[ConnectionIO]]

    (userRepo.isEmailVerified).expects(userId(1)).returning(connPure(true)).once()

    val endpoints = createEndpoints(confirmRepo, userRepo)
    val backend   = TapirStubInterpreter(SttpBackendStub(implicitly[MonadError[IO]]))
      .whenServerEndpointRunLogic(endpoints.getVerificationStatus)
      .backend()

    authenticatedRequest
      .get(uri"http://test/api/v1/email-confirmation")
      .send(backend)
      .asserting { response =>
        response.code.code shouldBe 200
        val result = decode[EmailVerificationStatusResponse](response.body)
        result.isRight shouldBe true
        result.toOption.get.verified shouldBe true
      }
  }

  it should "return not-verified status" in {
    val confirmRepo = mock[EmailConfirmationRepo[ConnectionIO]]
    val userRepo    = mock[UserRepo[ConnectionIO]]

    (userRepo.isEmailVerified).expects(userId(1)).returning(connPure(false)).once()

    val endpoints = createEndpoints(confirmRepo, userRepo)
    val backend   = TapirStubInterpreter(SttpBackendStub(implicitly[MonadError[IO]]))
      .whenServerEndpointRunLogic(endpoints.getVerificationStatus)
      .backend()

    authenticatedRequest
      .get(uri"http://test/api/v1/email-confirmation")
      .send(backend)
      .asserting { response =>
        response.code.code shouldBe 200
        val result = decode[EmailVerificationStatusResponse](response.body)
        result.isRight shouldBe true
        result.toOption.get.verified shouldBe false
      }
  }

  // ==================== getConfirmationInfo tests (public) ====================

  "getConfirmationInfo" should "return info for valid token" in {
    val confirmRepo = mock[EmailConfirmationRepo[ConnectionIO]]
    (confirmRepo.getByToken)
      .expects("test-token-123")
      .returning(connPure(Some(testToken)))
      .once()

    val endpoints = createEndpoints(confirmRepo)
    val backend   = TapirStubInterpreter(SttpBackendStub(implicitly[MonadError[IO]]))
      .whenServerEndpointRunLogic(endpoints.getConfirmationInfo)
      .backend()

    publicRequest
      .get(uri"http://test/api/v1/email-confirmation/test-token-123")
      .send(backend)
      .asserting { response =>
        response.code.code shouldBe 200
        val result = decode[EmailConfirmationInfoResponse](response.body)
        result.isRight shouldBe true
        result.toOption.get.email shouldBe "test@example.com"
        result.toOption.get.confirmed shouldBe false
      }
  }

  it should "return error for unknown token" in {
    val confirmRepo = mock[EmailConfirmationRepo[ConnectionIO]]
    (confirmRepo.getByToken)
      .expects("unknown-token")
      .returning(connPure(None))
      .once()

    val endpoints = createEndpoints(confirmRepo)
    val backend   = TapirStubInterpreter(SttpBackendStub(implicitly[MonadError[IO]]))
      .whenServerEndpointRunLogic(endpoints.getConfirmationInfo)
      .backend()

    publicRequest
      .get(uri"http://test/api/v1/email-confirmation/unknown-token")
      .send(backend)
      .asserting { response =>
        response.code.code shouldBe 400
        response.body should include("not found")
      }
  }

  // ==================== confirmEmail tests (public) ====================

  "confirmEmail" should "confirm successfully" in {
    val confirmRepo = mock[EmailConfirmationRepo[ConnectionIO]]
    val userRepo    = mock[UserRepo[ConnectionIO]]
    (confirmRepo.getByToken)
      .expects("test-token-123")
      .returning(connPure(Some(testToken)))
      .once()
    (confirmRepo.markConfirmed)
      .expects(EmailConfirmationTokenId.applyUnsafe(1))
      .returning(connPure(true))
      .once()
    (userRepo.setEmailVerified)
      .expects(userId(1), true)
      .returning(connPure(true))
      .once()

    val endpoints = createEndpoints(confirmRepo, userRepo)
    val backend   = TapirStubInterpreter(SttpBackendStub(implicitly[MonadError[IO]]))
      .whenServerEndpointRunLogic(endpoints.confirmEmail)
      .backend()

    publicRequest
      .post(uri"http://test/api/v1/email-confirmation/test-token-123")
      .send(backend)
      .asserting { response =>
        response.code.code shouldBe 200
        val result = decode[ConfirmEmailResponse](response.body)
        result.isRight shouldBe true
        result.toOption.get.success shouldBe true
      }
  }

  it should "reject expired token" in {
    val confirmRepo  = mock[EmailConfirmationRepo[ConnectionIO]]
    val expiredToken =
      testToken.copy(expiresAt = Instant.parse("2020-01-01T00:00:00Z"))
    (confirmRepo.getByToken)
      .expects("expired-token")
      .returning(connPure(Some(expiredToken)))
      .once()

    val endpoints = createEndpoints(confirmRepo)
    val backend   = TapirStubInterpreter(SttpBackendStub(implicitly[MonadError[IO]]))
      .whenServerEndpointRunLogic(endpoints.confirmEmail)
      .backend()

    publicRequest
      .post(uri"http://test/api/v1/email-confirmation/expired-token")
      .send(backend)
      .asserting { response =>
        response.code.code shouldBe 400
        response.body should include("expired")
      }
  }

  it should "be idempotent for already confirmed token" in {
    val confirmRepo    = mock[EmailConfirmationRepo[ConnectionIO]]
    val userRepo       = mock[UserRepo[ConnectionIO]]
    val confirmedToken = testToken.copy(confirmedAt = Some(now))
    (confirmRepo.getByToken)
      .expects("confirmed-token")
      .returning(connPure(Some(confirmedToken)))
      .once()
    (userRepo.setEmailVerified)
      .expects(userId(1), true)
      .returning(connPure(true))
      .once()

    val endpoints = createEndpoints(confirmRepo, userRepo)
    val backend   = TapirStubInterpreter(SttpBackendStub(implicitly[MonadError[IO]]))
      .whenServerEndpointRunLogic(endpoints.confirmEmail)
      .backend()

    publicRequest
      .post(uri"http://test/api/v1/email-confirmation/confirmed-token")
      .send(backend)
      .asserting { response =>
        response.code.code shouldBe 200
        val result = decode[ConfirmEmailResponse](response.body)
        result.isRight shouldBe true
        result.toOption.get.success shouldBe true
      }
  }

  it should "reject unknown token" in {
    val confirmRepo = mock[EmailConfirmationRepo[ConnectionIO]]
    (confirmRepo.getByToken)
      .expects("unknown-token")
      .returning(connPure(None))
      .once()

    val endpoints = createEndpoints(confirmRepo)
    val backend   = TapirStubInterpreter(SttpBackendStub(implicitly[MonadError[IO]]))
      .whenServerEndpointRunLogic(endpoints.confirmEmail)
      .backend()

    publicRequest
      .post(uri"http://test/api/v1/email-confirmation/unknown-token")
      .send(backend)
      .asserting { response =>
        response.code.code shouldBe 400
        response.body should include("not found")
      }
  }
}
