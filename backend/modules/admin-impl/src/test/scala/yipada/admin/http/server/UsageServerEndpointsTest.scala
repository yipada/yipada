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
import yipada.admin.auth.Action
import yipada.admin.db.{EnvironmentRepo, MonthlyUsageRecord, SseConnectionRecord, UsageMetricsRepo}
import yipada.admin.http.endpoints.BaseEndpoints.ErrorResponse
import yipada.admin.http.endpoints.UsageEndpoints.*
import yipada.admin.model.{Environment, EnvironmentData}
import yipada.test.TestSupport

import java.time.Instant

class UsageServerEndpointsTest
    extends AsyncFlatSpec
    with AsyncIOSpec
    with Matchers
    with AsyncMockFactory
    with TestSupport
    with DbSupport
    with ServerEndpointTestSupport {

  private val now              = Instant.parse("2025-01-01T00:00:00Z")
  private val testMonthlyUsage = MonthlyUsageRecord(
    orgId = 1,
    yearMonth = "2025-01",
    totalRequests = 1000,
    totalCompletedSseSessions = 50,
    totalSseConnectionHours = BigDecimal(24.5),
    totalSseEvents = 5000,
  )
  private val testConnection = SseConnectionRecord(
    id = 1,
    environmentId = 1,
    apiKeyPrefix = "test-prefix",
    sdkName = Some("yipada-js"),
    sdkVersion = Some("1.0.0"),
    connectedAt = now,
    ipAddress = Some("127.0.0.1"),
  )
  private val testEnvironment = Environment(envId(1), EnvironmentData("Production", Some("Prod env"), "#00ff00", 0))

  private def createEndpoints(
      usageMetricsRepo: UsageMetricsRepo[ConnectionIO],
      environmentRepo: EnvironmentRepo[ConnectionIO] = mock[EnvironmentRepo[ConnectionIO]],
      permissions: PermissionChecks[IO] = allowAllPermissions,
      security: String => IO[Either[ErrorResponse, _root_.yipada.admin.auth.AuthenticatedUser]] = authenticatedAs(
        testUser
      ),
  ): UsageServerEndpoints[IO] =
    UsageServerEndpoints(usageMetricsRepo, environmentRepo, permissions, security, testTransact)

  // ==================== getOrganizationUsage tests ====================

  "getOrganizationUsage" should "return monthly usage and active connections" in {
    val usageRepo = mock[UsageMetricsRepo[ConnectionIO]]
    (usageRepo.getMonthlyUsage)
      .expects(testOrgId)
      .returning(connPure(Some(testMonthlyUsage)))
      .once()
    (usageRepo.getActiveSseConnectionCount)
      .expects(testOrgId)
      .returning(connPure(5))
      .once()

    val endpoints = createEndpoints(usageRepo)
    val backend   = TapirStubInterpreter(SttpBackendStub(implicitly[MonadError[IO]]))
      .whenServerEndpointRunLogic(endpoints.getOrganizationUsage)
      .backend()

    authenticatedRequest
      .get(uri"http://test/api/v1/orgs/1/usage")
      .send(backend)
      .asserting { response =>
        response.code.code shouldBe 200
        val result = decode[OrganizationUsageResponse](response.body)
        result.isRight shouldBe true
        val usage = result.toOption.get
        usage.monthlyUsage.isDefined shouldBe true
        usage.monthlyUsage.get.totalRequests shouldBe 1000
        usage.activeSseConnections shouldBe 5
      }
  }

  it should "return None when no usage data" in {
    val usageRepo = mock[UsageMetricsRepo[ConnectionIO]]
    (usageRepo.getMonthlyUsage)
      .expects(testOrgId)
      .returning(connPure(None))
      .once()
    (usageRepo.getActiveSseConnectionCount)
      .expects(testOrgId)
      .returning(connPure(0))
      .once()

    val endpoints = createEndpoints(usageRepo)
    val backend   = TapirStubInterpreter(SttpBackendStub(implicitly[MonadError[IO]]))
      .whenServerEndpointRunLogic(endpoints.getOrganizationUsage)
      .backend()

    authenticatedRequest
      .get(uri"http://test/api/v1/orgs/1/usage")
      .send(backend)
      .asserting { response =>
        response.code.code shouldBe 200
        val result = decode[OrganizationUsageResponse](response.body)
        result.isRight shouldBe true
        val usage = result.toOption.get
        usage.monthlyUsage shouldBe None
        usage.activeSseConnections shouldBe 0
      }
  }

  it should "return 403 when permission denied" in {
    val usageRepo = mock[UsageMetricsRepo[ConnectionIO]]

    val endpoints = createEndpoints(usageRepo, permissions = denyAllPermissions)
    val backend   = TapirStubInterpreter(SttpBackendStub(implicitly[MonadError[IO]]))
      .whenServerEndpointRunLogic(endpoints.getOrganizationUsage)
      .backend()

    authenticatedRequest
      .get(uri"http://test/api/v1/orgs/1/usage")
      .send(backend)
      .asserting { response =>
        response.code.code shouldBe 400
        response.body should include("Forbidden")
      }
  }

  // ==================== getProjectConnections tests ====================

  "getProjectConnections" should "return environment usage list" in {
    val usageRepo = mock[UsageMetricsRepo[ConnectionIO]]
    val envRepo   = mock[EnvironmentRepo[ConnectionIO]]

    (envRepo.listByProjectId)
      .expects(testOrgId, testProjectId)
      .returning(connPure(List(testEnvironment)))
      .once()
    (usageRepo.getActiveSseConnections)
      .expects(testEnvId)
      .returning(connPure(List(testConnection)))
      .once()

    val endpoints = createEndpoints(usageRepo, envRepo)
    val backend   = TapirStubInterpreter(SttpBackendStub(implicitly[MonadError[IO]]))
      .whenServerEndpointRunLogic(endpoints.getProjectConnections)
      .backend()

    authenticatedRequest
      .get(uri"http://test/api/v1/orgs/1/projects/1/usage/connections")
      .send(backend)
      .asserting { response =>
        response.code.code shouldBe 200
        val result = decode[List[EnvironmentUsageResponse]](response.body)
        result.isRight shouldBe true
        val envUsages = result.toOption.get
        envUsages should have size 1
        envUsages.head.environmentName shouldBe "Production"
        envUsages.head.activeSseConnections should have size 1
      }
  }

  it should "return empty list when no environments" in {
    val usageRepo = mock[UsageMetricsRepo[ConnectionIO]]
    val envRepo   = mock[EnvironmentRepo[ConnectionIO]]

    (envRepo.listByProjectId)
      .expects(testOrgId, testProjectId)
      .returning(connPure(List.empty))
      .once()

    val endpoints = createEndpoints(usageRepo, envRepo)
    val backend   = TapirStubInterpreter(SttpBackendStub(implicitly[MonadError[IO]]))
      .whenServerEndpointRunLogic(endpoints.getProjectConnections)
      .backend()

    authenticatedRequest
      .get(uri"http://test/api/v1/orgs/1/projects/1/usage/connections")
      .send(backend)
      .asserting { response =>
        response.code.code shouldBe 200
        val result = decode[List[EnvironmentUsageResponse]](response.body)
        result shouldBe Right(List.empty)
      }
  }

  // ==================== Permission verification tests ====================

  "getOrganizationUsage" should "check Org.Read permission" in {
    val mockPerms = MockPermissionChecks.allowing(Action.Org.Read)
    val usageRepo = mock[UsageMetricsRepo[ConnectionIO]]
    (usageRepo.getMonthlyUsage)
      .expects(testOrgId)
      .returning(connPure(None))
      .once()
    (usageRepo.getActiveSseConnectionCount)
      .expects(testOrgId)
      .returning(connPure(0))
      .once()

    val endpoints = createEndpoints(usageRepo, permissions = mockPerms)
    val backend   = TapirStubInterpreter(SttpBackendStub(implicitly[MonadError[IO]]))
      .whenServerEndpointRunLogic(endpoints.getOrganizationUsage)
      .backend()

    authenticatedRequest
      .get(uri"http://test/api/v1/orgs/1/usage")
      .send(backend)
      .asserting { response =>
        response.code.code shouldBe 200
        mockPerms.verifyChecked(Action.Org.Read)
      }
  }

  "getProjectConnections" should "check Project.Read permission" in {
    val mockPerms = MockPermissionChecks.allowing(Action.Project.Read)
    val usageRepo = mock[UsageMetricsRepo[ConnectionIO]]
    val envRepo   = mock[EnvironmentRepo[ConnectionIO]]

    (envRepo.listByProjectId)
      .expects(testOrgId, testProjectId)
      .returning(connPure(List.empty))
      .once()

    val endpoints = createEndpoints(usageRepo, envRepo, permissions = mockPerms)
    val backend   = TapirStubInterpreter(SttpBackendStub(implicitly[MonadError[IO]]))
      .whenServerEndpointRunLogic(endpoints.getProjectConnections)
      .backend()

    authenticatedRequest
      .get(uri"http://test/api/v1/orgs/1/projects/1/usage/connections")
      .send(backend)
      .asserting { response =>
        response.code.code shouldBe 200
        mockPerms.verifyChecked(Action.Project.Read)
      }
  }
}
