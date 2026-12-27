package yipada.admin.http.server

import cats.effect.IO
import cats.effect.testing.scalatest.AsyncIOSpec
import io.circe.parser.decode
import org.http4s.ResponseCookie
import org.scalamock.scalatest.AsyncMockFactory
import org.scalatest.flatspec.AsyncFlatSpec
import org.scalatest.matchers.should.Matchers
import org.typelevel.doobie.ConnectionIO
import org.typelevel.doobie.free.connection.pure as connPure
import sttp.client3.*
import sttp.client3.testing.SttpBackendStub
import sttp.monad.MonadError
import sttp.tapir.server.stub.TapirStubInterpreter
import yipada.admin.DbSupport
import yipada.admin.auth.*
import yipada.admin.db.{DeviceCode, DeviceCodeRepo, UserRepo}
import yipada.admin.http.SessionTokenResponse
import yipada.admin.http.endpoints.*
import yipada.admin.model.{AuthMethod, User, UserData, UserDetails}
import yipada.core.model.{Email, UserId}
import yipada.test.TestSupport

import java.time.Instant

class DeviceAuthServerEndpointsTest
    extends AsyncFlatSpec
    with AsyncIOSpec
    with Matchers
    with AsyncMockFactory
    with TestSupport
    with DbSupport
    with ServerEndpointTestSupport {

  // Test fixtures
  private val testEmail       = Email.fromStringUnsafe("test@example.com")
  private val testAccessToken = "test-token"
  private val testDeviceCode  = "device-code-abc123"
  private val testUserCode    = "ABCD-1234"

  private val testUserData = UserData(
    externalId = None,
    authMethod = AuthMethod.Password,
    details = UserDetails(email = testEmail, firstName = "Test", lastName = "User"),
  )
  private val passwordUser = User(id = testUser.id, data = testUserData)

  private val testSessionPayload = SessionPayload(testUser.id, testEmail.value, "password")

  // Mock SessionTokenService
  private val mockSessionService: SessionTokenService[IO] = new SessionTokenService[IO] {
    override def createToken(user: AuthenticatedUser): IO[SessionTokenResponse] =
      IO.pure(SessionTokenResponse(testAccessToken, 3600))
    override def validateToken(token: String): IO[Either[SessionError, SessionPayload]] =
      if token == testAccessToken then IO.pure(Right(testSessionPayload))
      else if token == "expired-token" then IO.pure(Left(SessionError.ExpiredToken))
      else IO.pure(Left(SessionError.InvalidToken("Invalid")))
  }

  // Mock RefreshTokenService
  private val testRefreshToken                                 = "test-refresh-token"
  private val mockRefreshTokenService: RefreshTokenService[IO] = new RefreshTokenService[IO] {
    override def createToken(userId: UserId): IO[ResponseCookie] =
      IO.pure(ResponseCookie(name = "refresh_token", content = testRefreshToken))
    override def validateAndRotate(token: String): IO[Either[RefreshTokenError, (UserId, ResponseCookie)]] =
      IO.pure(Right((testUser.id, ResponseCookie(name = "refresh_token", content = testRefreshToken))))
    override def revokeAllForUser(userId: UserId): IO[Unit] =
      IO.unit
    override def clearCookie: ResponseCookie =
      ResponseCookie(name = "refresh_token", content = "")
  }

  // Create a pending device code
  private val pendingDeviceCode = DeviceCode(
    id = 1,
    deviceCode = testDeviceCode,
    userCode = testUserCode,
    userId = None,
    createdAt = Instant.now(),
    expiresAt = Instant.now().plusSeconds(900),
    authorizedAt = None,
    polledAt = None,
  )

  // Create an authorized device code
  private val authorizedDeviceCode = pendingDeviceCode.copy(
    userId = Some(testUser.id),
    authorizedAt = Some(Instant.now()),
  )

  // Create an authorized device code without user (edge case)
  private val authorizedNoUserDeviceCode = pendingDeviceCode.copy(
    userId = None,
    authorizedAt = Some(Instant.now()),
  )

  // Helper to create endpoints
  private def createEndpoints(
      deviceCodeRepo: DeviceCodeRepo[ConnectionIO],
      userRepo: UserRepo[ConnectionIO],
      sessionService: SessionTokenService[IO] = mockSessionService,
      refreshTokenService: RefreshTokenService[IO] = mockRefreshTokenService,
      baseUrl: String = "http://test",
  ): DeviceAuthServerEndpoints[IO] =
    new DeviceAuthServerEndpoints[IO](
      deviceCodeRepo,
      userRepo,
      sessionService,
      refreshTokenService,
      testTransact,
      baseUrl,
    )

  // ==================== deviceAuth tests ====================

  "deviceAuth" should "return device code and user code" in {
    val deviceCodeRepo = mock[DeviceCodeRepo[ConnectionIO]]
    val userRepo       = mock[UserRepo[ConnectionIO]]

    (deviceCodeRepo.create)
      .expects(*, *, *)
      .returning(connPure((testDeviceCode, testUserCode)))
      .once()

    val endpoints = createEndpoints(deviceCodeRepo, userRepo)
    val backend   = TapirStubInterpreter(SttpBackendStub(implicitly[MonadError[IO]]))
      .whenServerEndpointRunLogic(endpoints.deviceAuth)
      .backend()

    basicRequest
      .post(uri"http://test/api/v1/auth/device")
      .header("Content-Type", "application/json")
      .body("""{"clientId": null}""")
      .response(asStringAlways)
      .send(backend)
      .asserting { response =>
        response.code.code shouldBe 200
        val result = decode[DeviceAuthResponse](response.body)
        result.isRight shouldBe true
        val authResponse = result.toOption.get
        authResponse.deviceCode shouldBe testDeviceCode
        authResponse.userCode shouldBe testUserCode
        authResponse.verificationUri shouldBe "http://test/device"
        authResponse.verificationUriComplete shouldBe s"http://test/device?code=$testUserCode"
        authResponse.expiresIn shouldBe 900
        authResponse.interval shouldBe 5
      }
  }

  // ==================== deviceToken tests ====================

  "deviceToken" should "return authorization_pending when code exists but not authorized" in {
    val deviceCodeRepo = mock[DeviceCodeRepo[ConnectionIO]]
    val userRepo       = mock[UserRepo[ConnectionIO]]

    (deviceCodeRepo.markPolled)
      .expects(testDeviceCode)
      .returning(connPure(()))
      .once()

    (deviceCodeRepo.findByDeviceCode)
      .expects(testDeviceCode)
      .returning(connPure(Some(pendingDeviceCode)))
      .once()

    val endpoints = createEndpoints(deviceCodeRepo, userRepo)
    val backend   = TapirStubInterpreter(SttpBackendStub(implicitly[MonadError[IO]]))
      .whenServerEndpointRunLogic(endpoints.deviceToken)
      .backend()

    basicRequest
      .post(uri"http://test/api/v1/auth/device/token")
      .header("Content-Type", "application/json")
      .body(s"""{"deviceCode":"$testDeviceCode"}""")
      .response(asStringAlways)
      .send(backend)
      .asserting { response =>
        response.code.code shouldBe 400
        val result = decode[DeviceTokenError](response.body)
        result.isRight shouldBe true
        result.toOption.get.error shouldBe "authorization_pending"
      }
  }

  it should "return expired_token when code doesn't exist" in {
    val deviceCodeRepo = mock[DeviceCodeRepo[ConnectionIO]]
    val userRepo       = mock[UserRepo[ConnectionIO]]

    (deviceCodeRepo.markPolled)
      .expects(testDeviceCode)
      .returning(connPure(()))
      .once()

    (deviceCodeRepo.findByDeviceCode)
      .expects(testDeviceCode)
      .returning(connPure(None))
      .once()

    val endpoints = createEndpoints(deviceCodeRepo, userRepo)
    val backend   = TapirStubInterpreter(SttpBackendStub(implicitly[MonadError[IO]]))
      .whenServerEndpointRunLogic(endpoints.deviceToken)
      .backend()

    basicRequest
      .post(uri"http://test/api/v1/auth/device/token")
      .header("Content-Type", "application/json")
      .body(s"""{"deviceCode":"$testDeviceCode"}""")
      .response(asStringAlways)
      .send(backend)
      .asserting { response =>
        response.code.code shouldBe 400
        val result = decode[DeviceTokenError](response.body)
        result.isRight shouldBe true
        result.toOption.get.error shouldBe "expired_token"
      }
  }

  it should "return access_denied when authorized but no user" in {
    val deviceCodeRepo = mock[DeviceCodeRepo[ConnectionIO]]
    val userRepo       = mock[UserRepo[ConnectionIO]]

    (deviceCodeRepo.markPolled)
      .expects(testDeviceCode)
      .returning(connPure(()))
      .once()

    (deviceCodeRepo.findByDeviceCode)
      .expects(testDeviceCode)
      .returning(connPure(Some(authorizedNoUserDeviceCode)))
      .once()

    val endpoints = createEndpoints(deviceCodeRepo, userRepo)
    val backend   = TapirStubInterpreter(SttpBackendStub(implicitly[MonadError[IO]]))
      .whenServerEndpointRunLogic(endpoints.deviceToken)
      .backend()

    basicRequest
      .post(uri"http://test/api/v1/auth/device/token")
      .header("Content-Type", "application/json")
      .body(s"""{"deviceCode":"$testDeviceCode"}""")
      .response(asStringAlways)
      .send(backend)
      .asserting { response =>
        response.code.code shouldBe 400
        val result = decode[DeviceTokenError](response.body)
        result.isRight shouldBe true
        result.toOption.get.error shouldBe "access_denied"
      }
  }

  it should "return access_denied when user not found" in {
    val deviceCodeRepo = mock[DeviceCodeRepo[ConnectionIO]]
    val userRepo       = mock[UserRepo[ConnectionIO]]

    (deviceCodeRepo.markPolled)
      .expects(testDeviceCode)
      .returning(connPure(()))
      .once()

    (deviceCodeRepo.findByDeviceCode)
      .expects(testDeviceCode)
      .returning(connPure(Some(authorizedDeviceCode)))
      .once()

    (userRepo.getById)
      .expects(testUser.id)
      .returning(connPure(None))
      .once()

    val endpoints = createEndpoints(deviceCodeRepo, userRepo)
    val backend   = TapirStubInterpreter(SttpBackendStub(implicitly[MonadError[IO]]))
      .whenServerEndpointRunLogic(endpoints.deviceToken)
      .backend()

    basicRequest
      .post(uri"http://test/api/v1/auth/device/token")
      .header("Content-Type", "application/json")
      .body(s"""{"deviceCode":"$testDeviceCode"}""")
      .response(asStringAlways)
      .send(backend)
      .asserting { response =>
        response.code.code shouldBe 400
        val result = decode[DeviceTokenError](response.body)
        result.isRight shouldBe true
        result.toOption.get.error shouldBe "access_denied"
      }
  }

  it should "return tokens when authorized with valid user" in {
    val deviceCodeRepo = mock[DeviceCodeRepo[ConnectionIO]]
    val userRepo       = mock[UserRepo[ConnectionIO]]

    (deviceCodeRepo.markPolled)
      .expects(testDeviceCode)
      .returning(connPure(()))
      .once()

    (deviceCodeRepo.findByDeviceCode)
      .expects(testDeviceCode)
      .returning(connPure(Some(authorizedDeviceCode)))
      .once()

    (userRepo.getById)
      .expects(testUser.id)
      .returning(connPure(Some(passwordUser)))
      .once()

    (deviceCodeRepo.consume)
      .expects(testDeviceCode)
      .returning(connPure(true))
      .once()

    val endpoints = createEndpoints(deviceCodeRepo, userRepo)
    val backend   = TapirStubInterpreter(SttpBackendStub(implicitly[MonadError[IO]]))
      .whenServerEndpointRunLogic(endpoints.deviceToken)
      .backend()

    basicRequest
      .post(uri"http://test/api/v1/auth/device/token")
      .header("Content-Type", "application/json")
      .body(s"""{"deviceCode":"$testDeviceCode"}""")
      .response(asStringAlways)
      .send(backend)
      .asserting { response =>
        response.code.code shouldBe 200
        val result = decode[DeviceTokenSuccess](response.body)
        result.isRight shouldBe true
        val tokenResponse = result.toOption.get
        tokenResponse.accessToken shouldBe testAccessToken
        tokenResponse.tokenType shouldBe "Bearer"
        tokenResponse.expiresIn shouldBe 3600
      }
  }

  it should "return expired_token when the code was already used" in {
    val deviceCodeRepo = mock[DeviceCodeRepo[ConnectionIO]]
    val userRepo       = mock[UserRepo[ConnectionIO]]

    (deviceCodeRepo.markPolled)
      .expects(testDeviceCode)
      .returning(connPure(()))
      .once()

    (deviceCodeRepo.findByDeviceCode)
      .expects(testDeviceCode)
      .returning(connPure(Some(authorizedDeviceCode)))
      .once()

    (userRepo.getById)
      .expects(testUser.id)
      .returning(connPure(Some(passwordUser)))
      .once()

    (deviceCodeRepo.consume)
      .expects(testDeviceCode)
      .returning(connPure(false))
      .once()

    val endpoints = createEndpoints(deviceCodeRepo, userRepo)
    val backend   = TapirStubInterpreter(SttpBackendStub(implicitly[MonadError[IO]]))
      .whenServerEndpointRunLogic(endpoints.deviceToken)
      .backend()

    basicRequest
      .post(uri"http://test/api/v1/auth/device/token")
      .header("Content-Type", "application/json")
      .body(s"""{"deviceCode":"$testDeviceCode"}""")
      .response(asStringAlways)
      .send(backend)
      .asserting { response =>
        response.code.code shouldBe 400
        val result = decode[DeviceTokenError](response.body)
        result.isRight shouldBe true
        result.toOption.get.error shouldBe "expired_token"
      }
  }

  // ==================== deviceAuthorize tests ====================

  "deviceAuthorize" should "authorize device with valid user code" in {
    val deviceCodeRepo = mock[DeviceCodeRepo[ConnectionIO]]
    val userRepo       = mock[UserRepo[ConnectionIO]]

    (userRepo.getById)
      .expects(testUser.id)
      .returning(connPure(Some(passwordUser)))
      .once()

    (deviceCodeRepo.authorize)
      .expects(testUserCode, testUser.id)
      .returning(connPure(true))
      .once()

    val endpoints = createEndpoints(deviceCodeRepo, userRepo)
    val backend   = TapirStubInterpreter(SttpBackendStub(implicitly[MonadError[IO]]))
      .whenServerEndpointRunLogic(endpoints.deviceAuthorize)
      .backend()

    authenticatedRequest
      .post(uri"http://test/api/v1/auth/device/authorize")
      .header("Content-Type", "application/json")
      .body(s"""{"userCode":"$testUserCode"}""")
      .send(backend)
      .asserting { response =>
        response.code.code shouldBe 200
        val result = decode[DeviceAuthorizeResponse](response.body)
        result.isRight shouldBe true
        result.toOption.get.success shouldBe true
        result.toOption.get.message shouldBe "Device authorized successfully"
      }
  }

  it should "normalize user code formats" in {
    val deviceCodeRepo = mock[DeviceCodeRepo[ConnectionIO]]
    val userRepo       = mock[UserRepo[ConnectionIO]]

    (userRepo.getById)
      .expects(testUser.id)
      .returning(connPure(Some(passwordUser)))
      .once()

    // Expects the formatted code after normalization
    (deviceCodeRepo.authorize)
      .expects("ABCD-1234", testUser.id)
      .returning(connPure(true))
      .once()

    val endpoints = createEndpoints(deviceCodeRepo, userRepo)
    val backend   = TapirStubInterpreter(SttpBackendStub(implicitly[MonadError[IO]]))
      .whenServerEndpointRunLogic(endpoints.deviceAuthorize)
      .backend()

    // Send with lowercase and no dash
    authenticatedRequest
      .post(uri"http://test/api/v1/auth/device/authorize")
      .header("Content-Type", "application/json")
      .body("""{"userCode":"abcd1234"}""")
      .send(backend)
      .asserting { response =>
        response.code.code shouldBe 200
        val result = decode[DeviceAuthorizeResponse](response.body)
        result.isRight shouldBe true
        result.toOption.get.success shouldBe true
      }
  }

  it should "return error for invalid user code" in {
    val deviceCodeRepo = mock[DeviceCodeRepo[ConnectionIO]]
    val userRepo       = mock[UserRepo[ConnectionIO]]

    (userRepo.getById)
      .expects(testUser.id)
      .returning(connPure(Some(passwordUser)))
      .once()

    (deviceCodeRepo.authorize)
      .expects(*, *)
      .returning(connPure(false))
      .once()

    val endpoints = createEndpoints(deviceCodeRepo, userRepo)
    val backend   = TapirStubInterpreter(SttpBackendStub(implicitly[MonadError[IO]]))
      .whenServerEndpointRunLogic(endpoints.deviceAuthorize)
      .backend()

    authenticatedRequest
      .post(uri"http://test/api/v1/auth/device/authorize")
      .header("Content-Type", "application/json")
      .body("""{"userCode":"INVALID"}""")
      .send(backend)
      .asserting { response =>
        response.code.code shouldBe 400
        response.body should include("Invalid or expired user code")
      }
  }

  it should "return error for invalid session token" in {
    val deviceCodeRepo = mock[DeviceCodeRepo[ConnectionIO]]
    val userRepo       = mock[UserRepo[ConnectionIO]]

    val endpoints = createEndpoints(deviceCodeRepo, userRepo)
    val backend   = TapirStubInterpreter(SttpBackendStub(implicitly[MonadError[IO]]))
      .whenServerEndpointRunLogic(endpoints.deviceAuthorize)
      .backend()

    basicRequest
      .post(uri"http://test/api/v1/auth/device/authorize")
      .header("Authorization", "Bearer invalid-token")
      .header("Content-Type", "application/json")
      .body(s"""{"userCode":"$testUserCode"}""")
      .response(asStringAlways)
      .send(backend)
      .asserting { response =>
        response.code.code shouldBe 400
        response.body should include("Invalid token")
      }
  }

  it should "return error for expired session token" in {
    val deviceCodeRepo = mock[DeviceCodeRepo[ConnectionIO]]
    val userRepo       = mock[UserRepo[ConnectionIO]]

    val endpoints = createEndpoints(deviceCodeRepo, userRepo)
    val backend   = TapirStubInterpreter(SttpBackendStub(implicitly[MonadError[IO]]))
      .whenServerEndpointRunLogic(endpoints.deviceAuthorize)
      .backend()

    basicRequest
      .post(uri"http://test/api/v1/auth/device/authorize")
      .header("Authorization", "Bearer expired-token")
      .header("Content-Type", "application/json")
      .body(s"""{"userCode":"$testUserCode"}""")
      .response(asStringAlways)
      .send(backend)
      .asserting { response =>
        response.code.code shouldBe 400
        response.body should include("expired")
      }
  }

  // ==================== deviceVerify tests ====================

  "deviceVerify" should "return success for valid user code" in {
    val deviceCodeRepo = mock[DeviceCodeRepo[ConnectionIO]]
    val userRepo       = mock[UserRepo[ConnectionIO]]

    (deviceCodeRepo.findByUserCode)
      .expects(testUserCode)
      .returning(connPure(Some(pendingDeviceCode)))
      .once()

    val endpoints = createEndpoints(deviceCodeRepo, userRepo)
    val backend   = TapirStubInterpreter(SttpBackendStub(implicitly[MonadError[IO]]))
      .whenServerEndpointRunLogic(endpoints.deviceVerify)
      .backend()

    basicRequest
      .get(uri"http://test/api/v1/auth/device/verify?user_code=$testUserCode")
      .response(asStringAlways)
      .send(backend)
      .asserting { response =>
        response.code.code shouldBe 200
        val result = decode[DeviceAuthorizeResponse](response.body)
        result.isRight shouldBe true
        result.toOption.get.success shouldBe true
        result.toOption.get.message shouldBe "Code is valid"
      }
  }

  it should "normalize user code formats" in {
    val deviceCodeRepo = mock[DeviceCodeRepo[ConnectionIO]]
    val userRepo       = mock[UserRepo[ConnectionIO]]

    // Expects the formatted code after normalization
    (deviceCodeRepo.findByUserCode)
      .expects("ABCD-1234")
      .returning(connPure(Some(pendingDeviceCode)))
      .once()

    val endpoints = createEndpoints(deviceCodeRepo, userRepo)
    val backend   = TapirStubInterpreter(SttpBackendStub(implicitly[MonadError[IO]]))
      .whenServerEndpointRunLogic(endpoints.deviceVerify)
      .backend()

    // Send with lowercase and no dash
    basicRequest
      .get(uri"http://test/api/v1/auth/device/verify?user_code=abcd1234")
      .response(asStringAlways)
      .send(backend)
      .asserting { response =>
        response.code.code shouldBe 200
        val result = decode[DeviceAuthorizeResponse](response.body)
        result.isRight shouldBe true
        result.toOption.get.success shouldBe true
      }
  }

  it should "return error for invalid user code" in {
    val deviceCodeRepo = mock[DeviceCodeRepo[ConnectionIO]]
    val userRepo       = mock[UserRepo[ConnectionIO]]

    (deviceCodeRepo.findByUserCode)
      .expects(*)
      .returning(connPure(None))
      .once()

    val endpoints = createEndpoints(deviceCodeRepo, userRepo)
    val backend   = TapirStubInterpreter(SttpBackendStub(implicitly[MonadError[IO]]))
      .whenServerEndpointRunLogic(endpoints.deviceVerify)
      .backend()

    basicRequest
      .get(uri"http://test/api/v1/auth/device/verify?user_code=INVALID")
      .response(asStringAlways)
      .send(backend)
      .asserting { response =>
        response.code.code shouldBe 400
        response.body should include("Invalid or expired user code")
      }
  }
}
