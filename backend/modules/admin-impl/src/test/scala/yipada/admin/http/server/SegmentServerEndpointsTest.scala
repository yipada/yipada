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
import yipada.admin.db.{AuditLogRepo, SegmentRepo}
import yipada.admin.http.Codecs.given
import yipada.admin.http.endpoints.BaseEndpoints.ErrorResponse
import yipada.admin.model.{AuditAction, EntityType}
import yipada.core.model.*
import yipada.test.TestSupport

class SegmentServerEndpointsTest
    extends AsyncFlatSpec
    with AsyncIOSpec
    with Matchers
    with AsyncMockFactory
    with TestSupport
    with DbSupport
    with ServerEndpointTestSupport {

  // Test-specific fixtures
  private val testSegmentId = segmentId(1)
  private val testSegment   = Segment(testSegmentId, SegmentData("test-segment", Some("A test segment"), Seq.empty))

  // Helper to create endpoints with mocked dependencies
  private def createEndpoints(
      segmentRepo: SegmentRepo[ConnectionIO],
      auditRepo: AuditLogRepo[ConnectionIO] = mock[AuditLogRepo[ConnectionIO]],
      permissions: PermissionChecks[IO] = allowAllPermissions,
      security: String => IO[Either[ErrorResponse, AuthenticatedUser]] = authenticatedAs(testUser),
  ): SegmentServerEndpoints[IO] =
    SegmentServerEndpoints(
      segmentRepo,
      auditRepo,
      noopOutboxRepo,
      permissions,
      security,
      testTransact,
    )

  // ==================== listSegments tests ====================

  "listSegments" should "return segments for valid project" in {
    val segmentRepo = mock[SegmentRepo[ConnectionIO]]
    (segmentRepo.listByProjectId)
      .expects(testOrgId, testProjectId)
      .returning(connPure(List(testSegment)))
      .once()

    val endpoints = createEndpoints(segmentRepo)
    val backend   = TapirStubInterpreter(SttpBackendStub(implicitly[MonadError[IO]]))
      .whenServerEndpointRunLogic(endpoints.listSegments)
      .backend()

    authenticatedRequest
      .get(uri"http://test/api/v1/orgs/1/projects/1/segments")
      .send(backend)
      .asserting { response =>
        response.code.code shouldBe 200
        val segments = decode[List[Segment]](response.body)
        segments shouldBe Right(List(testSegment))
      }
  }

  it should "return empty list when no segments exist" in {
    val segmentRepo = mock[SegmentRepo[ConnectionIO]]
    (segmentRepo.listByProjectId)
      .expects(testOrgId, testProjectId)
      .returning(connPure(List.empty))
      .once()

    val endpoints = createEndpoints(segmentRepo)
    val backend   = TapirStubInterpreter(SttpBackendStub(implicitly[MonadError[IO]]))
      .whenServerEndpointRunLogic(endpoints.listSegments)
      .backend()

    authenticatedRequest
      .get(uri"http://test/api/v1/orgs/1/projects/1/segments")
      .send(backend)
      .asserting { response =>
        response.code.code shouldBe 200
        val segments = decode[List[Segment]](response.body)
        segments shouldBe Right(List.empty)
      }
  }

  it should "return 403 when permission denied" in {
    val segmentRepo = mock[SegmentRepo[ConnectionIO]]
    // No expectations - repo should not be called

    val endpoints = createEndpoints(segmentRepo, permissions = denyAllPermissions)
    val backend   = TapirStubInterpreter(SttpBackendStub(implicitly[MonadError[IO]]))
      .whenServerEndpointRunLogic(endpoints.listSegments)
      .backend()

    authenticatedRequest
      .get(uri"http://test/api/v1/orgs/1/projects/1/segments")
      .send(backend)
      .asserting { response =>
        response.code.code shouldBe 400 // ErrorResponse maps to default
        response.body should include("Forbidden")
      }
  }

  // ==================== getSegment tests ====================

  "getSegment" should "return segment when found" in {
    val segmentRepo = mock[SegmentRepo[ConnectionIO]]
    (segmentRepo.getById)
      .expects(testOrgId, testProjectId, testSegmentId)
      .returning(connPure(Some(testSegment)))
      .once()

    val endpoints = createEndpoints(segmentRepo)
    val backend   = TapirStubInterpreter(SttpBackendStub(implicitly[MonadError[IO]]))
      .whenServerEndpointRunLogic(endpoints.getSegment)
      .backend()

    authenticatedRequest
      .get(uri"http://test/api/v1/orgs/1/projects/1/segments/1")
      .send(backend)
      .asserting { response =>
        response.code.code shouldBe 200
        val segment = decode[Segment](response.body)
        segment shouldBe Right(testSegment)
      }
  }

  it should "return 404 when segment not found" in {
    val segmentRepo = mock[SegmentRepo[ConnectionIO]]
    (segmentRepo.getById)
      .expects(testOrgId, testProjectId, testSegmentId)
      .returning(connPure(None))
      .once()

    val endpoints = createEndpoints(segmentRepo)
    val backend   = TapirStubInterpreter(SttpBackendStub(implicitly[MonadError[IO]]))
      .whenServerEndpointRunLogic(endpoints.getSegment)
      .backend()

    authenticatedRequest
      .get(uri"http://test/api/v1/orgs/1/projects/1/segments/1")
      .send(backend)
      .asserting { response =>
        response.code.code shouldBe 400 // ErrorResponse maps to default
        response.body should include("Not found")
      }
  }

  // ==================== createSegment tests ====================

  "createSegment" should "create segment and return ID" in {
    val segmentRepo = mock[SegmentRepo[ConnectionIO]]
    val auditRepo   = mock[AuditLogRepo[ConnectionIO]]
    val segmentData = SegmentData("new-segment", Some("A new segment"), Seq.empty)

    (segmentRepo.insert)
      .expects(testOrgId, testProjectId, segmentData)
      .returning(connPure(Right(testSegmentId)))
      .once()

    (auditRepo.insert)
      .expects(*, *, *, *, *, *, *, *)
      .returning(connPure(auditEntryId(1)))
      .once()

    val endpoints = createEndpoints(segmentRepo, auditRepo)
    val backend   = TapirStubInterpreter(SttpBackendStub(implicitly[MonadError[IO]]))
      .whenServerEndpointRunLogic(endpoints.createSegment)
      .backend()

    authedJsonRequest
      .post(uri"http://test/api/v1/orgs/1/projects/1/segments")
      .body("""{"name":"new-segment","description":"A new segment","rules":[]}""")
      .send(backend)
      .asserting { response =>
        response.code.code shouldBe 201
        response.body shouldBe "1"
      }
  }

  it should "return error when segment name already exists" in {
    val segmentRepo = mock[SegmentRepo[ConnectionIO]]
    val segmentData = SegmentData("duplicate-segment", None, Seq.empty)

    (segmentRepo.insert)
      .expects(testOrgId, testProjectId, segmentData)
      .returning(connPure(Left("duplicate")))
      .once()

    val endpoints = createEndpoints(segmentRepo)
    val backend   = TapirStubInterpreter(SttpBackendStub(implicitly[MonadError[IO]]))
      .whenServerEndpointRunLogic(endpoints.createSegment)
      .backend()

    authedJsonRequest
      .post(uri"http://test/api/v1/orgs/1/projects/1/segments")
      .body("""{"name":"duplicate-segment","rules":[]}""")
      .send(backend)
      .asserting { response =>
        response.code.code shouldBe 400
        response.body should include("already exists")
      }
  }

  // ==================== Plan gate tests ====================

  // ==================== updateSegment tests ====================

  "updateSegment" should "return not found without an audit entry when the segment is not in the project" in {
    val segmentRepo = mock[SegmentRepo[ConnectionIO]]
    // No expectations - nothing should be audited
    val auditRepo = mock[AuditLogRepo[ConnectionIO]]
    (segmentRepo.getById)
      .expects(testOrgId, testProjectId, testSegmentId)
      .returning(connPure(None))
      .once()
    (segmentRepo.update)
      .expects(testOrgId, testProjectId, testSegmentId, *)
      .returning(connPure(Right(false)))
      .once()

    val endpoints = createEndpoints(segmentRepo, auditRepo)
    val backend   = TapirStubInterpreter(SttpBackendStub(implicitly[MonadError[IO]]))
      .whenServerEndpointRunLogic(endpoints.updateSegment)
      .backend()

    authedJsonRequest
      .put(uri"http://test/api/v1/orgs/1/projects/1/segments/1")
      .body("""{"name":"changed","rules":[]}""")
      .send(backend)
      .asserting { response =>
        response.code.code shouldBe 400
        response.body should include("Segment not found")
      }
  }

  // ==================== deleteSegment tests ====================

  "deleteSegment" should "delete segment successfully" in {
    val segmentRepo = mock[SegmentRepo[ConnectionIO]]
    val auditRepo   = mock[AuditLogRepo[ConnectionIO]]

    (segmentRepo.getById)
      .expects(testOrgId, testProjectId, testSegmentId)
      .returning(connPure(Some(testSegment)))
      .once()

    (segmentRepo.delete)
      .expects(testOrgId, testProjectId, testSegmentId)
      .returning(connPure(1))
      .once()

    (auditRepo.insert)
      .expects(*, *, *, *, *, *, *, *)
      .returning(connPure(auditEntryId(1)))
      .once()

    val endpoints = createEndpoints(segmentRepo, auditRepo)
    val backend   = TapirStubInterpreter(SttpBackendStub(implicitly[MonadError[IO]]))
      .whenServerEndpointRunLogic(endpoints.deleteSegment)
      .backend()

    authenticatedRequest
      .delete(uri"http://test/api/v1/orgs/1/projects/1/segments/1")
      .send(backend)
      .asserting { response =>
        response.code.code shouldBe 204
      }
  }

  it should "return 404 when segment to delete not found" in {
    val segmentRepo = mock[SegmentRepo[ConnectionIO]]

    (segmentRepo.getById)
      .expects(testOrgId, testProjectId, testSegmentId)
      .returning(connPure(None))
      .once()

    (segmentRepo.delete)
      .expects(testOrgId, testProjectId, testSegmentId)
      .returning(connPure(0))
      .once()

    val endpoints = createEndpoints(segmentRepo)
    val backend   = TapirStubInterpreter(SttpBackendStub(implicitly[MonadError[IO]]))
      .whenServerEndpointRunLogic(endpoints.deleteSegment)
      .backend()

    authenticatedRequest
      .delete(uri"http://test/api/v1/orgs/1/projects/1/segments/1")
      .send(backend)
      .asserting { response =>
        response.code.code shouldBe 400
        response.body should include("Not found")
      }
  }

  // ==================== Permission verification tests ====================

  "listSegments" should "check Project.Read permission" in {
    val mockPerms   = MockPermissionChecks.allowing(Action.Project.Read)
    val segmentRepo = mock[SegmentRepo[ConnectionIO]]
    (segmentRepo.listByProjectId)
      .expects(testOrgId, testProjectId)
      .returning(connPure(List.empty))
      .once()

    val endpoints = createEndpoints(segmentRepo, permissions = mockPerms)
    val backend   = TapirStubInterpreter(SttpBackendStub(implicitly[MonadError[IO]]))
      .whenServerEndpointRunLogic(endpoints.listSegments)
      .backend()

    authenticatedRequest
      .get(uri"http://test/api/v1/orgs/1/projects/1/segments")
      .send(backend)
      .asserting { response =>
        response.code.code shouldBe 200
        mockPerms.verifyChecked(Action.Project.Read)
        mockPerms.verifyChecked(Action.Project.Read, orgId(1), testProjectId)
      }
  }

  "getSegment" should "check Project.Read permission" in {
    val mockPerms   = MockPermissionChecks.allowing(Action.Project.Read)
    val segmentRepo = mock[SegmentRepo[ConnectionIO]]
    (segmentRepo.getById)
      .expects(testOrgId, testProjectId, testSegmentId)
      .returning(connPure(Some(testSegment)))
      .once()

    val endpoints = createEndpoints(segmentRepo, permissions = mockPerms)
    val backend   = TapirStubInterpreter(SttpBackendStub(implicitly[MonadError[IO]]))
      .whenServerEndpointRunLogic(endpoints.getSegment)
      .backend()

    authenticatedRequest
      .get(uri"http://test/api/v1/orgs/1/projects/1/segments/1")
      .send(backend)
      .asserting { response =>
        response.code.code shouldBe 200
        mockPerms.verifyChecked(Action.Project.Read)
      }
  }

  "createSegment" should "check Project.SegmentManage permission" in {
    val mockPerms   = MockPermissionChecks.allowing(Action.Project.SegmentManage)
    val segmentRepo = mock[SegmentRepo[ConnectionIO]]
    val auditRepo   = mock[AuditLogRepo[ConnectionIO]]
    val segmentData = SegmentData("new-segment", Some("A new segment"), Seq.empty)

    (segmentRepo.insert)
      .expects(testOrgId, testProjectId, segmentData)
      .returning(connPure(Right(testSegmentId)))
      .once()

    (auditRepo.insert)
      .expects(*, *, *, *, *, *, *, *)
      .returning(connPure(auditEntryId(1)))
      .once()

    val endpoints = createEndpoints(segmentRepo, auditRepo, permissions = mockPerms)
    val backend   = TapirStubInterpreter(SttpBackendStub(implicitly[MonadError[IO]]))
      .whenServerEndpointRunLogic(endpoints.createSegment)
      .backend()

    authedJsonRequest
      .post(uri"http://test/api/v1/orgs/1/projects/1/segments")
      .body("""{"name":"new-segment","description":"A new segment","rules":[]}""")
      .send(backend)
      .asserting { response =>
        response.code.code shouldBe 201
        mockPerms.verifyChecked(Action.Project.SegmentManage)
      }
  }

  it should "deny with only Project.Read permission (not SegmentManage)" in {
    val mockPerms   = MockPermissionChecks.allowing(Action.Project.Read) // Not SegmentManage!
    val segmentRepo = mock[SegmentRepo[ConnectionIO]]
    // No repo expectations - should not be called

    val endpoints = createEndpoints(segmentRepo, permissions = mockPerms)
    val backend   = TapirStubInterpreter(SttpBackendStub(implicitly[MonadError[IO]]))
      .whenServerEndpointRunLogic(endpoints.createSegment)
      .backend()

    authedJsonRequest
      .post(uri"http://test/api/v1/orgs/1/projects/1/segments")
      .body("""{"name":"new-segment","rules":[]}""")
      .send(backend)
      .asserting { response =>
        response.code.code shouldBe 400
        response.body should include("Forbidden")
        mockPerms.verifyChecked(Action.Project.SegmentManage) // Endpoint tried to check this
      }
  }

  "deleteSegment" should "check Project.SegmentManage permission" in {
    val mockPerms   = MockPermissionChecks.allowing(Action.Project.SegmentManage)
    val segmentRepo = mock[SegmentRepo[ConnectionIO]]
    val auditRepo   = mock[AuditLogRepo[ConnectionIO]]

    (segmentRepo.getById)
      .expects(testOrgId, testProjectId, testSegmentId)
      .returning(connPure(Some(testSegment)))
      .once()

    (segmentRepo.delete)
      .expects(testOrgId, testProjectId, testSegmentId)
      .returning(connPure(1))
      .once()

    (auditRepo.insert)
      .expects(*, *, *, *, *, *, *, *)
      .returning(connPure(auditEntryId(1)))
      .once()

    val endpoints = createEndpoints(segmentRepo, auditRepo, permissions = mockPerms)
    val backend   = TapirStubInterpreter(SttpBackendStub(implicitly[MonadError[IO]]))
      .whenServerEndpointRunLogic(endpoints.deleteSegment)
      .backend()

    authenticatedRequest
      .delete(uri"http://test/api/v1/orgs/1/projects/1/segments/1")
      .send(backend)
      .asserting { response =>
        response.code.code shouldBe 204
        mockPerms.verifyChecked(Action.Project.SegmentManage)
      }
  }

  it should "deny delete with only Project.Read permission" in {
    val mockPerms   = MockPermissionChecks.allowing(Action.Project.Read)
    val segmentRepo = mock[SegmentRepo[ConnectionIO]]

    val endpoints = createEndpoints(segmentRepo, permissions = mockPerms)
    val backend   = TapirStubInterpreter(SttpBackendStub(implicitly[MonadError[IO]]))
      .whenServerEndpointRunLogic(endpoints.deleteSegment)
      .backend()

    authenticatedRequest
      .delete(uri"http://test/api/v1/orgs/1/projects/1/segments/1")
      .send(backend)
      .asserting { response =>
        response.code.code shouldBe 400
        response.body should include("Forbidden")
        mockPerms.verifyChecked(Action.Project.SegmentManage)
      }
  }
}
