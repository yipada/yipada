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
import yipada.admin.db.{SdkTelemetryRecord, SdkTelemetryRepo}
import yipada.admin.http.endpoints.BaseEndpoints.ErrorResponse
import yipada.admin.http.endpoints.TelemetryEndpoints.ProjectTelemetry
import yipada.test.TestSupport

import java.time.Instant

class TelemetryServerEndpointsTest
    extends AsyncFlatSpec
    with AsyncIOSpec
    with Matchers
    with AsyncMockFactory
    with TestSupport
    with DbSupport
    with ServerEndpointTestSupport {

  private val now           = Instant.parse("2025-01-01T00:00:00Z")
  private val testTelemetry = SdkTelemetryRecord(
    sdkName = "yipada-js",
    sdkVersion = "1.0.0",
    clientType = "browser",
    runtimeVersion = Some("Chrome 120"),
    os = Some("Linux"),
    arch = Some("x86_64"),
    features = None,
    firstSeenAt = now,
    lastSeenAt = now,
    requestCount = 100,
  )
  private val testSummaryMap = Map("yipada-js" -> 100L)

  private def createEndpoints(
      repo: SdkTelemetryRepo[ConnectionIO],
      permissions: PermissionChecks[IO] = allowAllPermissions,
      security: String => IO[Either[ErrorResponse, _root_.yipada.admin.auth.AuthenticatedUser]] = authenticatedAs(
        testUser
      ),
  ): TelemetryServerEndpoints[IO] =
    TelemetryServerEndpoints(repo, permissions, security, testTransact)

  // ==================== getProjectTelemetry tests ====================

  "getProjectTelemetry" should "return telemetry records and summary" in {
    val repo = mock[SdkTelemetryRepo[ConnectionIO]]
    (repo.getByProject)
      .expects(testProjectId)
      .returning(connPure(List(testTelemetry)))
      .once()
    (repo.getSummaryByProject)
      .expects(testProjectId)
      .returning(connPure(testSummaryMap))
      .once()

    val endpoints = createEndpoints(repo)
    val backend   = TapirStubInterpreter(SttpBackendStub(implicitly[MonadError[IO]]))
      .whenServerEndpointRunLogic(endpoints.getProjectTelemetry)
      .backend()

    authenticatedRequest
      .get(uri"http://test/api/v1/orgs/1/projects/1/telemetry")
      .send(backend)
      .asserting { response =>
        response.code.code shouldBe 200
        val result = decode[ProjectTelemetry](response.body)
        result.isRight shouldBe true
        val telemetry = result.toOption.get
        telemetry.records should have size 1
        telemetry.records.head.sdkName shouldBe "yipada-js"
        telemetry.summary should have size 1
        telemetry.summary.head.sdkName shouldBe "yipada-js"
        telemetry.summary.head.totalRequests shouldBe 100
      }
  }

  it should "return empty records" in {
    val repo = mock[SdkTelemetryRepo[ConnectionIO]]
    (repo.getByProject)
      .expects(testProjectId)
      .returning(connPure(List.empty))
      .once()
    (repo.getSummaryByProject)
      .expects(testProjectId)
      .returning(connPure(Map.empty[String, Long]))
      .once()

    val endpoints = createEndpoints(repo)
    val backend   = TapirStubInterpreter(SttpBackendStub(implicitly[MonadError[IO]]))
      .whenServerEndpointRunLogic(endpoints.getProjectTelemetry)
      .backend()

    authenticatedRequest
      .get(uri"http://test/api/v1/orgs/1/projects/1/telemetry")
      .send(backend)
      .asserting { response =>
        response.code.code shouldBe 200
        val result = decode[ProjectTelemetry](response.body)
        result.isRight shouldBe true
        result.toOption.get.records shouldBe empty
        result.toOption.get.summary shouldBe empty
      }
  }

  it should "return 403 when permission denied" in {
    val repo = mock[SdkTelemetryRepo[ConnectionIO]]

    val endpoints = createEndpoints(repo, permissions = denyAllPermissions)
    val backend   = TapirStubInterpreter(SttpBackendStub(implicitly[MonadError[IO]]))
      .whenServerEndpointRunLogic(endpoints.getProjectTelemetry)
      .backend()

    authenticatedRequest
      .get(uri"http://test/api/v1/orgs/1/projects/1/telemetry")
      .send(backend)
      .asserting { response =>
        response.code.code shouldBe 400
        response.body should include("Forbidden")
      }
  }

  // ==================== Permission verification tests ====================

  "getProjectTelemetry" should "check Project.Read permission" in {
    val mockPerms = MockPermissionChecks.allowing(Action.Project.Read)
    val repo      = mock[SdkTelemetryRepo[ConnectionIO]]
    (repo.getByProject)
      .expects(testProjectId)
      .returning(connPure(List.empty))
      .once()
    (repo.getSummaryByProject)
      .expects(testProjectId)
      .returning(connPure(Map.empty[String, Long]))
      .once()

    val endpoints = createEndpoints(repo, permissions = mockPerms)
    val backend   = TapirStubInterpreter(SttpBackendStub(implicitly[MonadError[IO]]))
      .whenServerEndpointRunLogic(endpoints.getProjectTelemetry)
      .backend()

    authenticatedRequest
      .get(uri"http://test/api/v1/orgs/1/projects/1/telemetry")
      .send(backend)
      .asserting { response =>
        response.code.code shouldBe 200
        mockPerms.verifyChecked(Action.Project.Read)
      }
  }
}
