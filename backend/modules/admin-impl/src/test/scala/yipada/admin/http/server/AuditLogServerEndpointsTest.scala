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
import yipada.admin.auth.{Action, AuthenticatedUser}
import yipada.admin.db.AuditLogRepo
import yipada.admin.http.endpoints.BaseEndpoints.ErrorResponse
import yipada.admin.http.endpoints.{AuditLogEntry, AuditLogUser}
import yipada.admin.model.{AuditAction, AuditEntryWithUser, AuditUser, EntityType}
import yipada.test.TestSupport

import java.time.Instant

class AuditLogServerEndpointsTest
    extends AsyncFlatSpec
    with AsyncIOSpec
    with Matchers
    with AsyncMockFactory
    with TestSupport
    with DbSupport
    with ServerEndpointTestSupport {

  // Test-specific fixtures
  private val testTimestamp  = Instant.parse("2024-01-15T10:30:00Z")
  private val testAuditUser  = AuditUser("Test", "User", "test@example.com")
  private val testAuditEntry = AuditEntryWithUser(
    id = auditEntryId(1),
    timestamp = testTimestamp,
    user = Some(testAuditUser),
    action = AuditAction.Create,
    entityType = EntityType.Flag,
    entityId = 1,
    beforeValue = None,
    afterValue = Some("""{"name":"test-flag"}"""),
  )

  // Expected API response entry
  private val expectedApiEntry = AuditLogEntry(
    id = auditEntryId(1),
    timestamp = testTimestamp,
    user = Some(AuditLogUser("Test", "User", "test@example.com")),
    action = AuditAction.Create,
    entityType = EntityType.Flag,
    entityId = 1,
    beforeValue = None,
    afterValue = Some("""{"name":"test-flag"}"""),
  )

  // Import codecs for AuditLogEntry
  import yipada.admin.http.endpoints.AuditLogEndpoints.given

  // Helper to create endpoints with mocked dependencies
  private def createEndpoints(
      auditRepo: AuditLogRepo[ConnectionIO],
      permissions: PermissionChecks[IO] = allowAllPermissions,
      security: String => IO[Either[ErrorResponse, AuthenticatedUser]] = authenticatedAs(testUser),
  ): AuditLogServerEndpoints[IO] =
    AuditLogServerEndpoints(auditRepo, permissions, security, testTransact)

  // ==================== listAuditLog tests ====================

  "listAuditLog" should "return audit log entries for valid project" in {
    val auditRepo = mock[AuditLogRepo[ConnectionIO]]
    (auditRepo.listByProjectWithUser)
      .expects(testOrgId, testProjectId, 50, 0)
      .returning(connPure(List(testAuditEntry)))
      .once()

    val endpoints = createEndpoints(auditRepo)
    val backend   = TapirStubInterpreter(SttpBackendStub(implicitly[MonadError[IO]]))
      .whenServerEndpointRunLogic(endpoints.listAuditLog)
      .backend()

    authenticatedRequest
      .get(uri"http://test/api/v1/orgs/1/projects/1/audit-log")
      .send(backend)
      .asserting { response =>
        response.code.code shouldBe 200
        val entries = decode[List[AuditLogEntry]](response.body)
        entries shouldBe Right(List(expectedApiEntry))
      }
  }

  it should "return empty list when no audit entries exist" in {
    val auditRepo = mock[AuditLogRepo[ConnectionIO]]
    (auditRepo.listByProjectWithUser)
      .expects(testOrgId, testProjectId, 50, 0)
      .returning(connPure(List.empty))
      .once()

    val endpoints = createEndpoints(auditRepo)
    val backend   = TapirStubInterpreter(SttpBackendStub(implicitly[MonadError[IO]]))
      .whenServerEndpointRunLogic(endpoints.listAuditLog)
      .backend()

    authenticatedRequest
      .get(uri"http://test/api/v1/orgs/1/projects/1/audit-log")
      .send(backend)
      .asserting { response =>
        response.code.code shouldBe 200
        val entries = decode[List[AuditLogEntry]](response.body)
        entries shouldBe Right(List.empty)
      }
  }

  it should "respect limit and offset query parameters" in {
    val auditRepo = mock[AuditLogRepo[ConnectionIO]]
    (auditRepo.listByProjectWithUser)
      .expects(testOrgId, testProjectId, 10, 5)
      .returning(connPure(List(testAuditEntry)))
      .once()

    val endpoints = createEndpoints(auditRepo)
    val backend   = TapirStubInterpreter(SttpBackendStub(implicitly[MonadError[IO]]))
      .whenServerEndpointRunLogic(endpoints.listAuditLog)
      .backend()

    authenticatedRequest
      .get(uri"http://test/api/v1/orgs/1/projects/1/audit-log?limit=10&offset=5")
      .send(backend)
      .asserting { response =>
        response.code.code shouldBe 200
      }
  }

  it should "handle entries without user (system actions)" in {
    val systemEntry = testAuditEntry.copy(user = None)
    val auditRepo   = mock[AuditLogRepo[ConnectionIO]]
    (auditRepo.listByProjectWithUser)
      .expects(testOrgId, testProjectId, 50, 0)
      .returning(connPure(List(systemEntry)))
      .once()

    val endpoints = createEndpoints(auditRepo)
    val backend   = TapirStubInterpreter(SttpBackendStub(implicitly[MonadError[IO]]))
      .whenServerEndpointRunLogic(endpoints.listAuditLog)
      .backend()

    authenticatedRequest
      .get(uri"http://test/api/v1/orgs/1/projects/1/audit-log")
      .send(backend)
      .asserting { response =>
        response.code.code shouldBe 200
        val entries = decode[List[AuditLogEntry]](response.body)
        entries.toOption.get.head.user shouldBe None
      }
  }

  // ==================== Permission verification tests ====================

  "listAuditLog" should "check Project.AuditLogRead permission" in {
    val mockPerms = MockPermissionChecks.allowing(Action.Project.AuditLogRead)
    val auditRepo = mock[AuditLogRepo[ConnectionIO]]
    (auditRepo.listByProjectWithUser)
      .expects(testOrgId, testProjectId, 50, 0)
      .returning(connPure(List.empty))
      .once()

    val endpoints = createEndpoints(auditRepo, permissions = mockPerms)
    val backend   = TapirStubInterpreter(SttpBackendStub(implicitly[MonadError[IO]]))
      .whenServerEndpointRunLogic(endpoints.listAuditLog)
      .backend()

    authenticatedRequest
      .get(uri"http://test/api/v1/orgs/1/projects/1/audit-log")
      .send(backend)
      .asserting { response =>
        response.code.code shouldBe 200
        mockPerms.verifyChecked(Action.Project.AuditLogRead)
      }
  }

  it should "deny with only Project.Read permission (not AuditLogRead)" in {
    val mockPerms = MockPermissionChecks.allowing(Action.Project.Read)
    val auditRepo = mock[AuditLogRepo[ConnectionIO]]
    // No repo expectations - should not be called

    val endpoints = createEndpoints(auditRepo, permissions = mockPerms)
    val backend   = TapirStubInterpreter(SttpBackendStub(implicitly[MonadError[IO]]))
      .whenServerEndpointRunLogic(endpoints.listAuditLog)
      .backend()

    authenticatedRequest
      .get(uri"http://test/api/v1/orgs/1/projects/1/audit-log")
      .send(backend)
      .asserting { response =>
        response.code.code shouldBe 400
        response.body should include("Forbidden")
        mockPerms.verifyChecked(Action.Project.AuditLogRead)
      }
  }
}
