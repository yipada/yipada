package yipada.admin.http.server

import cats.effect.IO
import cats.effect.testing.scalatest.AsyncIOSpec
import io.circe.parser.decode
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
import yipada.admin.auth.UserDeletionService
import yipada.admin.db.*
import yipada.admin.http.endpoints.BaseEndpoints.ErrorResponse
import yipada.admin.http.endpoints.SystemEndpoints.*
import yipada.admin.http.endpoints.{DeletionPreviewResponse, OrgSummary}
import yipada.core.model.{Email, PasswordResetTokenId, UserId}
import yipada.test.TestSupport

import java.time.Instant

class SystemServerEndpointsTest
    extends AsyncFlatSpec
    with AsyncIOSpec
    with Matchers
    with AsyncMockFactory
    with TestSupport
    with DbSupport
    with ServerEndpointTestSupport {

  private val now = Instant.parse("2025-01-01T00:00:00Z")

  private val testStats = SystemStats(
    totalOrganizations = 10,
    totalProjects = 50,
    totalFlags = 200,
    totalEnvironments = 150,
    totalUsers = 100,
    activeSseConnections = 25,
  )

  private val testUser1 = SystemUser(
    id = 1,
    email = "user@test.com",
    firstName = "Test",
    lastName = "User",
    authMethod = "password",
    createdAt = now,
    organizationCount = 2,
    lastActiveAt = Some(now),
  )

  private val testOrg = SystemOrganization(
    id = 1,
    name = "Test Org",
    projectCount = 5,
    userCount = 10,
    createdAt = now,
  )

  private val testConnection = SystemConnection(
    id = 1,
    organizationId = 1,
    organizationName = "Test Org",
    projectId = 1,
    projectName = "Test Project",
    environmentId = 1,
    environmentName = "Production",
    sdkName = Some("yipada-js"),
    sdkVersion = Some("1.0.0"),
    connectedAt = now,
    ipAddress = Some("127.0.0.1"),
  )

  private val emptyPreview: DeletionPreviewResponse =
    DeletionPreviewResponse(Nil, Nil, 0, canDelete = true)

  private val noopUserDeletionService: UserDeletionService[IO] = new UserDeletionService[IO] {
    override def previewDeletion(targetUserId: UserId): IO[DeletionPreviewResponse] =
      IO.pure(emptyPreview)
    override def deleteUser(
        actorUserId: UserId,
        targetUserId: UserId,
        beforeJson: String,
    ): IO[Either[String, Unit]] = IO.pure(Right(()))
  }

  private def createEndpoints(
      systemRepo: SystemRepo[ConnectionIO],
      systemAdminRepo: SystemAdminRepo[ConnectionIO],
      userRepo: UserRepo[ConnectionIO] = mock[UserRepo[ConnectionIO]],
      userDeletionService: UserDeletionService[IO] = noopUserDeletionService,
      passwordResetRepo: PasswordResetRepo[ConnectionIO] = mock[PasswordResetRepo[ConnectionIO]],
      security: String => IO[Either[ErrorResponse, _root_.yipada.admin.auth.AuthenticatedUser]] = authenticatedAs(
        testUser
      ),
  ): SystemServerEndpoints[IO] =
    SystemServerEndpoints(
      systemRepo,
      systemAdminRepo,
      userRepo,
      userDeletionService,
      passwordResetRepo,
      security,
      testTransact,
      "https://yipada.test",
    )

  private def mockAdminRepo(isAdmin: Boolean): SystemAdminRepo[ConnectionIO] = {
    val repo = mock[SystemAdminRepo[ConnectionIO]]
    (repo.isSystemAdmin).expects(userId(1)).returning(connPure(isAdmin)).once()
    repo
  }

  // ==================== getStats tests ====================

  "getStats" should "return system stats for admin" in {
    val systemRepo = mock[SystemRepo[ConnectionIO]]
    (() => systemRepo.getStats).expects().returning(connPure(testStats)).once()

    val endpoints = createEndpoints(systemRepo, mockAdminRepo(true))
    val backend   = TapirStubInterpreter(SttpBackendStub(implicitly[MonadError[IO]]))
      .whenServerEndpointRunLogic(endpoints.getStats)
      .backend()

    authenticatedRequest
      .get(uri"http://test/api/v1/system/stats")
      .send(backend)
      .asserting { response =>
        response.code.code shouldBe 200
        val result = decode[SystemStatsResponse](response.body)
        result.isRight shouldBe true
        val stats = result.toOption.get
        stats.totalOrganizations shouldBe 10
        stats.totalUsers shouldBe 100
        stats.activeSseConnections shouldBe 25
      }
  }

  it should "deny non-admin user" in {
    val systemRepo = mock[SystemRepo[ConnectionIO]]

    val endpoints = createEndpoints(systemRepo, mockAdminRepo(false))
    val backend   = TapirStubInterpreter(SttpBackendStub(implicitly[MonadError[IO]]))
      .whenServerEndpointRunLogic(endpoints.getStats)
      .backend()

    authenticatedRequest
      .get(uri"http://test/api/v1/system/stats")
      .send(backend)
      .asserting { response =>
        response.code.code shouldBe 400
        response.body should include("System admin access required")
      }
  }

  // ==================== getUsers tests ====================

  "getUsers" should "return paginated users" in {
    val systemRepo = mock[SystemRepo[ConnectionIO]]
    (systemRepo.getUsers)
      .expects(20, 0)
      .returning(connPure(PaginatedResult(List(testUser1), 1)))
      .once()

    val endpoints = createEndpoints(systemRepo, mockAdminRepo(true))
    val backend   = TapirStubInterpreter(SttpBackendStub(implicitly[MonadError[IO]]))
      .whenServerEndpointRunLogic(endpoints.getUsers)
      .backend()

    authenticatedRequest
      .get(uri"http://test/api/v1/system/users")
      .send(backend)
      .asserting { response =>
        response.code.code shouldBe 200
        val result = decode[PaginatedUsersResponse](response.body)
        result.isRight shouldBe true
        val page = result.toOption.get
        page.items should have size 1
        page.total shouldBe 1
        page.items.head.email shouldBe "user@test.com"
      }
  }

  // ==================== getOrganizations tests ====================

  "getOrganizations" should "return paginated organizations" in {
    val systemRepo = mock[SystemRepo[ConnectionIO]]
    (systemRepo.getOrganizations)
      .expects(20, 0)
      .returning(connPure(PaginatedResult(List(testOrg), 1)))
      .once()

    val endpoints = createEndpoints(systemRepo, mockAdminRepo(true))
    val backend   = TapirStubInterpreter(SttpBackendStub(implicitly[MonadError[IO]]))
      .whenServerEndpointRunLogic(endpoints.getOrganizations)
      .backend()

    authenticatedRequest
      .get(uri"http://test/api/v1/system/organizations")
      .send(backend)
      .asserting { response =>
        response.code.code shouldBe 200
        val result = decode[PaginatedOrganizationsResponse](response.body)
        result.isRight shouldBe true
        val page = result.toOption.get
        page.items should have size 1
        page.items.head.name shouldBe "Test Org"
      }
  }

  // ==================== getConnections tests ====================

  "getConnections" should "return paginated connections" in {
    val systemRepo = mock[SystemRepo[ConnectionIO]]
    (systemRepo.getConnections)
      .expects(20, 0, None)
      .returning(connPure(PaginatedResult(List(testConnection), 1)))
      .once()

    val endpoints = createEndpoints(systemRepo, mockAdminRepo(true))
    val backend   = TapirStubInterpreter(SttpBackendStub(implicitly[MonadError[IO]]))
      .whenServerEndpointRunLogic(endpoints.getConnections)
      .backend()

    authenticatedRequest
      .get(uri"http://test/api/v1/system/connections")
      .send(backend)
      .asserting { response =>
        response.code.code shouldBe 200
        val result = decode[PaginatedConnectionsResponse](response.body)
        result.isRight shouldBe true
        val page = result.toOption.get
        page.items should have size 1
        page.items.head.organizationName shouldBe "Test Org"
      }
  }

  it should "filter by organizationId" in {
    val systemRepo = mock[SystemRepo[ConnectionIO]]
    (systemRepo.getConnections)
      .expects(20, 0, Some(1))
      .returning(connPure(PaginatedResult(List(testConnection), 1)))
      .once()

    val endpoints = createEndpoints(systemRepo, mockAdminRepo(true))
    val backend   = TapirStubInterpreter(SttpBackendStub(implicitly[MonadError[IO]]))
      .whenServerEndpointRunLogic(endpoints.getConnections)
      .backend()

    authenticatedRequest
      .get(uri"http://test/api/v1/system/connections?organizationId=1")
      .send(backend)
      .asserting { response =>
        response.code.code shouldBe 200
      }
  }

  // ==================== getOrgUsage tests ====================

  "getOrgUsage" should "return usage with current and previous months" in {
    val systemRepo = mock[SystemRepo[ConnectionIO]]
    val current    = OrgUsageRow("2025-01", 1000, 600, 400, 50, 3600, 5000)
    val previous   = OrgUsageRow("2024-12", 800, 500, 300, 40, 7200, 4000)

    (systemRepo.getOrganizationById).expects(1).returning(connPure(Some((1, "Test Org")))).once()
    (systemRepo.getOrgUsageHistory).expects(1).returning(connPure(List(current, previous))).once()
    (systemRepo.getActiveConnectionCountByOrg).expects(1).returning(connPure(5)).once()

    val endpoints = createEndpoints(systemRepo, mockAdminRepo(true))
    val backend   = TapirStubInterpreter(SttpBackendStub(implicitly[MonadError[IO]]))
      .whenServerEndpointRunLogic(endpoints.getOrgUsage)
      .backend()

    authenticatedRequest
      .get(uri"http://test/api/v1/system/organizations/1/usage")
      .send(backend)
      .asserting { response =>
        response.code.code shouldBe 200
        val result = decode[OrgUsageResponse](response.body)
        result.isRight shouldBe true
        val usage = result.toOption.get
        usage.organizationName shouldBe "Test Org"
        usage.currentMonth.totalRequests shouldBe 1000
        // SSE seconds converted to hours: 3600 / 3600 = 1.0
        usage.currentMonth.sseConnectionHours shouldBe BigDecimal(1.0)
        usage.previousMonths should have size 1
        usage.activeConnections shouldBe 5
      }
  }

  it should "return 404 when org not found" in {
    val systemRepo = mock[SystemRepo[ConnectionIO]]
    (systemRepo.getOrganizationById).expects(999).returning(connPure(None)).once()
    (systemRepo.getOrgUsageHistory).expects(999).returning(connPure(List.empty)).once()
    (systemRepo.getActiveConnectionCountByOrg).expects(999).returning(connPure(0)).once()

    val endpoints = createEndpoints(systemRepo, mockAdminRepo(true))
    val backend   = TapirStubInterpreter(SttpBackendStub(implicitly[MonadError[IO]]))
      .whenServerEndpointRunLogic(endpoints.getOrgUsage)
      .backend()

    authenticatedRequest
      .get(uri"http://test/api/v1/system/organizations/999/usage")
      .send(backend)
      .asserting { response =>
        response.code.code shouldBe 400
        response.body should include("Organization not found")
      }
  }

  // ==================== getOrgTelemetry tests ====================

  "getOrgTelemetry" should "return telemetry and platforms" in {
    val systemRepo = mock[SystemRepo[ConnectionIO]]
    val telemetry  = List(OrgTelemetryRow("yipada-js", "1.0.0", "browser", 100, now, now))
    val platforms  = List(OrgPlatformRow("Linux", "x86_64", 5))

    (systemRepo.getOrganizationById).expects(1).returning(connPure(Some((1, "Test Org")))).once()
    (systemRepo.getOrgTelemetry).expects(1).returning(connPure(telemetry)).once()
    (systemRepo.getOrgPlatforms).expects(1).returning(connPure(platforms)).once()

    val endpoints = createEndpoints(systemRepo, mockAdminRepo(true))
    val backend   = TapirStubInterpreter(SttpBackendStub(implicitly[MonadError[IO]]))
      .whenServerEndpointRunLogic(endpoints.getOrgTelemetry)
      .backend()

    authenticatedRequest
      .get(uri"http://test/api/v1/system/organizations/1/telemetry")
      .send(backend)
      .asserting { response =>
        response.code.code shouldBe 200
        val result = decode[OrgTelemetryResponse](response.body)
        result.isRight shouldBe true
        val data = result.toOption.get
        data.organizationName shouldBe "Test Org"
        data.sdks should have size 1
        data.platforms should have size 1
        data.totalRequestCount shouldBe 100
      }
  }

  it should "return 404 when org not found" in {
    val systemRepo = mock[SystemRepo[ConnectionIO]]
    (systemRepo.getOrganizationById).expects(999).returning(connPure(None)).once()
    (systemRepo.getOrgTelemetry).expects(999).returning(connPure(List.empty)).once()
    (systemRepo.getOrgPlatforms).expects(999).returning(connPure(List.empty)).once()

    val endpoints = createEndpoints(systemRepo, mockAdminRepo(true))
    val backend   = TapirStubInterpreter(SttpBackendStub(implicitly[MonadError[IO]]))
      .whenServerEndpointRunLogic(endpoints.getOrgTelemetry)
      .backend()

    authenticatedRequest
      .get(uri"http://test/api/v1/system/organizations/999/telemetry")
      .send(backend)
      .asserting { response =>
        response.code.code shouldBe 400
        response.body should include("Organization not found")
      }
  }

  // ==================== getDashboard tests ====================

  "getDashboard" should "return full dashboard" in {
    val systemRepo   = mock[SystemRepo[ConnectionIO]]
    val usageTrends  = UsageTrends(100, 500, 2000, 1000)
    val daily        = List(DailyRequestRow("2025-01-01", 100))
    val growth       = GrowthMetrics(5, 3, 10, 8, 20, 15)
    val topOrgs      = List(OrgRequestRow(1, "Top Org", 500))
    val topProjects  = List(ProjectRequestRow(1, "Top Project", "Top Org", 300))
    val sdkInsightsV = SdkInsights(List(SdkDistributionRow("yipada-js", 100, 50.0)), 3)

    (() => systemRepo.getStats).expects().returning(connPure(testStats)).once()
    (() => systemRepo.getUsageTrends).expects().returning(connPure(usageTrends)).once()
    (systemRepo.getDailyRequests).expects(7).returning(connPure(daily)).once()
    (() => systemRepo.getGrowthMetrics).expects().returning(connPure(growth)).once()
    (systemRepo.getTopOrganizations).expects(5).returning(connPure(topOrgs)).once()
    (systemRepo.getTopProjects).expects(5).returning(connPure(topProjects)).once()
    (() => systemRepo.getSdkInsights).expects().returning(connPure(sdkInsightsV)).once()

    val endpoints = createEndpoints(systemRepo, mockAdminRepo(true))
    val backend   = TapirStubInterpreter(SttpBackendStub(implicitly[MonadError[IO]]))
      .whenServerEndpointRunLogic(endpoints.getDashboard)
      .backend()

    authenticatedRequest
      .get(uri"http://test/api/v1/system/dashboard")
      .send(backend)
      .asserting { response =>
        response.code.code shouldBe 200
        val result = decode[SystemDashboardResponse](response.body)
        result.isRight shouldBe true
        val dashboard = result.toOption.get
        dashboard.stats.totalOrganizations shouldBe 10
        // (500 - 1000) / 1000 * 100 = -50.0
        dashboard.usage.weekOverWeekChangePercent shouldBe Some(-50.0)
        dashboard.growth.newOrgsThisMonth shouldBe 5
        dashboard.topLists.topOrgsByRequests should have size 1
        dashboard.sdkInsights.uniqueSdkVersionCount shouldBe 3
      }
  }

  // ==================== deletionPreview tests ====================

  "deletionPreview" should "return preview from service for system admin" in {
    val systemRepo = mock[SystemRepo[ConnectionIO]]
    val userRepo   = mock[UserRepo[ConnectionIO]]
    (userRepo.getById).expects(userId(2)).returning(connPure(Some(targetUser))).once()

    val customPreview = DeletionPreviewResponse(
      organizationsToDelete = List(OrgSummary(orgId(7), "Acme")),
      organizationsRequiringNewAdmin = Nil,
      groupMemberships = 3,
      canDelete = false,
    )
    val service = new UserDeletionService[IO] {
      override def previewDeletion(targetUserId: UserId): IO[DeletionPreviewResponse] =
        IO.pure(customPreview)
      override def deleteUser(
          actorUserId: UserId,
          targetUserId: UserId,
          beforeJson: String,
      ): IO[Either[String, Unit]] = IO.pure(Right(()))
    }

    val endpoints = createEndpoints(
      systemRepo,
      mockAdminRepo(true),
      userRepo = userRepo,
      userDeletionService = service,
    )
    val backend = TapirStubInterpreter(SttpBackendStub(implicitly[MonadError[IO]]))
      .whenServerEndpointRunLogic(endpoints.deletionPreview)
      .backend()

    authenticatedRequest
      .get(uri"http://test/api/v1/system/users/2/deletion-preview")
      .send(backend)
      .asserting { response =>
        response.code.code shouldBe 200
        response.body should include("Acme")
        response.body should include("\"canDelete\":false")
      }
  }

  it should "return 400 when target user not found" in {
    val systemRepo = mock[SystemRepo[ConnectionIO]]
    val userRepo   = mock[UserRepo[ConnectionIO]]
    (userRepo.getById).expects(userId(99)).returning(connPure(None)).once()

    val endpoints = createEndpoints(systemRepo, mockAdminRepo(true), userRepo = userRepo)
    val backend   = TapirStubInterpreter(SttpBackendStub(implicitly[MonadError[IO]]))
      .whenServerEndpointRunLogic(endpoints.deletionPreview)
      .backend()

    authenticatedRequest
      .get(uri"http://test/api/v1/system/users/99/deletion-preview")
      .send(backend)
      .asserting { response =>
        response.code.code shouldBe 400
        response.body should include("User not found")
      }
  }

  it should "deny non-system-admin callers" in {
    val systemRepo = mock[SystemRepo[ConnectionIO]]
    val endpoints  = createEndpoints(systemRepo, mockAdminRepo(false))
    val backend    = TapirStubInterpreter(SttpBackendStub(implicitly[MonadError[IO]]))
      .whenServerEndpointRunLogic(endpoints.deletionPreview)
      .backend()

    authenticatedRequest
      .get(uri"http://test/api/v1/system/users/2/deletion-preview")
      .send(backend)
      .asserting { response =>
        response.code.code shouldBe 400
        response.body should include("System admin access required")
      }
  }

  // ==================== deleteUser tests ====================

  private val targetUser = yipada.admin.model.User(
    id = userId(2),
    data = yipada.admin.model.UserData(
      externalId = None,
      authMethod = yipada.admin.model.AuthMethod.Password,
      details = yipada.admin.model.UserDetails(
        email = Email.fromStringUnsafe("target@example.com"),
        firstName = "Target",
        lastName = "User",
      ),
    ),
  )

  "deleteUser" should "delete target user when caller is system admin" in {
    val systemRepo = mock[SystemRepo[ConnectionIO]]
    val userRepo   = mock[UserRepo[ConnectionIO]]
    (userRepo.getById).expects(userId(2)).returning(connPure(Some(targetUser))).once()

    val recordedCalls = scala.collection.mutable.ListBuffer[(UserId, UserId)]()
    val recorder      = new UserDeletionService[IO] {
      override def previewDeletion(targetUserId: UserId): IO[DeletionPreviewResponse] =
        IO.pure(emptyPreview)
      override def deleteUser(
          actorUserId: UserId,
          targetUserId: UserId,
          beforeJson: String,
      ): IO[Either[String, Unit]] =
        IO.delay(recordedCalls += ((actorUserId, targetUserId))).as(Right(()))
    }

    val endpoints = createEndpoints(
      systemRepo,
      mockAdminRepo(true),
      userRepo = userRepo,
      userDeletionService = recorder,
    )
    val backend = TapirStubInterpreter(SttpBackendStub(implicitly[MonadError[IO]]))
      .whenServerEndpointRunLogic(endpoints.deleteUser)
      .backend()

    authenticatedRequest
      .delete(uri"http://test/api/v1/system/users/2")
      .send(backend)
      .asserting { response =>
        response.code.code shouldBe 200
        recordedCalls.toList shouldBe List((userId(1), userId(2)))
      }
  }

  it should "reject self-deletion via admin endpoint" in {
    val systemRepo = mock[SystemRepo[ConnectionIO]]
    val endpoints  = createEndpoints(systemRepo, mockAdminRepo(true))
    val backend    = TapirStubInterpreter(SttpBackendStub(implicitly[MonadError[IO]]))
      .whenServerEndpointRunLogic(endpoints.deleteUser)
      .backend()

    authenticatedRequest
      .delete(uri"http://test/api/v1/system/users/1")
      .send(backend)
      .asserting { response =>
        response.code.code shouldBe 400
        response.body should include("/auth/me")
      }
  }

  it should "return 400 when target user not found" in {
    val systemRepo = mock[SystemRepo[ConnectionIO]]
    val userRepo   = mock[UserRepo[ConnectionIO]]
    (userRepo.getById).expects(userId(99)).returning(connPure(None)).once()

    val endpoints = createEndpoints(systemRepo, mockAdminRepo(true), userRepo = userRepo)
    val backend   = TapirStubInterpreter(SttpBackendStub(implicitly[MonadError[IO]]))
      .whenServerEndpointRunLogic(endpoints.deleteUser)
      .backend()

    authenticatedRequest
      .delete(uri"http://test/api/v1/system/users/99")
      .send(backend)
      .asserting { response =>
        response.code.code shouldBe 400
        response.body should include("User not found")
      }
  }

  it should "deny non-system-admin callers" in {
    val systemRepo = mock[SystemRepo[ConnectionIO]]
    val endpoints  = createEndpoints(systemRepo, mockAdminRepo(false))
    val backend    = TapirStubInterpreter(SttpBackendStub(implicitly[MonadError[IO]]))
      .whenServerEndpointRunLogic(endpoints.deleteUser)
      .backend()

    authenticatedRequest
      .delete(uri"http://test/api/v1/system/users/2")
      .send(backend)
      .asserting { response =>
        response.code.code shouldBe 400
        response.body should include("System admin access required")
      }
  }

  it should "surface service errors (e.g., last admin block)" in {
    val systemRepo = mock[SystemRepo[ConnectionIO]]
    val userRepo   = mock[UserRepo[ConnectionIO]]
    (userRepo.getById).expects(userId(2)).returning(connPure(Some(targetUser))).once()

    val blocking = new UserDeletionService[IO] {
      override def previewDeletion(targetUserId: UserId): IO[DeletionPreviewResponse] =
        IO.pure(emptyPreview)
      override def deleteUser(
          actorUserId: UserId,
          targetUserId: UserId,
          beforeJson: String,
      ): IO[Either[String, Unit]] =
        IO.pure(Left("User is the last admin of: Acme. Promote another admin before deletion."))
    }

    val endpoints = createEndpoints(
      systemRepo,
      mockAdminRepo(true),
      userRepo = userRepo,
      userDeletionService = blocking,
    )
    val backend = TapirStubInterpreter(SttpBackendStub(implicitly[MonadError[IO]]))
      .whenServerEndpointRunLogic(endpoints.deleteUser)
      .backend()

    authenticatedRequest
      .delete(uri"http://test/api/v1/system/users/2")
      .send(backend)
      .asserting { response =>
        response.code.code shouldBe 400
        response.body should include("last admin")
      }
  }

  // ==================== createPasswordResetLink tests ====================

  private def requestResetLink(endpoints: SystemServerEndpoints[IO]) = {
    val backend = TapirStubInterpreter(SttpBackendStub(implicitly[MonadError[IO]]))
      .whenServerEndpointRunLogic(endpoints.createPasswordResetLink)
      .backend()
    authenticatedRequest.post(uri"http://test/api/v1/system/users/2/password-reset-link").send(backend)
  }

  "createPasswordResetLink" should "return a link for a password user" in {
    val userRepo  = mock[UserRepo[ConnectionIO]]
    val resetRepo = mock[PasswordResetRepo[ConnectionIO]]
    (userRepo.getById).expects(userId(2)).returning(connPure(Some(targetUser))).once()
    (resetRepo.create)
      .expects(userId(2), userId(1), *)
      .returning(connPure(Right((PasswordResetTokenId.applyUnsafe(1), "reset-token"))))
      .once()

    requestResetLink(
      createEndpoints(
        mock[SystemRepo[ConnectionIO]],
        mockAdminRepo(true),
        userRepo = userRepo,
        passwordResetRepo = resetRepo,
      )
    ).asserting { response =>
      decode[PasswordResetLinkResponse](response.body).map(_.resetUrl) shouldBe
        Right("https://yipada.test/reset-password/reset-token")
    }
  }

  it should "reject users who sign in with SSO" in {
    val userRepo = mock[UserRepo[ConnectionIO]]
    val ssoUser  = targetUser.copy(data = targetUser.data.copy(authMethod = yipada.admin.model.AuthMethod.Oidc))
    (userRepo.getById).expects(userId(2)).returning(connPure(Some(ssoUser))).once()

    requestResetLink(
      createEndpoints(mock[SystemRepo[ConnectionIO]], mockAdminRepo(true), userRepo = userRepo)
    ).asserting { response =>
      response.code.code shouldBe 400
      response.body should include("SSO")
    }
  }

  it should "deny non-system-admin callers" in
    requestResetLink(createEndpoints(mock[SystemRepo[ConnectionIO]], mockAdminRepo(false))).asserting { response =>
      response.code.code shouldBe 400
      response.body should include("System admin access required")
    }
}
