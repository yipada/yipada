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
import yipada.admin.db.{DailyRequestRow, OrgStats, SystemRepo, UsageTrends}
import yipada.admin.http.endpoints.BaseEndpoints.ErrorResponse
import yipada.admin.http.endpoints.OrgAnalyticsEndpoints.OrgAnalyticsDashboardResponse
import yipada.test.TestSupport

class OrgAnalyticsServerEndpointsTest
    extends AsyncFlatSpec
    with AsyncIOSpec
    with Matchers
    with AsyncMockFactory
    with TestSupport
    with DbSupport
    with ServerEndpointTestSupport {

  private val testStats       = OrgStats(totalProjects = 5, totalFlags = 20, totalEnvironments = 15)
  private val testUsageTrends = UsageTrends(
    requestsToday = 100,
    requestsThisWeek = 500,
    requestsThisMonth = 2000,
    requestsLastMonth = 1000,
  )
  private val testDaily = List(DailyRequestRow("2025-01-01", 100))

  private def createEndpoints(
      systemRepo: SystemRepo[ConnectionIO],
      permissions: PermissionChecks[IO] = allowAllPermissions,
      security: String => IO[Either[ErrorResponse, _root_.yipada.admin.auth.AuthenticatedUser]] = authenticatedAs(
        testUser
      ),
  ): OrgAnalyticsServerEndpoints[IO] =
    OrgAnalyticsServerEndpoints(systemRepo, permissions, security, testTransact)

  // ==================== getOrgAnalytics tests ====================

  "getOrgAnalytics" should "return full analytics dashboard" in {
    val repo = mock[SystemRepo[ConnectionIO]]
    (repo.getOrgStats).expects(1).returning(connPure(testStats)).once()
    (repo.getActiveConnectionCountByOrg).expects(1).returning(connPure(3)).once()
    (repo.getOrgUsageTrends).expects(1).returning(connPure(testUsageTrends)).once()
    (repo.getOrgDailyRequests).expects(1, 7).returning(connPure(testDaily)).once()

    val endpoints = createEndpoints(repo)
    val backend   = TapirStubInterpreter(SttpBackendStub(implicitly[MonadError[IO]]))
      .whenServerEndpointRunLogic(endpoints.getOrgAnalytics)
      .backend()

    authenticatedRequest
      .get(uri"http://test/api/v1/orgs/1/analytics")
      .send(backend)
      .asserting { response =>
        response.code.code shouldBe 200
        val result = decode[OrgAnalyticsDashboardResponse](response.body)
        result.isRight shouldBe true
        val dashboard = result.toOption.get
        dashboard.stats.totalProjects shouldBe 5
        dashboard.stats.totalFlags shouldBe 20
        dashboard.stats.activeConnections shouldBe 3
        dashboard.usage.requestsThisWeek shouldBe 500
      }
  }

  it should "calculate weekOverWeek change when previous requests > 0" in {
    val repo = mock[SystemRepo[ConnectionIO]]
    (repo.getOrgStats).expects(1).returning(connPure(testStats)).once()
    (repo.getActiveConnectionCountByOrg).expects(1).returning(connPure(0)).once()
    (repo.getOrgUsageTrends).expects(1).returning(connPure(testUsageTrends)).once()
    (repo.getOrgDailyRequests).expects(1, 7).returning(connPure(List.empty)).once()

    val endpoints = createEndpoints(repo)
    val backend   = TapirStubInterpreter(SttpBackendStub(implicitly[MonadError[IO]]))
      .whenServerEndpointRunLogic(endpoints.getOrgAnalytics)
      .backend()

    authenticatedRequest
      .get(uri"http://test/api/v1/orgs/1/analytics")
      .send(backend)
      .asserting { response =>
        response.code.code shouldBe 200
        val result    = decode[OrgAnalyticsDashboardResponse](response.body)
        val dashboard = result.toOption.get
        // (500 - 1000) / 1000 * 100 = -50.0
        dashboard.usage.weekOverWeekChangePercent shouldBe Some(-50.0)
      }
  }

  it should "return None for weekOverWeek when previous requests is 0" in {
    val zeroLastMonth = UsageTrends(
      requestsToday = 100,
      requestsThisWeek = 500,
      requestsThisMonth = 2000,
      requestsLastMonth = 0,
    )
    val repo = mock[SystemRepo[ConnectionIO]]
    (repo.getOrgStats).expects(1).returning(connPure(testStats)).once()
    (repo.getActiveConnectionCountByOrg).expects(1).returning(connPure(0)).once()
    (repo.getOrgUsageTrends).expects(1).returning(connPure(zeroLastMonth)).once()
    (repo.getOrgDailyRequests).expects(1, 7).returning(connPure(List.empty)).once()

    val endpoints = createEndpoints(repo)
    val backend   = TapirStubInterpreter(SttpBackendStub(implicitly[MonadError[IO]]))
      .whenServerEndpointRunLogic(endpoints.getOrgAnalytics)
      .backend()

    authenticatedRequest
      .get(uri"http://test/api/v1/orgs/1/analytics")
      .send(backend)
      .asserting { response =>
        response.code.code shouldBe 200
        val result    = decode[OrgAnalyticsDashboardResponse](response.body)
        val dashboard = result.toOption.get
        dashboard.usage.weekOverWeekChangePercent shouldBe None
      }
  }

  it should "return 403 when permission denied" in {
    val repo = mock[SystemRepo[ConnectionIO]]

    val endpoints = createEndpoints(repo, permissions = denyAllPermissions)
    val backend   = TapirStubInterpreter(SttpBackendStub(implicitly[MonadError[IO]]))
      .whenServerEndpointRunLogic(endpoints.getOrgAnalytics)
      .backend()

    authenticatedRequest
      .get(uri"http://test/api/v1/orgs/1/analytics")
      .send(backend)
      .asserting { response =>
        response.code.code shouldBe 400
        response.body should include("Forbidden")
      }
  }

  // ==================== Permission verification tests ====================

  "getOrgAnalytics" should "check Org.AnalyticsRead permission" in {
    val mockPerms = MockPermissionChecks.allowing(Action.Org.AnalyticsRead)
    val repo      = mock[SystemRepo[ConnectionIO]]
    (repo.getOrgStats).expects(1).returning(connPure(testStats)).once()
    (repo.getActiveConnectionCountByOrg).expects(1).returning(connPure(0)).once()
    (repo.getOrgUsageTrends).expects(1).returning(connPure(testUsageTrends)).once()
    (repo.getOrgDailyRequests).expects(1, 7).returning(connPure(List.empty)).once()

    val endpoints = createEndpoints(repo, permissions = mockPerms)
    val backend   = TapirStubInterpreter(SttpBackendStub(implicitly[MonadError[IO]]))
      .whenServerEndpointRunLogic(endpoints.getOrgAnalytics)
      .backend()

    authenticatedRequest
      .get(uri"http://test/api/v1/orgs/1/analytics")
      .send(backend)
      .asserting { response =>
        response.code.code shouldBe 200
        mockPerms.verifyChecked(Action.Org.AnalyticsRead)
      }
  }
}
