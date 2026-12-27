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
import yipada.admin.db.{AbortRotationResult, ApiKeyRepo, AuditLogRepo, RotationResult}
import yipada.admin.http.endpoints.BaseEndpoints.ErrorResponse
import yipada.admin.http.{AbortRotationResponse, ApiKeyStatusResponse, RotateApiKeyResponse, RotationStatus}
import yipada.admin.model.{ApiKey, ApiKeyData}
import yipada.core.model.{OrgId, ProjectId, UserId}
import yipada.test.TestSupport

import java.time.Instant

class ApiKeyServerEndpointsTest
    extends AsyncFlatSpec
    with AsyncIOSpec
    with Matchers
    with AsyncMockFactory
    with TestSupport
    with DbSupport
    with ServerEndpointTestSupport {

  // Test-specific fixtures
  private val testApiKeyId       = apiKeyId(1)
  private val testApiKeyData     = ApiKeyData("yip_test", "test-token-123", true, None, None)
  private val testApiKey         = ApiKey(testApiKeyId, testApiKeyData)
  private val rotatingOutKeyData = ApiKeyData(
    "yip_old",
    "old-token-456",
    false,
    Some(Instant.parse("2026-01-21T00:00:00Z")),
    Some(Instant.parse("2026-01-20T10:00:00Z")),
  )
  private val rotatingOutKey = ApiKey(apiKeyId(2), rotatingOutKeyData)

  // Helper to create endpoints with mocked dependencies
  private def createEndpoints(
      apiKeyRepo: ApiKeyRepo[ConnectionIO],
      auditRepo: AuditLogRepo[ConnectionIO] = mock[AuditLogRepo[ConnectionIO]],
      permissions: PermissionChecks[IO] = allowAllPermissions,
      security: String => IO[Either[ErrorResponse, AuthenticatedUser]] = authenticatedAs(testUser),
  ): ApiKeyServerEndpoints[IO] =
    ApiKeyServerEndpoints(apiKeyRepo, auditRepo, noopOutboxRepo, permissions, security, testTransact)

  // ==================== getStatus tests ====================

  "getStatus" should "return api key status for valid environment" in {
    val apiKeyRepo = mock[ApiKeyRepo[ConnectionIO]]
    (apiKeyRepo.getPrimaryKey)
      .expects(testOrgId, testProjectId, testEnvId)
      .returning(connPure(Some(testApiKey)))
      .once()
    (apiKeyRepo.getRotatingOutKey)
      .expects(testOrgId, testProjectId, testEnvId)
      .returning(connPure(None))
      .once()

    val endpoints = createEndpoints(apiKeyRepo)
    val backend   = TapirStubInterpreter(SttpBackendStub(implicitly[MonadError[IO]]))
      .whenServerEndpointRunLogic(endpoints.getStatus)
      .backend()

    authenticatedRequest
      .get(uri"http://test/api/v1/orgs/1/projects/1/environments/1/api-keys/status")
      .send(backend)
      .asserting { response =>
        response.code.code shouldBe 200
        val status = decode[ApiKeyStatusResponse](response.body)
        status.isRight shouldBe true
        status.toOption.get.token shouldBe "test-token-123"
        status.toOption.get.tokenPrefix shouldBe "yip_test"
        status.toOption.get.rotation shouldBe None
      }
  }

  it should "return rotation status when rotation is in progress" in {
    val apiKeyRepo = mock[ApiKeyRepo[ConnectionIO]]
    (apiKeyRepo.getPrimaryKey)
      .expects(testOrgId, testProjectId, testEnvId)
      .returning(connPure(Some(testApiKey)))
      .once()
    (apiKeyRepo.getRotatingOutKey)
      .expects(testOrgId, testProjectId, testEnvId)
      .returning(connPure(Some(rotatingOutKey)))
      .once()

    val endpoints = createEndpoints(apiKeyRepo)
    val backend   = TapirStubInterpreter(SttpBackendStub(implicitly[MonadError[IO]]))
      .whenServerEndpointRunLogic(endpoints.getStatus)
      .backend()

    authenticatedRequest
      .get(uri"http://test/api/v1/orgs/1/projects/1/environments/1/api-keys/status")
      .send(backend)
      .asserting { response =>
        response.code.code shouldBe 200
        val status = decode[ApiKeyStatusResponse](response.body)
        status.isRight shouldBe true
        status.toOption.get.rotation.isDefined shouldBe true
        status.toOption.get.rotation.get.oldKeyValidUntil shouldBe Instant.parse("2026-01-21T00:00:00Z")
      }
  }

  it should "return error when no primary key exists" in {
    val apiKeyRepo = mock[ApiKeyRepo[ConnectionIO]]
    (apiKeyRepo.getPrimaryKey)
      .expects(testOrgId, testProjectId, testEnvId)
      .returning(connPure(None))
      .once()
    (apiKeyRepo.getRotatingOutKey)
      .expects(testOrgId, testProjectId, testEnvId)
      .returning(connPure(None))
      .once()

    val endpoints = createEndpoints(apiKeyRepo)
    val backend   = TapirStubInterpreter(SttpBackendStub(implicitly[MonadError[IO]]))
      .whenServerEndpointRunLogic(endpoints.getStatus)
      .backend()

    authenticatedRequest
      .get(uri"http://test/api/v1/orgs/1/projects/1/environments/1/api-keys/status")
      .send(backend)
      .asserting { response =>
        response.code.code shouldBe 400
        response.body should include("No API key found")
      }
  }

  // ==================== rotate tests ====================

  "rotate" should "rotate api key and return new token" in {
    val apiKeyRepo = mock[ApiKeyRepo[ConnectionIO]]
    val auditRepo  = mock[AuditLogRepo[ConnectionIO]]
    val validUntil = Instant.now().plusSeconds(24 * 3600)

    (apiKeyRepo.rotate)
      .expects(testOrgId, testProjectId, testEnvId, *, *, 24)
      .returning(connPure(Right(RotationResult(apiKeyId(2), "new-token", "yip_new", validUntil))))
      .once()

    (auditRepo.insert)
      .expects(*, *, *, *, *, *, *, *)
      .returning(connPure(auditEntryId(1)))
      .once()

    val endpoints = createEndpoints(apiKeyRepo, auditRepo)
    val backend   = TapirStubInterpreter(SttpBackendStub(implicitly[MonadError[IO]]))
      .whenServerEndpointRunLogic(endpoints.rotate)
      .backend()

    authedJsonRequest
      .post(uri"http://test/api/v1/orgs/1/projects/1/environments/1/api-keys/rotate")
      .body("""{"leewayHours":24}""")
      .send(backend)
      .asserting { response =>
        response.code.code shouldBe 200
        val rotateResponse = decode[RotateApiKeyResponse](response.body)
        rotateResponse.isRight shouldBe true
        rotateResponse.toOption.get.newToken shouldBe "new-token"
        rotateResponse.toOption.get.tokenPrefix shouldBe "yip_new"
      }
  }

  it should "return error when rotation fails" in {
    val apiKeyRepo = mock[ApiKeyRepo[ConnectionIO]]

    (apiKeyRepo.rotate)
      .expects(testOrgId, testProjectId, testEnvId, *, *, 24)
      .returning(connPure(Left("No primary key found for environment")))
      .once()

    val endpoints = createEndpoints(apiKeyRepo)
    val backend   = TapirStubInterpreter(SttpBackendStub(implicitly[MonadError[IO]]))
      .whenServerEndpointRunLogic(endpoints.rotate)
      .backend()

    authedJsonRequest
      .post(uri"http://test/api/v1/orgs/1/projects/1/environments/1/api-keys/rotate")
      .body("""{}""")
      .send(backend)
      .asserting { response =>
        response.code.code shouldBe 400
        response.body should include("No primary key found")
      }
  }

  // ==================== abortRotation tests ====================

  "abortRotation" should "abort rotation successfully" in {
    val apiKeyRepo = mock[ApiKeyRepo[ConnectionIO]]
    val auditRepo  = mock[AuditLogRepo[ConnectionIO]]

    (apiKeyRepo.abortRotation)
      .expects(testOrgId, testProjectId, testEnvId)
      .returning(connPure(Right(AbortRotationResult(true, false))))
      .once()

    (auditRepo.insert)
      .expects(*, *, *, *, *, *, *, *)
      .returning(connPure(auditEntryId(1)))
      .once()

    val endpoints = createEndpoints(apiKeyRepo, auditRepo)
    val backend   = TapirStubInterpreter(SttpBackendStub(implicitly[MonadError[IO]]))
      .whenServerEndpointRunLogic(endpoints.abortRotation)
      .backend()

    authedJsonRequest
      .post(uri"http://test/api/v1/orgs/1/projects/1/environments/1/api-keys/abort-rotation")
      .body("{}")
      .send(backend)
      .asserting { response =>
        response.code.code shouldBe 200
        val abortResponse = decode[AbortRotationResponse](response.body)
        abortResponse.isRight shouldBe true
        abortResponse.toOption.get.success shouldBe true
        abortResponse.toOption.get.warning shouldBe None
      }
  }

  it should "return warning when new key was used" in {
    val apiKeyRepo = mock[ApiKeyRepo[ConnectionIO]]
    val auditRepo  = mock[AuditLogRepo[ConnectionIO]]

    (apiKeyRepo.abortRotation)
      .expects(testOrgId, testProjectId, testEnvId)
      .returning(connPure(Right(AbortRotationResult(true, true))))
      .once()

    (auditRepo.insert)
      .expects(*, *, *, *, *, *, *, *)
      .returning(connPure(auditEntryId(1)))
      .once()

    val endpoints = createEndpoints(apiKeyRepo, auditRepo)
    val backend   = TapirStubInterpreter(SttpBackendStub(implicitly[MonadError[IO]]))
      .whenServerEndpointRunLogic(endpoints.abortRotation)
      .backend()

    authedJsonRequest
      .post(uri"http://test/api/v1/orgs/1/projects/1/environments/1/api-keys/abort-rotation")
      .body("{}")
      .send(backend)
      .asserting { response =>
        response.code.code shouldBe 200
        val abortResponse = decode[AbortRotationResponse](response.body)
        abortResponse.isRight shouldBe true
        abortResponse.toOption.get.warning.isDefined shouldBe true
        abortResponse.toOption.get.warning.get should include("already used")
      }
  }

  it should "return error when no rotation in progress" in {
    val apiKeyRepo = mock[ApiKeyRepo[ConnectionIO]]

    (apiKeyRepo.abortRotation)
      .expects(testOrgId, testProjectId, testEnvId)
      .returning(connPure(Left("No rotation in progress")))
      .once()

    val endpoints = createEndpoints(apiKeyRepo)
    val backend   = TapirStubInterpreter(SttpBackendStub(implicitly[MonadError[IO]]))
      .whenServerEndpointRunLogic(endpoints.abortRotation)
      .backend()

    authedJsonRequest
      .post(uri"http://test/api/v1/orgs/1/projects/1/environments/1/api-keys/abort-rotation")
      .body("{}")
      .send(backend)
      .asserting { response =>
        response.code.code shouldBe 400
        response.body should include("No rotation in progress")
      }
  }

  // ==================== Permission verification tests ====================

  "getStatus" should "check Project.Read permission" in {
    val mockPerms  = MockPermissionChecks.allowing(Action.Project.Read)
    val apiKeyRepo = mock[ApiKeyRepo[ConnectionIO]]
    (apiKeyRepo.getPrimaryKey)
      .expects(testOrgId, testProjectId, testEnvId)
      .returning(connPure(Some(testApiKey)))
      .once()
    (apiKeyRepo.getRotatingOutKey)
      .expects(testOrgId, testProjectId, testEnvId)
      .returning(connPure(None))
      .once()

    val endpoints = createEndpoints(apiKeyRepo, permissions = mockPerms)
    val backend   = TapirStubInterpreter(SttpBackendStub(implicitly[MonadError[IO]]))
      .whenServerEndpointRunLogic(endpoints.getStatus)
      .backend()

    authenticatedRequest
      .get(uri"http://test/api/v1/orgs/1/projects/1/environments/1/api-keys/status")
      .send(backend)
      .asserting { response =>
        response.code.code shouldBe 200
        mockPerms.verifyChecked(Action.Project.Read)
      }
  }

  "rotate" should "check Env.ApiKeyManage permission" in {
    val mockPerms  = MockPermissionChecks.allowing(Action.Env.ApiKeyManage)
    val apiKeyRepo = mock[ApiKeyRepo[ConnectionIO]]
    val auditRepo  = mock[AuditLogRepo[ConnectionIO]]
    val validUntil = Instant.now().plusSeconds(24 * 3600)

    (apiKeyRepo.rotate)
      .expects(testOrgId, testProjectId, testEnvId, *, *, 24)
      .returning(connPure(Right(RotationResult(apiKeyId(2), "new-token", "yip_new", validUntil))))
      .once()

    (auditRepo.insert)
      .expects(*, *, *, *, *, *, *, *)
      .returning(connPure(auditEntryId(1)))
      .once()

    val endpoints = createEndpoints(apiKeyRepo, auditRepo, permissions = mockPerms)
    val backend   = TapirStubInterpreter(SttpBackendStub(implicitly[MonadError[IO]]))
      .whenServerEndpointRunLogic(endpoints.rotate)
      .backend()

    authedJsonRequest
      .post(uri"http://test/api/v1/orgs/1/projects/1/environments/1/api-keys/rotate")
      .body("""{}""")
      .send(backend)
      .asserting { response =>
        response.code.code shouldBe 200
        mockPerms.verifyChecked(Action.Env.ApiKeyManage)
      }
  }

  it should "deny with only Project.Read permission" in {
    val mockPerms  = MockPermissionChecks.allowing(Action.Project.Read)
    val apiKeyRepo = mock[ApiKeyRepo[ConnectionIO]]

    val endpoints = createEndpoints(apiKeyRepo, permissions = mockPerms)
    val backend   = TapirStubInterpreter(SttpBackendStub(implicitly[MonadError[IO]]))
      .whenServerEndpointRunLogic(endpoints.rotate)
      .backend()

    authedJsonRequest
      .post(uri"http://test/api/v1/orgs/1/projects/1/environments/1/api-keys/rotate")
      .body("""{}""")
      .send(backend)
      .asserting { response =>
        response.code.code shouldBe 400
        response.body should include("Forbidden")
        mockPerms.verifyChecked(Action.Env.ApiKeyManage)
      }
  }

  "abortRotation" should "check Env.ApiKeyManage permission" in {
    val mockPerms  = MockPermissionChecks.allowing(Action.Env.ApiKeyManage)
    val apiKeyRepo = mock[ApiKeyRepo[ConnectionIO]]
    val auditRepo  = mock[AuditLogRepo[ConnectionIO]]

    (apiKeyRepo.abortRotation)
      .expects(testOrgId, testProjectId, testEnvId)
      .returning(connPure(Right(AbortRotationResult(true, false))))
      .once()

    (auditRepo.insert)
      .expects(*, *, *, *, *, *, *, *)
      .returning(connPure(auditEntryId(1)))
      .once()

    val endpoints = createEndpoints(apiKeyRepo, auditRepo, permissions = mockPerms)
    val backend   = TapirStubInterpreter(SttpBackendStub(implicitly[MonadError[IO]]))
      .whenServerEndpointRunLogic(endpoints.abortRotation)
      .backend()

    authedJsonRequest
      .post(uri"http://test/api/v1/orgs/1/projects/1/environments/1/api-keys/abort-rotation")
      .body("{}")
      .send(backend)
      .asserting { response =>
        response.code.code shouldBe 200
        mockPerms.verifyChecked(Action.Env.ApiKeyManage)
      }
  }

  it should "deny abort with only Project.Read permission" in {
    val mockPerms  = MockPermissionChecks.allowing(Action.Project.Read)
    val apiKeyRepo = mock[ApiKeyRepo[ConnectionIO]]

    val endpoints = createEndpoints(apiKeyRepo, permissions = mockPerms)
    val backend   = TapirStubInterpreter(SttpBackendStub(implicitly[MonadError[IO]]))
      .whenServerEndpointRunLogic(endpoints.abortRotation)
      .backend()

    authedJsonRequest
      .post(uri"http://test/api/v1/orgs/1/projects/1/environments/1/api-keys/abort-rotation")
      .body("{}")
      .send(backend)
      .asserting { response =>
        response.code.code shouldBe 400
        response.body should include("Forbidden")
        mockPerms.verifyChecked(Action.Env.ApiKeyManage)
      }
  }
}
