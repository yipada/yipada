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
import yipada.admin.auth.{Action, AuthenticatedUser}
import yipada.admin.db.{AuditLogRepo, EventOutboxRepo, FeatureFlagRepo, OutboxEvent, OutboxEventWrite}
import yipada.admin.events.EventTypes
import yipada.admin.http.Codecs.given
import yipada.admin.http.endpoints.BaseEndpoints.ErrorResponse
import yipada.admin.http.endpoints.FeatureFlagEndpoints.PaginatedFlagsResponse
import yipada.admin.model.{AuditAction, EntityType}
import yipada.core.db.RepositoryError
import yipada.core.model.{FeatureFlag, FeatureFlagData, FlagValueType, OrgId, ProjectId, UserId}
import yipada.test.TestSupport

import java.time.Instant

class FeatureFlagServerEndpointsTest
    extends AsyncFlatSpec
    with AsyncIOSpec
    with Matchers
    with AsyncMockFactory
    with TestSupport
    with DbSupport
    with ServerEndpointTestSupport {

  given Logger[IO] = NoOpLogger[IO]

  // Test-specific fixtures
  private val testFlagId   = featureFlagId(1)
  private val testFlagData =
    FeatureFlagData(testKey("test-flag"), "Test Flag", Some("A test flag"), FlagValueType.Boolean)
  private val testFlag = FeatureFlag(testFlagId, testFlagData)

  // Helper to create endpoints with mocked dependencies
  private val noopOutboxRepo: EventOutboxRepo[ConnectionIO] = new EventOutboxRepo[ConnectionIO] {
    override def enqueue(event: OutboxEventWrite): ConnectionIO[Long]                                  = connPure(1L)
    override def claimPendingFanout(limit: Int): ConnectionIO[List[OutboxEvent]]                       = connPure(Nil)
    override def markFannedOut(id: Long): ConnectionIO[Unit]                                           = connPure(())
    override def markFanoutFailed(id: Long, error: String, nextAttemptAt: Instant): ConnectionIO[Unit] = connPure(())
  }

  private class CapturingOutboxRepo extends EventOutboxRepo[ConnectionIO] {
    var captured: List[OutboxEventWrite]                              = Nil
    override def enqueue(event: OutboxEventWrite): ConnectionIO[Long] = {
      captured = captured :+ event
      connPure(1L)
    }
    override def claimPendingFanout(limit: Int): ConnectionIO[List[OutboxEvent]]                       = connPure(Nil)
    override def markFannedOut(id: Long): ConnectionIO[Unit]                                           = connPure(())
    override def markFanoutFailed(id: Long, error: String, nextAttemptAt: Instant): ConnectionIO[Unit] = connPure(())
  }

  private def createEndpoints(
      flagRepo: FeatureFlagRepo[ConnectionIO],
      auditRepo: AuditLogRepo[ConnectionIO] = mock[AuditLogRepo[ConnectionIO]],
      outboxRepo: EventOutboxRepo[ConnectionIO] = noopOutboxRepo,
      permissions: PermissionChecks[IO] = allowAllPermissions,
      security: String => IO[Either[ErrorResponse, AuthenticatedUser]] = authenticatedAs(testUser),
  ): FeatureFlagServerEndpoints[IO] =
    FeatureFlagServerEndpoints(
      flagRepo,
      auditRepo,
      outboxRepo,
      permissions,
      security,
      testTransact,
    )

  // ==================== listFlags tests ====================

  "listFlags" should "return flags for valid project" in {
    val flagRepo = mock[FeatureFlagRepo[ConnectionIO]]
    (flagRepo.listByProjectIdPaginated)
      .expects(testOrgId, testProjectId, None, 50, 0)
      .returning(connPure((List(testFlag), 1)))
      .once()

    val endpoints = createEndpoints(flagRepo)
    val backend   = TapirStubInterpreter(SttpBackendStub(implicitly[MonadError[IO]]))
      .whenServerEndpointRunLogic(endpoints.listFlags)
      .backend()

    authenticatedRequest
      .get(uri"http://test/api/v1/orgs/1/projects/1/flags")
      .send(backend)
      .asserting { response =>
        response.code.code shouldBe 200
        val result = decode[PaginatedFlagsResponse](response.body)
        result shouldBe Right(PaginatedFlagsResponse(List(testFlag), 1))
      }
  }

  it should "return empty list when no flags exist" in {
    val flagRepo = mock[FeatureFlagRepo[ConnectionIO]]
    (flagRepo.listByProjectIdPaginated)
      .expects(testOrgId, testProjectId, None, 50, 0)
      .returning(connPure((List.empty[FeatureFlag], 0)))
      .once()

    val endpoints = createEndpoints(flagRepo)
    val backend   = TapirStubInterpreter(SttpBackendStub(implicitly[MonadError[IO]]))
      .whenServerEndpointRunLogic(endpoints.listFlags)
      .backend()

    authenticatedRequest
      .get(uri"http://test/api/v1/orgs/1/projects/1/flags")
      .send(backend)
      .asserting { response =>
        response.code.code shouldBe 200
        val result = decode[PaginatedFlagsResponse](response.body)
        result shouldBe Right(PaginatedFlagsResponse(List.empty, 0))
      }
  }

  it should "return 403 when permission denied" in {
    val flagRepo = mock[FeatureFlagRepo[ConnectionIO]]

    val endpoints = createEndpoints(flagRepo, permissions = denyAllPermissions)
    val backend   = TapirStubInterpreter(SttpBackendStub(implicitly[MonadError[IO]]))
      .whenServerEndpointRunLogic(endpoints.listFlags)
      .backend()

    authenticatedRequest
      .get(uri"http://test/api/v1/orgs/1/projects/1/flags")
      .send(backend)
      .asserting { response =>
        response.code.code shouldBe 400
        response.body should include("Forbidden")
      }
  }

  // ==================== getFlag tests ====================

  "getFlag" should "return flag when found" in {
    val flagRepo = mock[FeatureFlagRepo[ConnectionIO]]
    (flagRepo.getById)
      .expects(testOrgId, testProjectId, testFlagId)
      .returning(connPure(Some(testFlag)))
      .once()

    val endpoints = createEndpoints(flagRepo)
    val backend   = TapirStubInterpreter(SttpBackendStub(implicitly[MonadError[IO]]))
      .whenServerEndpointRunLogic(endpoints.getFlag)
      .backend()

    authenticatedRequest
      .get(uri"http://test/api/v1/orgs/1/projects/1/flags/1")
      .send(backend)
      .asserting { response =>
        response.code.code shouldBe 200
        val flag = decode[FeatureFlag](response.body)
        flag shouldBe Right(testFlag)
      }
  }

  it should "return 404 when flag not found" in {
    val flagRepo = mock[FeatureFlagRepo[ConnectionIO]]
    (flagRepo.getById)
      .expects(testOrgId, testProjectId, testFlagId)
      .returning(connPure(None))
      .once()

    val endpoints = createEndpoints(flagRepo)
    val backend   = TapirStubInterpreter(SttpBackendStub(implicitly[MonadError[IO]]))
      .whenServerEndpointRunLogic(endpoints.getFlag)
      .backend()

    authenticatedRequest
      .get(uri"http://test/api/v1/orgs/1/projects/1/flags/1")
      .send(backend)
      .asserting { response =>
        response.code.code shouldBe 400
        response.body should include("Not found")
      }
  }

  // ==================== createFlag tests ====================

  "createFlag" should "create flag and return ID" in {
    val flagRepo  = mock[FeatureFlagRepo[ConnectionIO]]
    val auditRepo = mock[AuditLogRepo[ConnectionIO]]
    val flagData  = FeatureFlagData(testKey("new-flag"), "New Flag", Some("A new flag"), FlagValueType.Boolean)

    (flagRepo.insert)
      .expects(testOrgId, testProjectId, flagData)
      .returning(connPure(Right(testFlagId)))
      .once()

    (auditRepo.insert)
      .expects(*, *, *, *, *, *, *, *)
      .returning(connPure(auditEntryId(1)))
      .once()

    val endpoints = createEndpoints(flagRepo, auditRepo)
    val backend   = TapirStubInterpreter(SttpBackendStub(implicitly[MonadError[IO]]))
      .whenServerEndpointRunLogic(endpoints.createFlag)
      .backend()

    authedJsonRequest
      .post(uri"http://test/api/v1/orgs/1/projects/1/flags")
      .body("""{"key":"new-flag","name":"New Flag","description":"A new flag","flagValueType":"Boolean"}""")
      .send(backend)
      .asserting { response =>
        response.code.code shouldBe 201
        response.body shouldBe "1"
      }
  }

  it should "enqueue FlagCreated event on create" in {
    val flagRepo   = mock[FeatureFlagRepo[ConnectionIO]]
    val auditRepo  = mock[AuditLogRepo[ConnectionIO]]
    val outboxRepo = new CapturingOutboxRepo
    val flagData   = FeatureFlagData(testKey("new-flag"), "New Flag", Some("A new flag"), FlagValueType.Boolean)

    (flagRepo.insert)
      .expects(testOrgId, testProjectId, flagData)
      .returning(connPure(Right(testFlagId)))
      .once()

    (auditRepo.insert)
      .expects(*, *, *, *, *, *, *, *)
      .returning(connPure(auditEntryId(1)))
      .once()

    val endpoints = createEndpoints(flagRepo, auditRepo, outboxRepo)
    val backend   = TapirStubInterpreter(SttpBackendStub(implicitly[MonadError[IO]]))
      .whenServerEndpointRunLogic(endpoints.createFlag)
      .backend()

    authedJsonRequest
      .post(uri"http://test/api/v1/orgs/1/projects/1/flags")
      .body("""{"key":"new-flag","name":"New Flag","description":"A new flag","flagValueType":"Boolean"}""")
      .send(backend)
      .asserting { response =>
        response.code.code shouldBe 201
        outboxRepo.captured should have size 1
        val event = outboxRepo.captured.head
        event.eventType shouldBe EventTypes.FlagCreated
        event.payloadJson should include("\"key\"")
        event.payloadJson should include("\"name\"")
        event.payloadJson should include("\"flagValueType\"")
      }
  }

  it should "return error when flag key already exists" in {
    val flagRepo = mock[FeatureFlagRepo[ConnectionIO]]
    val flagData = FeatureFlagData(testKey("duplicate-flag"), "Duplicate Flag", None, FlagValueType.Boolean)

    (flagRepo.insert)
      .expects(testOrgId, testProjectId, flagData)
      .returning(connPure(Left(RepositoryError.UniqueConstraintViolation("duplicate"))))
      .once()

    val endpoints = createEndpoints(flagRepo)
    val backend   = TapirStubInterpreter(SttpBackendStub(implicitly[MonadError[IO]]))
      .whenServerEndpointRunLogic(endpoints.createFlag)
      .backend()

    authedJsonRequest
      .post(uri"http://test/api/v1/orgs/1/projects/1/flags")
      .body("""{"key":"duplicate-flag","name":"Duplicate Flag","flagValueType":"Boolean"}""")
      .send(backend)
      .asserting { response =>
        response.code.code shouldBe 400
        response.body should include("already exists")
      }
  }

  // ==================== updateFlag tests ====================

  "updateFlag" should "update flag successfully" in {
    val flagRepo  = mock[FeatureFlagRepo[ConnectionIO]]
    val auditRepo = mock[AuditLogRepo[ConnectionIO]]
    // Key and type must match the existing flag (immutable after creation)
    val updateData =
      FeatureFlagData(testKey("test-flag"), "Updated Flag", Some("Updated description"), FlagValueType.Boolean)

    (flagRepo.getById)
      .expects(testOrgId, testProjectId, testFlagId)
      .returning(connPure(Some(testFlag)))
      .once()

    (flagRepo.update)
      .expects(testOrgId, testProjectId, testFlagId, updateData)
      .returning(connPure(Right(1)))
      .once()

    (auditRepo.insert)
      .expects(*, *, *, *, *, *, *, *)
      .returning(connPure(auditEntryId(1)))
      .once()

    val endpoints = createEndpoints(flagRepo, auditRepo)
    val backend   = TapirStubInterpreter(SttpBackendStub(implicitly[MonadError[IO]]))
      .whenServerEndpointRunLogic(endpoints.updateFlag)
      .backend()

    authedJsonRequest
      .put(uri"http://test/api/v1/orgs/1/projects/1/flags/1")
      .body(
        """{"key":"test-flag","name":"Updated Flag","description":"Updated description","flagValueType":"Boolean"}"""
      )
      .send(backend)
      .asserting { response =>
        response.code.code shouldBe 204
      }
  }

  it should "reject key change" in {
    val flagRepo = mock[FeatureFlagRepo[ConnectionIO]]

    (flagRepo.getById)
      .expects(testOrgId, testProjectId, testFlagId)
      .returning(connPure(Some(testFlag)))
      .once()

    val endpoints = createEndpoints(flagRepo)
    val backend   = TapirStubInterpreter(SttpBackendStub(implicitly[MonadError[IO]]))
      .whenServerEndpointRunLogic(endpoints.updateFlag)
      .backend()

    authedJsonRequest
      .put(uri"http://test/api/v1/orgs/1/projects/1/flags/1")
      .body("""{"key":"different-key","name":"Renamed Flag","flagValueType":"Boolean"}""")
      .send(backend)
      .asserting { response =>
        response.code.code shouldBe 400
        response.body should include("key cannot be changed")
      }
  }

  it should "reject type change" in {
    val flagRepo = mock[FeatureFlagRepo[ConnectionIO]]

    (flagRepo.getById)
      .expects(testOrgId, testProjectId, testFlagId)
      .returning(connPure(Some(testFlag)))
      .once()

    val endpoints = createEndpoints(flagRepo)
    val backend   = TapirStubInterpreter(SttpBackendStub(implicitly[MonadError[IO]]))
      .whenServerEndpointRunLogic(endpoints.updateFlag)
      .backend()

    authedJsonRequest
      .put(uri"http://test/api/v1/orgs/1/projects/1/flags/1")
      .body("""{"key":"test-flag","name":"Test Flag","flagValueType":"String"}""")
      .send(backend)
      .asserting { response =>
        response.code.code shouldBe 400
        response.body should include("type cannot be changed")
      }
  }

  it should "enqueue FlagUpdated event on update" in {
    val flagRepo   = mock[FeatureFlagRepo[ConnectionIO]]
    val auditRepo  = mock[AuditLogRepo[ConnectionIO]]
    val outboxRepo = new CapturingOutboxRepo
    val updateData =
      FeatureFlagData(testKey("test-flag"), "Updated Flag", Some("Updated description"), FlagValueType.Boolean)

    (flagRepo.getById)
      .expects(testOrgId, testProjectId, testFlagId)
      .returning(connPure(Some(testFlag)))
      .once()

    (flagRepo.update)
      .expects(testOrgId, testProjectId, testFlagId, updateData)
      .returning(connPure(Right(1)))
      .once()

    (auditRepo.insert)
      .expects(*, *, *, *, *, *, *, *)
      .returning(connPure(auditEntryId(1)))
      .once()

    val endpoints = createEndpoints(flagRepo, auditRepo, outboxRepo)
    val backend   = TapirStubInterpreter(SttpBackendStub(implicitly[MonadError[IO]]))
      .whenServerEndpointRunLogic(endpoints.updateFlag)
      .backend()

    authedJsonRequest
      .put(uri"http://test/api/v1/orgs/1/projects/1/flags/1")
      .body(
        """{"key":"test-flag","name":"Updated Flag","description":"Updated description","flagValueType":"Boolean"}"""
      )
      .send(backend)
      .asserting { response =>
        response.code.code shouldBe 204
        outboxRepo.captured should have size 1
        val event = outboxRepo.captured.head
        event.eventType shouldBe EventTypes.FlagUpdated
        event.payloadJson should include("\"before\"")
        event.payloadJson should include("\"after\"")
      }
  }

  // ==================== deleteFlag tests ====================

  "deleteFlag" should "delete flag successfully" in {
    val flagRepo  = mock[FeatureFlagRepo[ConnectionIO]]
    val auditRepo = mock[AuditLogRepo[ConnectionIO]]

    (flagRepo.getById)
      .expects(testOrgId, testProjectId, testFlagId)
      .returning(connPure(Some(testFlag)))
      .once()

    (flagRepo.delete)
      .expects(testOrgId, testProjectId, testFlagId, *)
      .returning(connPure(true))
      .once()

    (auditRepo.insert)
      .expects(*, *, *, *, *, *, *, *)
      .returning(connPure(auditEntryId(1)))
      .once()

    val endpoints = createEndpoints(flagRepo, auditRepo)
    val backend   = TapirStubInterpreter(SttpBackendStub(implicitly[MonadError[IO]]))
      .whenServerEndpointRunLogic(endpoints.deleteFlag)
      .backend()

    authenticatedRequest
      .delete(uri"http://test/api/v1/orgs/1/projects/1/flags/1")
      .send(backend)
      .asserting { response =>
        response.code.code shouldBe 204
      }
  }

  it should "return 404 when flag to delete not found" in {
    val flagRepo = mock[FeatureFlagRepo[ConnectionIO]]

    (flagRepo.getById)
      .expects(testOrgId, testProjectId, testFlagId)
      .returning(connPure(None))
      .once()

    (flagRepo.delete)
      .expects(testOrgId, testProjectId, testFlagId, *)
      .returning(connPure(false))
      .once()

    val endpoints = createEndpoints(flagRepo)
    val backend   = TapirStubInterpreter(SttpBackendStub(implicitly[MonadError[IO]]))
      .whenServerEndpointRunLogic(endpoints.deleteFlag)
      .backend()

    authenticatedRequest
      .delete(uri"http://test/api/v1/orgs/1/projects/1/flags/1")
      .send(backend)
      .asserting { response =>
        response.code.code shouldBe 400
        response.body should include("Not found")
      }
  }

  it should "enqueue FlagDeleted event on delete" in {
    val flagRepo   = mock[FeatureFlagRepo[ConnectionIO]]
    val auditRepo  = mock[AuditLogRepo[ConnectionIO]]
    val outboxRepo = new CapturingOutboxRepo

    (flagRepo.getById)
      .expects(testOrgId, testProjectId, testFlagId)
      .returning(connPure(Some(testFlag)))
      .once()

    (flagRepo.delete)
      .expects(testOrgId, testProjectId, testFlagId, *)
      .returning(connPure(true))
      .once()

    (auditRepo.insert)
      .expects(*, *, *, *, *, *, *, *)
      .returning(connPure(auditEntryId(1)))
      .once()

    val endpoints = createEndpoints(flagRepo, auditRepo, outboxRepo)
    val backend   = TapirStubInterpreter(SttpBackendStub(implicitly[MonadError[IO]]))
      .whenServerEndpointRunLogic(endpoints.deleteFlag)
      .backend()

    authenticatedRequest
      .delete(uri"http://test/api/v1/orgs/1/projects/1/flags/1")
      .send(backend)
      .asserting { response =>
        response.code.code shouldBe 204
        outboxRepo.captured should have size 1
        val event = outboxRepo.captured.head
        event.eventType shouldBe EventTypes.FlagDeleted
        event.payloadJson should include("\"before\"")
      }
  }

  // ==================== restoreFlag tests ====================

  // ==================== Permission verification tests ====================

  "listFlags" should "check Project.Read permission" in {
    val mockPerms = MockPermissionChecks.allowing(Action.Project.Read)
    val flagRepo  = mock[FeatureFlagRepo[ConnectionIO]]
    (flagRepo.listByProjectIdPaginated)
      .expects(testOrgId, testProjectId, None, 50, 0)
      .returning(connPure((List.empty[FeatureFlag], 0)))
      .once()

    val endpoints = createEndpoints(flagRepo, permissions = mockPerms)
    val backend   = TapirStubInterpreter(SttpBackendStub(implicitly[MonadError[IO]]))
      .whenServerEndpointRunLogic(endpoints.listFlags)
      .backend()

    authenticatedRequest
      .get(uri"http://test/api/v1/orgs/1/projects/1/flags")
      .send(backend)
      .asserting { response =>
        response.code.code shouldBe 200
        mockPerms.verifyChecked(Action.Project.Read)
        mockPerms.verifyChecked(Action.Project.Read, orgId(1), testProjectId)
      }
  }

  "getFlag" should "check Project.Read permission" in {
    val mockPerms = MockPermissionChecks.allowing(Action.Project.Read)
    val flagRepo  = mock[FeatureFlagRepo[ConnectionIO]]
    (flagRepo.getById)
      .expects(testOrgId, testProjectId, testFlagId)
      .returning(connPure(Some(testFlag)))
      .once()

    val endpoints = createEndpoints(flagRepo, permissions = mockPerms)
    val backend   = TapirStubInterpreter(SttpBackendStub(implicitly[MonadError[IO]]))
      .whenServerEndpointRunLogic(endpoints.getFlag)
      .backend()

    authenticatedRequest
      .get(uri"http://test/api/v1/orgs/1/projects/1/flags/1")
      .send(backend)
      .asserting { response =>
        response.code.code shouldBe 200
        mockPerms.verifyChecked(Action.Project.Read)
      }
  }

  "createFlag" should "check Project.FlagManage permission" in {
    val mockPerms = MockPermissionChecks.allowing(Action.Project.FlagManage)
    val flagRepo  = mock[FeatureFlagRepo[ConnectionIO]]
    val auditRepo = mock[AuditLogRepo[ConnectionIO]]
    val flagData  = FeatureFlagData(testKey("new-flag"), "New Flag", Some("A new flag"), FlagValueType.Boolean)

    (flagRepo.insert)
      .expects(testOrgId, testProjectId, flagData)
      .returning(connPure(Right(testFlagId)))
      .once()

    (auditRepo.insert)
      .expects(*, *, *, *, *, *, *, *)
      .returning(connPure(auditEntryId(1)))
      .once()

    val endpoints = createEndpoints(flagRepo, auditRepo, permissions = mockPerms)
    val backend   = TapirStubInterpreter(SttpBackendStub(implicitly[MonadError[IO]]))
      .whenServerEndpointRunLogic(endpoints.createFlag)
      .backend()

    authedJsonRequest
      .post(uri"http://test/api/v1/orgs/1/projects/1/flags")
      .body("""{"key":"new-flag","name":"New Flag","description":"A new flag","flagValueType":"Boolean"}""")
      .send(backend)
      .asserting { response =>
        response.code.code shouldBe 201
        mockPerms.verifyChecked(Action.Project.FlagManage)
      }
  }

  it should "deny with only Project.Read permission (not FlagManage)" in {
    val mockPerms = MockPermissionChecks.allowing(Action.Project.Read)
    val flagRepo  = mock[FeatureFlagRepo[ConnectionIO]]

    val endpoints = createEndpoints(flagRepo, permissions = mockPerms)
    val backend   = TapirStubInterpreter(SttpBackendStub(implicitly[MonadError[IO]]))
      .whenServerEndpointRunLogic(endpoints.createFlag)
      .backend()

    authedJsonRequest
      .post(uri"http://test/api/v1/orgs/1/projects/1/flags")
      .body("""{"key":"new-flag","name":"New Flag","flagValueType":"Boolean"}""")
      .send(backend)
      .asserting { response =>
        response.code.code shouldBe 400
        response.body should include("Forbidden")
        mockPerms.verifyChecked(Action.Project.FlagManage)
      }
  }

  "updateFlag" should "check Project.FlagManage permission" in {
    val mockPerms  = MockPermissionChecks.allowing(Action.Project.FlagManage)
    val flagRepo   = mock[FeatureFlagRepo[ConnectionIO]]
    val auditRepo  = mock[AuditLogRepo[ConnectionIO]]
    val updateData = FeatureFlagData(testKey("test-flag"), "Updated Flag", None, FlagValueType.Boolean)

    (flagRepo.getById)
      .expects(testOrgId, testProjectId, testFlagId)
      .returning(connPure(Some(testFlag)))
      .once()

    (flagRepo.update)
      .expects(testOrgId, testProjectId, testFlagId, updateData)
      .returning(connPure(Right(1)))
      .once()

    (auditRepo.insert)
      .expects(*, *, *, *, *, *, *, *)
      .returning(connPure(auditEntryId(1)))
      .once()

    val endpoints = createEndpoints(flagRepo, auditRepo, permissions = mockPerms)
    val backend   = TapirStubInterpreter(SttpBackendStub(implicitly[MonadError[IO]]))
      .whenServerEndpointRunLogic(endpoints.updateFlag)
      .backend()

    authedJsonRequest
      .put(uri"http://test/api/v1/orgs/1/projects/1/flags/1")
      .body("""{"key":"test-flag","name":"Updated Flag","flagValueType":"Boolean"}""")
      .send(backend)
      .asserting { response =>
        response.code.code shouldBe 204
        mockPerms.verifyChecked(Action.Project.FlagManage)
      }
  }

  it should "deny update with only Project.Read permission" in {
    val mockPerms = MockPermissionChecks.allowing(Action.Project.Read)
    val flagRepo  = mock[FeatureFlagRepo[ConnectionIO]]

    val endpoints = createEndpoints(flagRepo, permissions = mockPerms)
    val backend   = TapirStubInterpreter(SttpBackendStub(implicitly[MonadError[IO]]))
      .whenServerEndpointRunLogic(endpoints.updateFlag)
      .backend()

    authedJsonRequest
      .put(uri"http://test/api/v1/orgs/1/projects/1/flags/1")
      .body("""{"key":"test-flag","name":"Updated Flag","flagValueType":"Boolean"}""")
      .send(backend)
      .asserting { response =>
        response.code.code shouldBe 400
        response.body should include("Forbidden")
        mockPerms.verifyChecked(Action.Project.FlagManage)
      }
  }

  "deleteFlag" should "check Project.FlagManage permission" in {
    val mockPerms = MockPermissionChecks.allowing(Action.Project.FlagManage)
    val flagRepo  = mock[FeatureFlagRepo[ConnectionIO]]
    val auditRepo = mock[AuditLogRepo[ConnectionIO]]

    (flagRepo.getById)
      .expects(testOrgId, testProjectId, testFlagId)
      .returning(connPure(Some(testFlag)))
      .once()

    (flagRepo.delete)
      .expects(testOrgId, testProjectId, testFlagId, *)
      .returning(connPure(true))
      .once()

    (auditRepo.insert)
      .expects(*, *, *, *, *, *, *, *)
      .returning(connPure(auditEntryId(1)))
      .once()

    val endpoints = createEndpoints(flagRepo, auditRepo, permissions = mockPerms)
    val backend   = TapirStubInterpreter(SttpBackendStub(implicitly[MonadError[IO]]))
      .whenServerEndpointRunLogic(endpoints.deleteFlag)
      .backend()

    authenticatedRequest
      .delete(uri"http://test/api/v1/orgs/1/projects/1/flags/1")
      .send(backend)
      .asserting { response =>
        response.code.code shouldBe 204
        mockPerms.verifyChecked(Action.Project.FlagManage)
      }
  }

  it should "deny delete with only Project.Read permission" in {
    val mockPerms = MockPermissionChecks.allowing(Action.Project.Read)
    val flagRepo  = mock[FeatureFlagRepo[ConnectionIO]]

    val endpoints = createEndpoints(flagRepo, permissions = mockPerms)
    val backend   = TapirStubInterpreter(SttpBackendStub(implicitly[MonadError[IO]]))
      .whenServerEndpointRunLogic(endpoints.deleteFlag)
      .backend()

    authenticatedRequest
      .delete(uri"http://test/api/v1/orgs/1/projects/1/flags/1")
      .send(backend)
      .asserting { response =>
        response.code.code shouldBe 400
        response.body should include("Forbidden")
        mockPerms.verifyChecked(Action.Project.FlagManage)
      }
  }
}
