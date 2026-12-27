package yipada.admin.http.server

import cats.effect.IO
import cats.effect.testing.scalatest.AsyncIOSpec
import io.circe.parser.decode
import org.http4s.{ResponseCookie, SameSite}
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
import yipada.admin.db.{
  AuditLogRepo,
  GroupRepo,
  OrgMemberRepo,
  OrganizationRepo,
  SessionInvalidationRepo,
  SystemAdminRepo,
  UserPreferencesRepo,
  UserRepo,
}
import yipada.admin.http.Codecs.given
import yipada.admin.http.SessionTokenResponse
import yipada.admin.http.endpoints.*
import yipada.admin.model.{
  AuditAction,
  AuditEntry,
  AuditEntryWithUser,
  AuthMethod,
  EntityType,
  Group,
  Organization,
  OrganizationData,
  Theme,
  User,
  UserData,
  UserDetails,
  UserPreferences,
}
import yipada.core.model.{AuditEntryId, Email, OrgId, ProjectId, UserId}
import yipada.test.TestSupport

import java.time.Instant

class AuthServerEndpointsTest
    extends AsyncFlatSpec
    with AsyncIOSpec
    with Matchers
    with AsyncMockFactory
    with TestSupport
    with DbSupport
    with ServerEndpointTestSupport {

  // Test-specific fixtures
  private val testEmail    = Email.fromStringUnsafe("test@example.com")
  private val testPassword = "TestPassword123!"
  private val testHash     = "hashed-password"

  private val testUserData = UserData(
    externalId = None,
    authMethod = AuthMethod.Password,
    details = UserDetails(email = testEmail, firstName = "Test", lastName = "User"),
  )
  private val passwordUser = User(id = testUser.id, data = testUserData)

  private val oidcUserData = UserData(
    externalId = Some("oidc-id-123"),
    authMethod = AuthMethod.Oidc,
    details = UserDetails(email = Email.fromStringUnsafe("oidc@example.com"), firstName = "OIDC", lastName = "User"),
  )
  private val oidcUser = User(id = userId(2), data = oidcUserData)

  private val testAccessToken   = "test-token" // Must match authenticatedRequest token
  private val testRefreshCookie = ResponseCookie(
    name = "refresh_token",
    content = "test-refresh-token",
    maxAge = Some(604800),
    path = Some("/"),
    httpOnly = true,
    secure = true,
    sameSite = Some(SameSite.Strict),
  )
  private val testClearCookie = ResponseCookie(
    name = "refresh_token",
    content = "",
    maxAge = Some(0),
    path = Some("/"),
  )

  private val testSessionPayload = SessionPayload(testUser.id, testEmail.value, "password")

  // Mock PasswordAuth
  private val mockPasswordAuth: PasswordAuth[IO] = new PasswordAuth[IO] {
    override def hashPassword(plainText: String): IO[String]                 = IO.pure(testHash)
    override def checkPassword(plainText: String, hash: String): IO[Boolean] =
      IO.pure(plainText == testPassword && hash == testHash)
  }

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
  private val mockRefreshTokenService: RefreshTokenService[IO] = new RefreshTokenService[IO] {
    override def createToken(userId: UserId): IO[ResponseCookie] = IO.pure(testRefreshCookie)
    override def validateAndRotate(token: String): IO[Either[RefreshTokenError, (UserId, ResponseCookie)]] =
      if token == "valid-refresh-token" then IO.pure(Right((testUser.id, testRefreshCookie)))
      else if token == "expired-refresh-token" then IO.pure(Left(RefreshTokenError.ExpiredToken))
      else if token == "reused-refresh-token" then IO.pure(Left(RefreshTokenError.ReuseDetected))
      else IO.pure(Left(RefreshTokenError.InvalidToken))
    override def revokeAllForUser(userId: UserId): IO[Unit]            = IO.unit
    override def replaceAllForUser(userId: UserId): IO[ResponseCookie] =
      IO.pure(testRefreshCookie.copy(content = "replacement-refresh-token"))
    override def clearCookie: ResponseCookie = testClearCookie
  }

  // Mock PermissionService
  private val noopPermissionService: PermissionService[IO] = new PermissionService[IO] {
    override def getPermissions(userId: UserId): IO[Set[ResolvedPermission]]                        = IO.pure(Set.empty)
    override def hasPermission(userId: UserId, action: Action, scope: PermissionScope): IO[Boolean] =
      IO.pure(false)
    override def hasOrgAccess(userId: UserId, orgId: OrgId): IO[Boolean] = IO.pure(false)
    override def invalidateUser(userId: UserId): IO[Unit]                = IO.unit
    override def invalidateAll: IO[Unit]                                 = IO.unit
  }

  // Mock GroupRepo - no-op for tests
  private val noopGroupRepo: GroupRepo[ConnectionIO] =
    mock[GroupRepo[ConnectionIO]]

  // Mock OrganizationRepo - no-op for tests
  private val noopOrganizationRepo: OrganizationRepo[ConnectionIO] =
    mock[OrganizationRepo[ConnectionIO]]

  // Noop OrgMemberRepo for tests
  private val noopOrgMemberRepo: OrgMemberRepo[ConnectionIO] = new OrgMemberRepo[ConnectionIO] {
    override def addMember(orgId: OrgId, userId: UserId): ConnectionIO[Unit]       = connPure(())
    override def removeMember(orgId: OrgId, userId: UserId): ConnectionIO[Boolean] = connPure(true)
    override def isMember(orgId: OrgId, userId: UserId): ConnectionIO[Boolean]     = connPure(true)
    override def listByUserId(userId: UserId): ConnectionIO[List[OrgId]]           = connPure(List.empty)
    override def countMembers(orgId: OrgId): ConnectionIO[Int]                     = connPure(0)
  }

  // Mock SystemAdminRepo - returns false by default
  private val noopSystemAdminRepo: SystemAdminRepo[ConnectionIO] =
    new SystemAdminRepo[ConnectionIO] {
      override def isSystemAdmin(userId: UserId): ConnectionIO[Boolean] = connPure(false)
      override def addSystemAdmin(userId: UserId): ConnectionIO[Unit]   = connPure(())
    }

  // Mock SessionInvalidationRepo - no-op for tests
  private val noopSessionInvalidationRepo: SessionInvalidationRepo[ConnectionIO] =
    new SessionInvalidationRepo[ConnectionIO] {
      override def getInvalidBefore(userId: UserId): ConnectionIO[Option[Instant]]                  = connPure(None)
      override def invalidateAllForUser(userId: UserId, invalidBefore: Instant): ConnectionIO[Unit] = connPure(())
    }

  // Noop AuditLogRepo for tests
  private val noopAuditLogRepo: AuditLogRepo[ConnectionIO] = new AuditLogRepo[ConnectionIO] {
    override def insert(
        organizationId: Option[OrgId],
        projectId: Option[ProjectId],
        userId: UserId,
        action: AuditAction,
        entityType: EntityType,
        entityId: Int,
        beforeValue: Option[String],
        afterValue: Option[String],
    ): ConnectionIO[AuditEntryId]                                                           = connPure(AuditEntryId(1))
    override def listByProject(orgId: OrgId, projectId: ProjectId, limit: Int, offset: Int) =
      connPure(List.empty[AuditEntry])
    override def listByProjectWithUser(orgId: OrgId, projectId: ProjectId, limit: Int, offset: Int) =
      connPure(List.empty[AuditEntryWithUser])
    override def listByEntity(entityType: EntityType, entityId: Int, limit: Int) =
      connPure(List.empty[AuditEntry])
  }

  // Helper to create endpoints with mocked dependencies
  private def createEndpoints(
      userRepo: UserRepo[ConnectionIO],
      userPreferencesRepo: UserPreferencesRepo[ConnectionIO] = mock[UserPreferencesRepo[ConnectionIO]],
      groupRepo: GroupRepo[ConnectionIO] = noopGroupRepo,
      organizationRepo: OrganizationRepo[ConnectionIO] = noopOrganizationRepo,
      orgMemberRepo: OrgMemberRepo[ConnectionIO] = noopOrgMemberRepo,
      systemAdminRepo: SystemAdminRepo[ConnectionIO] = noopSystemAdminRepo,
      passwordAuth: PasswordAuth[IO] = mockPasswordAuth,
      sessionService: SessionTokenService[IO] = mockSessionService,
      refreshTokenService: RefreshTokenService[IO] = mockRefreshTokenService,
      sessionInvalidationRepo: SessionInvalidationRepo[ConnectionIO] = noopSessionInvalidationRepo,
      permissionService: PermissionService[IO] = noopPermissionService,
      auditLogRepo: AuditLogRepo[ConnectionIO] = noopAuditLogRepo,
  ): AuthServerEndpoints[IO] = {
    val unifiedAuth         = UnifiedAuth(sessionService, userRepo, testTransact)
    val userDeletionService = new UserDeletionServiceImpl[IO](
      userRepo,
      orgMemberRepo,
      groupRepo,
      organizationRepo,
      auditLogRepo,
      refreshTokenService,
      permissionService,
      testTransact,
    )
    AuthServerEndpoints(
      userRepo,
      userPreferencesRepo,
      systemAdminRepo,
      auditLogRepo,
      passwordAuth,
      sessionService,
      refreshTokenService,
      sessionInvalidationRepo,
      permissionService,
      unifiedAuth,
      testTransact,
      userDeletionService,
    )
  }

  // ==================== login tests ====================

  "login" should "return tokens for valid credentials" in {
    val userRepo = mock[UserRepo[ConnectionIO]]

    (userRepo.findByEmail)
      .expects(testEmail)
      .returning(connPure(Some(passwordUser)))
      .once()

    (userRepo.getPasswordHash)
      .expects(testUser.id)
      .returning(connPure(Some(testHash)))
      .once()

    (userRepo.updateLastActive)
      .expects(testUser.id)
      .returning(connPure(()))
      .once()

    val endpoints = createEndpoints(userRepo)
    val backend   = TapirStubInterpreter(SttpBackendStub(implicitly[MonadError[IO]]))
      .whenServerEndpointRunLogic(endpoints.login)
      .backend()

    basicRequest
      .post(uri"http://test/api/v1/auth/login")
      .header("Content-Type", "application/json")
      .body(s"""{"email":"$testEmail","password":"$testPassword"}""")
      .send(backend)
      .asserting { response =>
        response.code.code shouldBe 200
        val result = decode[SessionTokenResponse](response.body.getOrElse(""))
        result.isRight shouldBe true
        result.toOption.get.accessToken shouldBe testAccessToken
      }
  }

  it should "return error for non-existent user" in {
    val userRepo = mock[UserRepo[ConnectionIO]]

    (userRepo.findByEmail)
      .expects(testEmail)
      .returning(connPure(None))
      .once()

    val endpoints = createEndpoints(userRepo)
    val backend   = TapirStubInterpreter(SttpBackendStub(implicitly[MonadError[IO]]))
      .whenServerEndpointRunLogic(endpoints.login)
      .backend()

    basicRequest
      .post(uri"http://test/api/v1/auth/login")
      .header("Content-Type", "application/json")
      .body(s"""{"email":"$testEmail","password":"$testPassword"}""")
      .send(backend)
      .asserting { response =>
        response.code.code shouldBe 400
        response.body.left.getOrElse("") should include("Invalid email or password")
      }
  }

  it should "return error for OIDC user" in {
    val userRepo = mock[UserRepo[ConnectionIO]]

    (userRepo.findByEmail)
      .expects(Email.fromStringUnsafe("oidc@example.com"))
      .returning(connPure(Some(oidcUser)))
      .once()

    val endpoints = createEndpoints(userRepo)
    val backend   = TapirStubInterpreter(SttpBackendStub(implicitly[MonadError[IO]]))
      .whenServerEndpointRunLogic(endpoints.login)
      .backend()

    basicRequest
      .post(uri"http://test/api/v1/auth/login")
      .header("Content-Type", "application/json")
      .body(s"""{"email":"oidc@example.com","password":"any"}""")
      .send(backend)
      .asserting { response =>
        response.code.code shouldBe 400
        response.body.left.getOrElse("") should include("external authentication")
      }
  }

  it should "return error for wrong password" in {
    val userRepo = mock[UserRepo[ConnectionIO]]

    (userRepo.findByEmail)
      .expects(testEmail)
      .returning(connPure(Some(passwordUser)))
      .once()

    (userRepo.getPasswordHash)
      .expects(testUser.id)
      .returning(connPure(Some(testHash)))
      .once()

    val endpoints = createEndpoints(userRepo)
    val backend   = TapirStubInterpreter(SttpBackendStub(implicitly[MonadError[IO]]))
      .whenServerEndpointRunLogic(endpoints.login)
      .backend()

    basicRequest
      .post(uri"http://test/api/v1/auth/login")
      .header("Content-Type", "application/json")
      .body(s"""{"email":"$testEmail","password":"wrongpassword"}""")
      .send(backend)
      .asserting { response =>
        response.code.code shouldBe 400
        response.body.left.getOrElse("") should include("Invalid email or password")
      }
  }

  // ==================== refresh tests ====================

  "refresh" should "return new tokens for valid refresh token" in {
    val userRepo = mock[UserRepo[ConnectionIO]]

    (userRepo.getById)
      .expects(testUser.id)
      .returning(connPure(Some(passwordUser)))
      .once()

    (userRepo.updateLastActive)
      .expects(testUser.id)
      .returning(connPure(()))
      .once()

    val endpoints = createEndpoints(userRepo)
    val backend   = TapirStubInterpreter(SttpBackendStub(implicitly[MonadError[IO]]))
      .whenServerEndpointRunLogic(endpoints.refresh)
      .backend()

    basicRequest
      .post(uri"http://test/api/v1/auth/refresh")
      .cookie("refresh_token", "valid-refresh-token")
      .send(backend)
      .asserting { response =>
        response.code.code shouldBe 200
        val result = decode[SessionTokenResponse](response.body.getOrElse(""))
        result.isRight shouldBe true
        result.toOption.get.accessToken shouldBe testAccessToken
      }
  }

  it should "return error when no refresh token provided" in {
    val userRepo = mock[UserRepo[ConnectionIO]]

    val endpoints = createEndpoints(userRepo)
    val backend   = TapirStubInterpreter(SttpBackendStub(implicitly[MonadError[IO]]))
      .whenServerEndpointRunLogic(endpoints.refresh)
      .backend()

    basicRequest
      .post(uri"http://test/api/v1/auth/refresh")
      .send(backend)
      .asserting { response =>
        response.code.code shouldBe 400
        response.body.left.getOrElse("") should include("No refresh token")
      }
  }

  it should "return error for expired refresh token" in {
    val userRepo = mock[UserRepo[ConnectionIO]]

    val endpoints = createEndpoints(userRepo)
    val backend   = TapirStubInterpreter(SttpBackendStub(implicitly[MonadError[IO]]))
      .whenServerEndpointRunLogic(endpoints.refresh)
      .backend()

    basicRequest
      .post(uri"http://test/api/v1/auth/refresh")
      .cookie("refresh_token", "expired-refresh-token")
      .send(backend)
      .asserting { response =>
        response.code.code shouldBe 400
        response.body.left.getOrElse("") should include("expired")
      }
  }

  it should "return error when refresh token reuse is detected" in {
    val userRepo = mock[UserRepo[ConnectionIO]]

    val endpoints = createEndpoints(userRepo)
    val backend   = TapirStubInterpreter(SttpBackendStub(implicitly[MonadError[IO]]))
      .whenServerEndpointRunLogic(endpoints.refresh)
      .backend()

    basicRequest
      .post(uri"http://test/api/v1/auth/refresh")
      .cookie("refresh_token", "reused-refresh-token")
      .send(backend)
      .asserting { response =>
        response.code.code shouldBe 400
        response.body.left.getOrElse("") should include("reuse")
      }
  }

  // ==================== logout tests ====================

  "logout" should "revoke tokens and clear cookie" in {
    val userRepo = mock[UserRepo[ConnectionIO]]

    (userRepo.getById)
      .expects(testUser.id)
      .returning(connPure(Some(passwordUser)))
      .once()

    val endpoints = createEndpoints(userRepo)
    val backend   = TapirStubInterpreter(SttpBackendStub(implicitly[MonadError[IO]]))
      .whenServerEndpointRunLogic(endpoints.logout)
      .backend()

    authenticatedRequest
      .post(uri"http://test/api/v1/auth/logout")
      .send(backend)
      .asserting { response =>
        response.code.code shouldBe 200
      }
  }

  it should "invalidate access sessions on logout" in {
    val userRepo                = mock[UserRepo[ConnectionIO]]
    val sessionInvalidationRepo = mock[SessionInvalidationRepo[ConnectionIO]]

    (userRepo.getById)
      .expects(testUser.id)
      .returning(connPure(Some(passwordUser)))
      .once()

    (sessionInvalidationRepo.invalidateAllForUser)
      .expects(testUser.id, *)
      .returning(connPure(()))
      .once()

    val endpoints = createEndpoints(userRepo, sessionInvalidationRepo = sessionInvalidationRepo)
    val backend   = TapirStubInterpreter(SttpBackendStub(implicitly[MonadError[IO]]))
      .whenServerEndpointRunLogic(endpoints.logout)
      .backend()

    authenticatedRequest
      .post(uri"http://test/api/v1/auth/logout")
      .send(backend)
      .asserting { response =>
        response.code.code shouldBe 200
      }
  }

  it should "return error for invalid token" in {
    val userRepo = mock[UserRepo[ConnectionIO]]

    val endpoints = createEndpoints(userRepo)
    val backend   = TapirStubInterpreter(SttpBackendStub(implicitly[MonadError[IO]]))
      .whenServerEndpointRunLogic(endpoints.logout)
      .backend()

    basicRequest
      .post(uri"http://test/api/v1/auth/logout")
      .header("Authorization", "Bearer invalid-token")
      .send(backend)
      .asserting { response =>
        response.code.code shouldBe 400
        response.body.left.getOrElse("") should include("Invalid token")
      }
  }

  // ==================== me tests ====================

  "me" should "return current user info" in {
    val userRepo = mock[UserRepo[ConnectionIO]]

    (userRepo.getById)
      .expects(testUser.id)
      .returning(connPure(Some(passwordUser)))
      .once()

    (userRepo.isEmailVerified)
      .expects(testUser.id)
      .returning(connPure(true))
      .once()

    val endpoints = createEndpoints(userRepo)
    val backend   = TapirStubInterpreter(SttpBackendStub(implicitly[MonadError[IO]]))
      .whenServerEndpointRunLogic(endpoints.me)
      .backend()

    authenticatedRequest
      .get(uri"http://test/api/v1/auth/me")
      .send(backend)
      .asserting { response =>
        response.code.code shouldBe 200
        val result = decode[UserInfoResponse](response.body)
        result.isRight shouldBe true
        result.toOption.get.email shouldBe testEmail.value
        result.toOption.get.firstName shouldBe "Test"
        result.toOption.get.emailVerified shouldBe true
      }
  }

  it should "return error for expired token" in {
    val userRepo = mock[UserRepo[ConnectionIO]]

    val endpoints = createEndpoints(userRepo)
    val backend   = TapirStubInterpreter(SttpBackendStub(implicitly[MonadError[IO]]))
      .whenServerEndpointRunLogic(endpoints.me)
      .backend()

    basicRequest
      .get(uri"http://test/api/v1/auth/me")
      .header("Authorization", "Bearer expired-token")
      .send(backend)
      .asserting { response =>
        response.code.code shouldBe 400
        response.body.left.getOrElse("") should include("expired")
      }
  }

  // ==================== updateMe tests ====================

  "updateMe" should "update user profile" in {
    val userRepo = mock[UserRepo[ConnectionIO]]

    (userRepo.getById)
      .expects(testUser.id)
      .returning(connPure(Some(passwordUser)))
      .twice() // Once for auth, once for response

    (userRepo.updateDetails)
      .expects(testUser.id, UserDetails(testEmail, "Updated", "Name"))
      .returning(connPure(Right(1)))
      .once()

    (userRepo.isEmailVerified)
      .expects(testUser.id)
      .returning(connPure(true))
      .once()

    val endpoints = createEndpoints(userRepo)
    val backend   = TapirStubInterpreter(SttpBackendStub(implicitly[MonadError[IO]]))
      .whenServerEndpointRunLogic(endpoints.updateMe)
      .backend()

    authedJsonRequest
      .put(uri"http://test/api/v1/auth/me")
      .body("""{"firstName":"Updated","lastName":"Name"}""")
      .send(backend)
      .asserting { response =>
        response.code.code shouldBe 200
        val result = decode[UserInfoResponse](response.body)
        result.isRight shouldBe true
      }
  }

  // ==================== changePassword tests ====================

  "changePassword" should "set a password for an OAuth-only user" in {
    val userRepo = mock[UserRepo[ConnectionIO]]

    // OAuth-only user: session resolves to the oidc user.
    val oidcSessionPayload                          = SessionPayload(oidcUser.id, "oidc@example.com", "oidc")
    val oidcSessionService: SessionTokenService[IO] = new SessionTokenService[IO] {
      override def createToken(user: AuthenticatedUser): IO[SessionTokenResponse] =
        IO.pure(SessionTokenResponse(testAccessToken, 3600))
      override def validateToken(token: String): IO[Either[SessionError, SessionPayload]] =
        if token == testAccessToken then IO.pure(Right(oidcSessionPayload))
        else IO.pure(Left(SessionError.InvalidToken("Invalid")))
    }

    (userRepo.getById)
      .expects(oidcUser.id)
      .returning(connPure(Some(oidcUser)))
      .once()

    (userRepo.setPasswordAndEnable)
      .expects(oidcUser.id, testHash)
      .returning(connPure(true))
      .once()

    val endpoints = createEndpoints(userRepo, sessionService = oidcSessionService)
    val backend   = TapirStubInterpreter(SttpBackendStub(implicitly[MonadError[IO]]))
      .whenServerEndpointRunLogic(endpoints.changePassword)
      .backend()

    authedJsonRequest
      .put(uri"http://test/api/v1/auth/me/password")
      .body("""{"newPassword":"NewPassword456!"}""")
      .send(backend)
      .asserting { response =>
        response.code.code shouldBe 204
      }
  }

  it should "change the password for a password user with the correct current password" in {
    val userRepo = mock[UserRepo[ConnectionIO]]

    (userRepo.getById)
      .expects(testUser.id)
      .returning(connPure(Some(passwordUser)))
      .once()

    (userRepo.getPasswordHash)
      .expects(testUser.id)
      .returning(connPure(Some(testHash)))
      .once()

    (userRepo.setPasswordAndEnable)
      .expects(testUser.id, testHash)
      .returning(connPure(true))
      .once()

    val sessionInvalidationRepo = mock[SessionInvalidationRepo[ConnectionIO]]
    (sessionInvalidationRepo.invalidateAllForUser)
      .expects(testUser.id, *)
      .returning(connPure(()))
      .once()

    val endpoints = createEndpoints(userRepo, sessionInvalidationRepo = sessionInvalidationRepo)
    val backend   = TapirStubInterpreter(SttpBackendStub(implicitly[MonadError[IO]]))
      .whenServerEndpointRunLogic(endpoints.changePassword)
      .backend()

    authedJsonRequest
      .put(uri"http://test/api/v1/auth/me/password")
      .body(s"""{"currentPassword":"$testPassword","newPassword":"NewPassword456!"}""")
      .send(backend)
      .asserting { response =>
        response.code.code shouldBe 204
        response.header("Set-Cookie").getOrElse("") should include("refresh_token=replacement-refresh-token")
      }
  }

  it should "reject a change when the current password is incorrect" in {
    val userRepo = mock[UserRepo[ConnectionIO]]

    (userRepo.getById)
      .expects(testUser.id)
      .returning(connPure(Some(passwordUser)))
      .once()

    (userRepo.getPasswordHash)
      .expects(testUser.id)
      .returning(connPure(Some(testHash)))
      .once()

    val endpoints = createEndpoints(userRepo)
    val backend   = TapirStubInterpreter(SttpBackendStub(implicitly[MonadError[IO]]))
      .whenServerEndpointRunLogic(endpoints.changePassword)
      .backend()

    authedJsonRequest
      .put(uri"http://test/api/v1/auth/me/password")
      .body("""{"currentPassword":"wrongpassword","newPassword":"NewPassword456!"}""")
      .send(backend)
      .asserting { response =>
        response.code.code shouldBe 400
        response.body should include("Current password is incorrect")
      }
  }

  it should "reject a change when a password user omits the current password" in {
    val userRepo = mock[UserRepo[ConnectionIO]]

    (userRepo.getById)
      .expects(testUser.id)
      .returning(connPure(Some(passwordUser)))
      .once()

    val endpoints = createEndpoints(userRepo)
    val backend   = TapirStubInterpreter(SttpBackendStub(implicitly[MonadError[IO]]))
      .whenServerEndpointRunLogic(endpoints.changePassword)
      .backend()

    authedJsonRequest
      .put(uri"http://test/api/v1/auth/me/password")
      .body("""{"newPassword":"NewPassword456!"}""")
      .send(backend)
      .asserting { response =>
        response.code.code shouldBe 400
        response.body should include("Current password is required")
      }
  }

  it should "reject a change when the new password equals the current password" in {
    val userRepo = mock[UserRepo[ConnectionIO]]

    (userRepo.getById)
      .expects(testUser.id)
      .returning(connPure(Some(passwordUser)))
      .once()

    (userRepo.getPasswordHash)
      .expects(testUser.id)
      .returning(connPure(Some(testHash)))
      .once()

    val endpoints = createEndpoints(userRepo)
    val backend   = TapirStubInterpreter(SttpBackendStub(implicitly[MonadError[IO]]))
      .whenServerEndpointRunLogic(endpoints.changePassword)
      .backend()

    authedJsonRequest
      .put(uri"http://test/api/v1/auth/me/password")
      .body(s"""{"currentPassword":"$testPassword","newPassword":"$testPassword"}""")
      .send(backend)
      .asserting { response =>
        response.code.code shouldBe 400
        response.body should include("different")
      }
  }

  it should "reject a new password that fails the password policy" in {
    val userRepo = mock[UserRepo[ConnectionIO]]

    (userRepo.getById)
      .expects(testUser.id)
      .returning(connPure(Some(passwordUser)))
      .once()

    val endpoints = createEndpoints(userRepo)
    val backend   = TapirStubInterpreter(SttpBackendStub(implicitly[MonadError[IO]]))
      .whenServerEndpointRunLogic(endpoints.changePassword)
      .backend()

    authedJsonRequest
      .put(uri"http://test/api/v1/auth/me/password")
      .body("""{"currentPassword":"TestPassword123!","newPassword":"weak"}""")
      .send(backend)
      .asserting { response =>
        response.code.code shouldBe 400
        response.body should include("at least 8 characters")
      }
  }

  // ==================== getPreferences tests ====================

  "getPreferences" should "return user preferences" in {
    val userRepo            = mock[UserRepo[ConnectionIO]]
    val userPreferencesRepo = mock[UserPreferencesRepo[ConnectionIO]]

    (userRepo.getById)
      .expects(testUser.id)
      .returning(connPure(Some(passwordUser)))
      .once()

    (userPreferencesRepo.get)
      .expects(testUser.id)
      .returning(connPure(Some(UserPreferences(testUser.id, Theme.Light))))
      .once()

    val endpoints = createEndpoints(userRepo, userPreferencesRepo)
    val backend   = TapirStubInterpreter(SttpBackendStub(implicitly[MonadError[IO]]))
      .whenServerEndpointRunLogic(endpoints.getPreferences)
      .backend()

    authenticatedRequest
      .get(uri"http://test/api/v1/auth/preferences")
      .send(backend)
      .asserting { response =>
        response.code.code shouldBe 200
        val result = decode[UserPreferencesResponse](response.body)
        result.isRight shouldBe true
        result.toOption.get.theme shouldBe "light"
      }
  }

  it should "return default theme when no preferences exist" in {
    val userRepo            = mock[UserRepo[ConnectionIO]]
    val userPreferencesRepo = mock[UserPreferencesRepo[ConnectionIO]]

    (userRepo.getById)
      .expects(testUser.id)
      .returning(connPure(Some(passwordUser)))
      .once()

    (userPreferencesRepo.get)
      .expects(testUser.id)
      .returning(connPure(None))
      .once()

    val endpoints = createEndpoints(userRepo, userPreferencesRepo)
    val backend   = TapirStubInterpreter(SttpBackendStub(implicitly[MonadError[IO]]))
      .whenServerEndpointRunLogic(endpoints.getPreferences)
      .backend()

    authenticatedRequest
      .get(uri"http://test/api/v1/auth/preferences")
      .send(backend)
      .asserting { response =>
        response.code.code shouldBe 200
        val result = decode[UserPreferencesResponse](response.body)
        result.isRight shouldBe true
        result.toOption.get.theme shouldBe "dark" // Default theme
      }
  }

  // ==================== updatePreferences tests ====================

  "updatePreferences" should "update user preferences" in {
    val userRepo            = mock[UserRepo[ConnectionIO]]
    val userPreferencesRepo = mock[UserPreferencesRepo[ConnectionIO]]

    (userRepo.getById)
      .expects(testUser.id)
      .returning(connPure(Some(passwordUser)))
      .once()

    (userPreferencesRepo.upsert)
      .expects(testUser.id, Theme.Light)
      .returning(connPure(()))
      .once()

    val endpoints = createEndpoints(userRepo, userPreferencesRepo)
    val backend   = TapirStubInterpreter(SttpBackendStub(implicitly[MonadError[IO]]))
      .whenServerEndpointRunLogic(endpoints.updatePreferences)
      .backend()

    authedJsonRequest
      .put(uri"http://test/api/v1/auth/preferences")
      .body("""{"theme":"light"}""")
      .send(backend)
      .asserting { response =>
        response.code.code shouldBe 200
        val result = decode[UserPreferencesResponse](response.body)
        result.isRight shouldBe true
        result.toOption.get.theme shouldBe "light"
      }
  }

  it should "return error for invalid theme" in {
    val userRepo            = mock[UserRepo[ConnectionIO]]
    val userPreferencesRepo = mock[UserPreferencesRepo[ConnectionIO]]

    (userRepo.getById)
      .expects(testUser.id)
      .returning(connPure(Some(passwordUser)))
      .once()

    val endpoints = createEndpoints(userRepo, userPreferencesRepo)
    val backend   = TapirStubInterpreter(SttpBackendStub(implicitly[MonadError[IO]]))
      .whenServerEndpointRunLogic(endpoints.updatePreferences)
      .backend()

    authedJsonRequest
      .put(uri"http://test/api/v1/auth/preferences")
      .body("""{"theme":"invalid"}""")
      .send(backend)
      .asserting { response =>
        response.code.code shouldBe 400
        response.body should include("Invalid theme")
      }
  }

  // ==================== permissionsMe tests ====================

  "permissionsMe" should "return user permissions for org" in {
    val userRepo                               = mock[UserRepo[ConnectionIO]]
    val orgScope: PermissionScope.Organization = PermissionScope.Organization(testOrgId)
    val projectScope: PermissionScope.Project  = PermissionScope.Project(testOrgId, testProjectId)
    val permissions                            = Set(
      ResolvedPermission(Action.Org.Read, orgScope),
      ResolvedPermission(Action.Project.Read, projectScope),
    )

    val permissionServiceWithPerms: PermissionService[IO] = new PermissionService[IO] {
      override def getPermissions(userId: UserId): IO[Set[ResolvedPermission]] = IO.pure(permissions)
      override def hasPermission(userId: UserId, action: Action, scope: PermissionScope): IO[Boolean] =
        IO.pure(false)
      override def hasOrgAccess(userId: UserId, orgId: OrgId): IO[Boolean] = IO.pure(false)
      override def invalidateUser(userId: UserId): IO[Unit]                = IO.unit
      override def invalidateAll: IO[Unit]                                 = IO.unit
    }

    (userRepo.getById)
      .expects(testUser.id)
      .returning(connPure(Some(passwordUser)))
      .once()

    val endpoints = createEndpoints(userRepo, permissionService = permissionServiceWithPerms)
    val backend   = TapirStubInterpreter(SttpBackendStub(implicitly[MonadError[IO]]))
      .whenServerEndpointRunLogic(endpoints.permissionsMe)
      .backend()

    authenticatedRequest
      .get(uri"http://test/api/v1/orgs/1/permissions/me")
      .send(backend)
      .asserting { response =>
        response.code.code shouldBe 200
        val result = decode[UserPermissionsResponse](response.body)
        result.isRight shouldBe true
        result.toOption.get.organizationId shouldBe testOrgId
        result.toOption.get.permissions.length shouldBe 2
      }
  }

  // ==================== deletionPreview tests ====================

  "deletionPreview" should "return orgs to be deleted when user is last member" in {
    val userRepo         = mock[UserRepo[ConnectionIO]]
    val groupRepo        = mock[GroupRepo[ConnectionIO]]
    val organizationRepo = mock[OrganizationRepo[ConnectionIO]]
    val orgMemberRepo    = mock[OrgMemberRepo[ConnectionIO]]

    val testOrg1 = Organization(testOrgId, OrganizationData("Org 1"))
    val testOrg2 = Organization(orgId(2), OrganizationData("Org 2"))

    (userRepo.getById)
      .expects(testUser.id)
      .returning(connPure(Some(passwordUser)))
      .once()

    (organizationRepo.listByUserId)
      .expects(testUser.id)
      .returning(connPure(List(testOrg1, testOrg2)))
      .once()

    // Org 1: User is the only member (will be deleted)
    (orgMemberRepo.countMembers)
      .expects(testOrgId)
      .returning(connPure(1))
      .once()

    (groupRepo.countOrgAdminGroupMembers)
      .expects(testOrgId)
      .returning(connPure(1))
      .once()

    (groupRepo.listUserGroups)
      .expects(testOrgId, testUser.id)
      .returning(connPure(List(Group(groupId(1), testOrgId, "Administrators", None, false))))
      .once()

    // Org 2: Multiple members, user is not last admin
    (orgMemberRepo.countMembers)
      .expects(orgId(2))
      .returning(connPure(5))
      .once()

    (groupRepo.countOrgAdminGroupMembers)
      .expects(orgId(2))
      .returning(connPure(2))
      .once()

    (groupRepo.listUserGroups)
      .expects(orgId(2), testUser.id)
      .returning(connPure(List(Group(groupId(2), orgId(2), "Member", None, false))))
      .once()

    val endpoints =
      createEndpoints(
        userRepo,
        groupRepo = groupRepo,
        organizationRepo = organizationRepo,
        orgMemberRepo = orgMemberRepo,
      )
    val backend = TapirStubInterpreter(SttpBackendStub(implicitly[MonadError[IO]]))
      .whenServerEndpointRunLogic(endpoints.deletionPreview)
      .backend()

    authenticatedRequest
      .get(uri"http://test/api/v1/auth/me/deletion-preview")
      .send(backend)
      .asserting { response =>
        response.code.code shouldBe 200
        val result = decode[DeletionPreviewResponse](response.body)
        result.isRight shouldBe true
        val preview = result.toOption.get
        preview.organizationsToDelete.length shouldBe 1
        preview.organizationsToDelete.head.name shouldBe "Org 1"
        preview.organizationsRequiringNewAdmin.length shouldBe 0
        preview.groupMemberships shouldBe 2
        preview.canDelete shouldBe true
      }
  }

  // ==================== deleteMe tests ====================

  "deleteMe" should "delete password user with valid password" in {
    val userRepo         = mock[UserRepo[ConnectionIO]]
    val groupRepo        = mock[GroupRepo[ConnectionIO]]
    val organizationRepo = mock[OrganizationRepo[ConnectionIO]]

    (userRepo.getById)
      .expects(testUser.id)
      .returning(connPure(Some(passwordUser)))
      .once()

    (userRepo.getPasswordHash)
      .expects(testUser.id)
      .returning(connPure(Some(testHash)))
      .once()

    (organizationRepo.listByUserId)
      .expects(testUser.id)
      .returning(connPure(List.empty))
      .once()

    (userRepo.delete)
      .expects(testUser.id)
      .returning(connPure(true))
      .once()

    val endpoints = createEndpoints(userRepo, groupRepo = groupRepo, organizationRepo = organizationRepo)
    val backend   = TapirStubInterpreter(SttpBackendStub(implicitly[MonadError[IO]]))
      .whenServerEndpointRunLogic(endpoints.deleteMe)
      .backend()

    authedJsonRequest
      .delete(uri"http://test/api/v1/auth/me")
      .body(s"""{"password":"$testPassword"}""")
      .send(backend)
      .asserting { response =>
        response.code.code shouldBe 204
      }
  }

  it should "return error with wrong password" in {
    val userRepo         = mock[UserRepo[ConnectionIO]]
    val groupRepo        = mock[GroupRepo[ConnectionIO]]
    val organizationRepo = mock[OrganizationRepo[ConnectionIO]]

    (userRepo.getById)
      .expects(testUser.id)
      .returning(connPure(Some(passwordUser)))
      .once()

    (userRepo.getPasswordHash)
      .expects(testUser.id)
      .returning(connPure(Some(testHash)))
      .once()

    val endpoints = createEndpoints(userRepo, groupRepo = groupRepo, organizationRepo = organizationRepo)
    val backend   = TapirStubInterpreter(SttpBackendStub(implicitly[MonadError[IO]]))
      .whenServerEndpointRunLogic(endpoints.deleteMe)
      .backend()

    authedJsonRequest
      .delete(uri"http://test/api/v1/auth/me")
      .body("""{"password":"wrongpassword"}""")
      .send(backend)
      .asserting { response =>
        response.code.code shouldBe 400
        response.body should include("Invalid password")
      }
  }

  it should "return error when password user provides no password" in {
    val userRepo         = mock[UserRepo[ConnectionIO]]
    val groupRepo        = mock[GroupRepo[ConnectionIO]]
    val organizationRepo = mock[OrganizationRepo[ConnectionIO]]

    (userRepo.getById)
      .expects(testUser.id)
      .returning(connPure(Some(passwordUser)))
      .once()

    val endpoints = createEndpoints(userRepo, groupRepo = groupRepo, organizationRepo = organizationRepo)
    val backend   = TapirStubInterpreter(SttpBackendStub(implicitly[MonadError[IO]]))
      .whenServerEndpointRunLogic(endpoints.deleteMe)
      .backend()

    authedJsonRequest
      .delete(uri"http://test/api/v1/auth/me")
      .body("""{}""")
      .send(backend)
      .asserting { response =>
        response.code.code shouldBe 400
        response.body should include("Password is required")
      }
  }

  it should "delete OIDC user with valid email" in {
    val userRepo         = mock[UserRepo[ConnectionIO]]
    val groupRepo        = mock[GroupRepo[ConnectionIO]]
    val organizationRepo = mock[OrganizationRepo[ConnectionIO]]

    // For OIDC users, we need a session that returns the OIDC user
    val oidcSessionPayload                          = SessionPayload(oidcUser.id, "oidc@example.com", "oidc")
    val oidcSessionService: SessionTokenService[IO] = new SessionTokenService[IO] {
      override def createToken(user: AuthenticatedUser): IO[SessionTokenResponse] =
        IO.pure(SessionTokenResponse(testAccessToken, 3600))
      override def validateToken(token: String): IO[Either[SessionError, SessionPayload]] =
        if token == testAccessToken then IO.pure(Right(oidcSessionPayload))
        else IO.pure(Left(SessionError.InvalidToken("Invalid")))
    }

    (userRepo.getById)
      .expects(oidcUser.id)
      .returning(connPure(Some(oidcUser)))
      .once()

    (organizationRepo.listByUserId)
      .expects(oidcUser.id)
      .returning(connPure(List.empty))
      .once()

    (userRepo.delete)
      .expects(oidcUser.id)
      .returning(connPure(true))
      .once()

    val endpoints = createEndpoints(
      userRepo,
      groupRepo = groupRepo,
      organizationRepo = organizationRepo,
      sessionService = oidcSessionService,
    )
    val backend = TapirStubInterpreter(SttpBackendStub(implicitly[MonadError[IO]]))
      .whenServerEndpointRunLogic(endpoints.deleteMe)
      .backend()

    authedJsonRequest
      .delete(uri"http://test/api/v1/auth/me")
      .body("""{"email":"oidc@example.com"}""")
      .send(backend)
      .asserting { response =>
        response.code.code shouldBe 204
      }
  }

  it should "return error when OIDC user provides wrong email" in {
    val userRepo         = mock[UserRepo[ConnectionIO]]
    val groupRepo        = mock[GroupRepo[ConnectionIO]]
    val organizationRepo = mock[OrganizationRepo[ConnectionIO]]

    // For OIDC users, we need a session that returns the OIDC user
    val oidcSessionPayload                          = SessionPayload(oidcUser.id, "oidc@example.com", "oidc")
    val oidcSessionService: SessionTokenService[IO] = new SessionTokenService[IO] {
      override def createToken(user: AuthenticatedUser): IO[SessionTokenResponse] =
        IO.pure(SessionTokenResponse(testAccessToken, 3600))
      override def validateToken(token: String): IO[Either[SessionError, SessionPayload]] =
        if token == testAccessToken then IO.pure(Right(oidcSessionPayload))
        else IO.pure(Left(SessionError.InvalidToken("Invalid")))
    }

    (userRepo.getById)
      .expects(oidcUser.id)
      .returning(connPure(Some(oidcUser)))
      .once()

    val endpoints = createEndpoints(
      userRepo,
      groupRepo = groupRepo,
      organizationRepo = organizationRepo,
      sessionService = oidcSessionService,
    )
    val backend = TapirStubInterpreter(SttpBackendStub(implicitly[MonadError[IO]]))
      .whenServerEndpointRunLogic(endpoints.deleteMe)
      .backend()

    authedJsonRequest
      .delete(uri"http://test/api/v1/auth/me")
      .body("""{"email":"wrong@example.com"}""")
      .send(backend)
      .asserting { response =>
        response.code.code shouldBe 400
        response.body should include("Email does not match")
      }
  }

  it should "cascade delete orgs where user is last member" in {
    val userRepo         = mock[UserRepo[ConnectionIO]]
    val groupRepo        = mock[GroupRepo[ConnectionIO]]
    val organizationRepo = mock[OrganizationRepo[ConnectionIO]]
    val orgMemberRepo    = mock[OrgMemberRepo[ConnectionIO]]

    val testOrg = Organization(testOrgId, OrganizationData("Test Org"))

    (userRepo.getById)
      .expects(testUser.id)
      .returning(connPure(Some(passwordUser)))
      .once()

    (userRepo.getPasswordHash)
      .expects(testUser.id)
      .returning(connPure(Some(testHash)))
      .once()

    (organizationRepo.listByUserId)
      .expects(testUser.id)
      .returning(connPure(List(testOrg)))
      .once()

    (orgMemberRepo.countMembers)
      .expects(testOrgId)
      .returning(connPure(1))
      .once()

    (groupRepo.countOrgAdminGroupMembers)
      .expects(testOrgId)
      .returning(connPure(1))
      .once()

    (groupRepo.listUserGroups)
      .expects(testOrgId, testUser.id)
      .returning(connPure(List(Group(groupId(1), testOrgId, "Administrators", None, false))))
      .once()

    // Org should be deleted
    (organizationRepo.delete)
      .expects(testOrgId)
      .returning(connPure(true))
      .once()

    (userRepo.delete)
      .expects(testUser.id)
      .returning(connPure(true))
      .once()

    val endpoints =
      createEndpoints(
        userRepo,
        groupRepo = groupRepo,
        organizationRepo = organizationRepo,
        orgMemberRepo = orgMemberRepo,
      )
    val backend = TapirStubInterpreter(SttpBackendStub(implicitly[MonadError[IO]]))
      .whenServerEndpointRunLogic(endpoints.deleteMe)
      .backend()

    authedJsonRequest
      .delete(uri"http://test/api/v1/auth/me")
      .body(s"""{"password":"$testPassword"}""")
      .send(backend)
      .asserting { response =>
        response.code.code shouldBe 204
      }
  }

  it should "block deletion when user is last admin with other members" in {
    val userRepo         = mock[UserRepo[ConnectionIO]]
    val groupRepo        = mock[GroupRepo[ConnectionIO]]
    val organizationRepo = mock[OrganizationRepo[ConnectionIO]]
    val orgMemberRepo    = mock[OrgMemberRepo[ConnectionIO]]

    val testOrg = Organization(testOrgId, OrganizationData("Test Org"))

    (userRepo.getById)
      .expects(testUser.id)
      .returning(connPure(Some(passwordUser)))
      .once()

    (userRepo.getPasswordHash)
      .expects(testUser.id)
      .returning(connPure(Some(testHash)))
      .once()

    (organizationRepo.listByUserId)
      .expects(testUser.id)
      .returning(connPure(List(testOrg)))
      .once()

    // User is last admin but org has other members
    (orgMemberRepo.countMembers)
      .expects(testOrgId)
      .returning(connPure(5))
      .once()

    (groupRepo.countOrgAdminGroupMembers)
      .expects(testOrgId)
      .returning(connPure(1))
      .once()

    (groupRepo.listUserGroups)
      .expects(testOrgId, testUser.id)
      .returning(connPure(List(Group(groupId(1), testOrgId, "Administrators", None, false))))
      .once()

    val endpoints =
      createEndpoints(
        userRepo,
        groupRepo = groupRepo,
        organizationRepo = organizationRepo,
        orgMemberRepo = orgMemberRepo,
      )
    val backend = TapirStubInterpreter(SttpBackendStub(implicitly[MonadError[IO]]))
      .whenServerEndpointRunLogic(endpoints.deleteMe)
      .backend()

    authedJsonRequest
      .delete(uri"http://test/api/v1/auth/me")
      .body(s"""{"password":"$testPassword"}""")
      .send(backend)
      .asserting { response =>
        response.code.code shouldBe 400
        response.body should include("Promote another admin")
      }
  }
}
