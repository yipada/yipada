package yipada.admin.http.server

import cats.effect.IO
import cats.effect.testing.scalatest.AsyncIOSpec
import io.circe.parser.decode
import org.scalamock.matchers.ArgCapture.CaptureOne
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
import yipada.admin.db.{AuditLogRepo, EventOutboxRepo, FlagRulesRepo, FlagRulesVersionRepo, OutboxEventWrite}
import yipada.admin.events.EventTypes
import yipada.admin.http.endpoints.BaseEndpoints.ErrorResponse
import yipada.admin.http.endpoints.FlagVersionEndpoints.PaginatedVersionsResponse
import yipada.admin.model.FlagRulesVersion
import yipada.core.model.*
import yipada.test.TestSupport

import java.time.Instant

class FlagVersionServerEndpointsTest
    extends AsyncFlatSpec
    with AsyncIOSpec
    with Matchers
    with AsyncMockFactory
    with TestSupport
    with DbSupport
    with ServerEndpointTestSupport {

  private val testFlagId  = featureFlagId(1)
  private val now         = Instant.parse("2025-01-01T00:00:00Z")
  private val testRules   = FlagRules(enabled = true, defaultValue = "true", matchRules = Seq.empty, variants = None)
  private val testVersion = FlagRulesVersion(version = 1, snapshot = testRules, user = None, createdAt = now)

  private def createEndpoints(
      versionRepo: FlagRulesVersionRepo[ConnectionIO],
      rulesRepo: FlagRulesRepo[ConnectionIO] = mock[FlagRulesRepo[ConnectionIO]],
      auditRepo: AuditLogRepo[ConnectionIO] = mock[AuditLogRepo[ConnectionIO]],
      outboxRepo: EventOutboxRepo[ConnectionIO] = mock[EventOutboxRepo[ConnectionIO]],
      permissions: PermissionChecks[IO] = allowAllPermissions,
      security: String => IO[Either[ErrorResponse, _root_.yipada.admin.auth.AuthenticatedUser]] = authenticatedAs(
        testUser
      ),
  ): FlagVersionServerEndpoints[IO] =
    FlagVersionServerEndpoints(
      versionRepo,
      rulesRepo,
      auditRepo,
      outboxRepo,
      permissions,
      security,
      testTransact,
    )

  // ==================== listVersions tests ====================

  "listVersions" should "return paginated versions" in {
    val versionRepo = mock[FlagRulesVersionRepo[ConnectionIO]]
    (versionRepo.list)
      .expects(testOrgId, testProjectId, testEnvId, testFlagId, 20, 0)
      .returning(connPure((List(testVersion), 1)))
      .once()

    val endpoints = createEndpoints(versionRepo)
    val backend   = TapirStubInterpreter(SttpBackendStub(implicitly[MonadError[IO]]))
      .whenServerEndpointRunLogic(endpoints.listVersions)
      .backend()

    authenticatedRequest
      .get(uri"http://test/api/v1/orgs/1/projects/1/flags/1/environments/1/rules/versions")
      .send(backend)
      .asserting { response =>
        response.code.code shouldBe 200
        val result = decode[PaginatedVersionsResponse](response.body)
        result.isRight shouldBe true
        val page = result.toOption.get
        page.items should have size 1
        page.total shouldBe 1
        page.items.head.version shouldBe 1
      }
  }

  it should "return empty list" in {
    val versionRepo = mock[FlagRulesVersionRepo[ConnectionIO]]
    (versionRepo.list)
      .expects(testOrgId, testProjectId, testEnvId, testFlagId, 20, 0)
      .returning(connPure((List.empty, 0)))
      .once()

    val endpoints = createEndpoints(versionRepo)
    val backend   = TapirStubInterpreter(SttpBackendStub(implicitly[MonadError[IO]]))
      .whenServerEndpointRunLogic(endpoints.listVersions)
      .backend()

    authenticatedRequest
      .get(uri"http://test/api/v1/orgs/1/projects/1/flags/1/environments/1/rules/versions")
      .send(backend)
      .asserting { response =>
        response.code.code shouldBe 200
        val result = decode[PaginatedVersionsResponse](response.body)
        result.isRight shouldBe true
        result.toOption.get.items shouldBe empty
        result.toOption.get.total shouldBe 0
      }
  }

  it should "use default limit of 20" in {
    val versionRepo = mock[FlagRulesVersionRepo[ConnectionIO]]
    // Default limit=20, offset=0
    (versionRepo.list)
      .expects(testOrgId, testProjectId, testEnvId, testFlagId, 20, 0)
      .returning(connPure((List.empty, 0)))
      .once()

    val endpoints = createEndpoints(versionRepo)
    val backend   = TapirStubInterpreter(SttpBackendStub(implicitly[MonadError[IO]]))
      .whenServerEndpointRunLogic(endpoints.listVersions)
      .backend()

    authenticatedRequest
      .get(uri"http://test/api/v1/orgs/1/projects/1/flags/1/environments/1/rules/versions")
      .send(backend)
      .asserting { response =>
        response.code.code shouldBe 200
      }
  }

  // ==================== Plan gate tests ====================

  // ==================== rollbackToVersion tests ====================

  "rollbackToVersion" should "rollback successfully" in {
    val versionRepo   = mock[FlagRulesVersionRepo[ConnectionIO]]
    val rulesRepo     = mock[FlagRulesRepo[ConnectionIO]]
    val auditRepo     = mock[AuditLogRepo[ConnectionIO]]
    val outboxRepo    = mock[EventOutboxRepo[ConnectionIO]]
    val capturedEvent = CaptureOne[OutboxEventWrite]()

    (versionRepo.get)
      .expects(testOrgId, testProjectId, testEnvId, testFlagId, 1)
      .returning(connPure(Some(testVersion)))
      .once()
    (rulesRepo.getById)
      .expects(testOrgId, testProjectId, testEnvId, testFlagId)
      .returning(connPure(Some(testRules)))
      .once()
    (rulesRepo.upsert)
      .expects(testOrgId, testProjectId, testEnvId, testFlagId, testRules)
      .returning(connPure(Right(1)))
      .once()
    (auditRepo.insert)
      .expects(*, *, *, *, *, *, *, *)
      .returning(connPure(auditEntryId(1)))
      .once()
    (versionRepo.insert)
      .expects(testFlagId, testEnvId, testRules, userId(1))
      .returning(connPure(2))
      .once()
    (outboxRepo.enqueue)
      .expects(capture(capturedEvent))
      .returning(connPure(1L))
      .once()

    val endpoints = createEndpoints(versionRepo, rulesRepo, auditRepo, outboxRepo)
    val backend   = TapirStubInterpreter(SttpBackendStub(implicitly[MonadError[IO]]))
      .whenServerEndpointRunLogic(endpoints.rollbackToVersion)
      .backend()

    authenticatedRequest
      .post(uri"http://test/api/v1/orgs/1/projects/1/flags/1/environments/1/rules/versions/1/rollback")
      .send(backend)
      .asserting { response =>
        response.code.code shouldBe 204
        capturedEvent.value.eventType shouldBe EventTypes.FlagRulesUpdated
      }
  }

  it should "return error and record nothing when the version uses an unknown segment" in {
    val versionRepo = mock[FlagRulesVersionRepo[ConnectionIO]]
    val rulesRepo   = mock[FlagRulesRepo[ConnectionIO]]

    (versionRepo.get)
      .expects(testOrgId, testProjectId, testEnvId, testFlagId, 1)
      .returning(connPure(Some(testVersion)))
      .once()
    (rulesRepo.getById)
      .expects(testOrgId, testProjectId, testEnvId, testFlagId)
      .returning(connPure(Some(testRules)))
      .once()
    (rulesRepo.upsert)
      .expects(testOrgId, testProjectId, testEnvId, testFlagId, testRules)
      .returning(connPure(Left("Segment not found")))
      .once()

    // The audit log and outbox mocks fail the test if they are called
    val endpoints =
      createEndpoints(versionRepo, rulesRepo, mock[AuditLogRepo[ConnectionIO]], mock[EventOutboxRepo[ConnectionIO]])
    val backend = TapirStubInterpreter(SttpBackendStub(implicitly[MonadError[IO]]))
      .whenServerEndpointRunLogic(endpoints.rollbackToVersion)
      .backend()

    authenticatedRequest
      .post(uri"http://test/api/v1/orgs/1/projects/1/flags/1/environments/1/rules/versions/1/rollback")
      .send(backend)
      .asserting { response =>
        response.code.code shouldBe 400
        response.body should include("Segment not found")
      }
  }

  it should "return error when version not found" in {
    val versionRepo = mock[FlagRulesVersionRepo[ConnectionIO]]

    (versionRepo.get)
      .expects(testOrgId, testProjectId, testEnvId, testFlagId, 99)
      .returning(connPure(None))
      .once()

    val endpoints = createEndpoints(versionRepo)
    val backend   = TapirStubInterpreter(SttpBackendStub(implicitly[MonadError[IO]]))
      .whenServerEndpointRunLogic(endpoints.rollbackToVersion)
      .backend()

    authenticatedRequest
      .post(uri"http://test/api/v1/orgs/1/projects/1/flags/1/environments/1/rules/versions/99/rollback")
      .send(backend)
      .asserting { response =>
        response.code.code shouldBe 400
        response.body should include("not found")
      }
  }

  // ==================== Permission verification tests ====================

  "listVersions" should "check Project.Read permission" in {
    val mockPerms   = MockPermissionChecks.allowing(Action.Project.Read)
    val versionRepo = mock[FlagRulesVersionRepo[ConnectionIO]]
    (versionRepo.list)
      .expects(testOrgId, testProjectId, testEnvId, testFlagId, 20, 0)
      .returning(connPure((List.empty, 0)))
      .once()

    val endpoints = createEndpoints(versionRepo, permissions = mockPerms)
    val backend   = TapirStubInterpreter(SttpBackendStub(implicitly[MonadError[IO]]))
      .whenServerEndpointRunLogic(endpoints.listVersions)
      .backend()

    authenticatedRequest
      .get(uri"http://test/api/v1/orgs/1/projects/1/flags/1/environments/1/rules/versions")
      .send(backend)
      .asserting { response =>
        response.code.code shouldBe 200
        mockPerms.verifyChecked(Action.Project.Read)
      }
  }

  "rollbackToVersion" should "check Env.FlagRuleManage permission" in {
    val mockPerms   = MockPermissionChecks.allowing(Action.Env.FlagRuleManage)
    val versionRepo = mock[FlagRulesVersionRepo[ConnectionIO]]
    val rulesRepo   = mock[FlagRulesRepo[ConnectionIO]]
    val auditRepo   = mock[AuditLogRepo[ConnectionIO]]
    val outboxRepo  = mock[EventOutboxRepo[ConnectionIO]]

    (versionRepo.get)
      .expects(testOrgId, testProjectId, testEnvId, testFlagId, 1)
      .returning(connPure(Some(testVersion)))
      .once()
    (rulesRepo.getById)
      .expects(testOrgId, testProjectId, testEnvId, testFlagId)
      .returning(connPure(Some(testRules)))
      .once()
    (rulesRepo.upsert)
      .expects(testOrgId, testProjectId, testEnvId, testFlagId, testRules)
      .returning(connPure(Right(1)))
      .once()
    (auditRepo.insert)
      .expects(*, *, *, *, *, *, *, *)
      .returning(connPure(auditEntryId(1)))
      .once()
    (versionRepo.insert)
      .expects(testFlagId, testEnvId, testRules, userId(1))
      .returning(connPure(2))
      .once()
    (outboxRepo.enqueue)
      .expects(*)
      .returning(connPure(1L))
      .once()

    val endpoints = createEndpoints(versionRepo, rulesRepo, auditRepo, outboxRepo, permissions = mockPerms)
    val backend   = TapirStubInterpreter(SttpBackendStub(implicitly[MonadError[IO]]))
      .whenServerEndpointRunLogic(endpoints.rollbackToVersion)
      .backend()

    authenticatedRequest
      .post(uri"http://test/api/v1/orgs/1/projects/1/flags/1/environments/1/rules/versions/1/rollback")
      .send(backend)
      .asserting { response =>
        response.code.code shouldBe 204
        mockPerms.verifyChecked(Action.Env.FlagRuleManage)
      }
  }
}
