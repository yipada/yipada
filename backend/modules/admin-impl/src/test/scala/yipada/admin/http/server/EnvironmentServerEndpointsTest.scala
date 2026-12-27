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
import yipada.admin.db.{ApiKeyRepo, AuditLogRepo, EnvironmentRepo}
import yipada.admin.http.Codecs.given
import yipada.admin.http.endpoints.BaseEndpoints.ErrorResponse
import yipada.admin.model.{AuditAction, EntityType, Environment, EnvironmentData}
import yipada.core.db.RepositoryError
import yipada.core.model.{OrgId, ProjectId, UserId}
import yipada.test.TestSupport

class EnvironmentServerEndpointsTest
    extends AsyncFlatSpec
    with AsyncIOSpec
    with Matchers
    with AsyncMockFactory
    with TestSupport
    with DbSupport
    with ServerEndpointTestSupport {

  // Test-specific fixtures
  private val testEnvData = EnvironmentData("production", Some("Production environment"), "#00FF00", 1)
  private val testEnv     = Environment(testEnvId, testEnvData)

  // Create a mock ApiKeyServerEndpoints for tests that don't need to verify API key creation
  private def createMockApiKeyEndpoints(
      apiKeyRepo: ApiKeyRepo[ConnectionIO] = mock[ApiKeyRepo[ConnectionIO]],
      auditRepo: AuditLogRepo[ConnectionIO] = mock[AuditLogRepo[ConnectionIO]],
      permissions: PermissionChecks[IO] = allowAllPermissions,
      security: String => IO[Either[ErrorResponse, AuthenticatedUser]] = authenticatedAs(testUser),
  ): ApiKeyServerEndpoints[IO] =
    ApiKeyServerEndpoints(apiKeyRepo, auditRepo, noopOutboxRepo, permissions, security, testTransact)

  // Helper to create endpoints with mocked dependencies
  private def createEndpoints(
      envRepo: EnvironmentRepo[ConnectionIO],
      auditRepo: AuditLogRepo[ConnectionIO] = mock[AuditLogRepo[ConnectionIO]],
      apiKeyEndpoints: ApiKeyServerEndpoints[IO] = createMockApiKeyEndpoints(),
      permissions: PermissionChecks[IO] = allowAllPermissions,
      security: String => IO[Either[ErrorResponse, AuthenticatedUser]] = authenticatedAs(testUser),
  ): EnvironmentServerEndpoints[IO] =
    EnvironmentServerEndpoints(
      envRepo,
      auditRepo,
      noopOutboxRepo,
      apiKeyEndpoints,
      permissions,
      security,
      testTransact,
    )

  // ==================== listEnvironments tests ====================

  "listEnvironments" should "return environments for valid project" in {
    val envRepo = mock[EnvironmentRepo[ConnectionIO]]
    (envRepo.listByProjectId)
      .expects(testOrgId, testProjectId)
      .returning(connPure(List(testEnv)))
      .once()

    val endpoints = createEndpoints(envRepo)
    val backend   = TapirStubInterpreter(SttpBackendStub(implicitly[MonadError[IO]]))
      .whenServerEndpointRunLogic(endpoints.listEnvironments)
      .backend()

    authenticatedRequest
      .get(uri"http://test/api/v1/orgs/1/projects/1/environments")
      .send(backend)
      .asserting { response =>
        response.code.code shouldBe 200
        val envs = decode[List[Environment]](response.body)
        envs shouldBe Right(List(testEnv))
      }
  }

  it should "return empty list when no environments exist" in {
    val envRepo = mock[EnvironmentRepo[ConnectionIO]]
    (envRepo.listByProjectId)
      .expects(testOrgId, testProjectId)
      .returning(connPure(List.empty))
      .once()

    val endpoints = createEndpoints(envRepo)
    val backend   = TapirStubInterpreter(SttpBackendStub(implicitly[MonadError[IO]]))
      .whenServerEndpointRunLogic(endpoints.listEnvironments)
      .backend()

    authenticatedRequest
      .get(uri"http://test/api/v1/orgs/1/projects/1/environments")
      .send(backend)
      .asserting { response =>
        response.code.code shouldBe 200
        val envs = decode[List[Environment]](response.body)
        envs shouldBe Right(List.empty)
      }
  }

  // ==================== getEnvironment tests ====================

  "getEnvironment" should "return environment when found" in {
    val envRepo = mock[EnvironmentRepo[ConnectionIO]]
    (envRepo.getById)
      .expects(testOrgId, testProjectId, testEnvId)
      .returning(connPure(Some(testEnv)))
      .once()

    val endpoints = createEndpoints(envRepo)
    val backend   = TapirStubInterpreter(SttpBackendStub(implicitly[MonadError[IO]]))
      .whenServerEndpointRunLogic(endpoints.getEnvironment)
      .backend()

    authenticatedRequest
      .get(uri"http://test/api/v1/orgs/1/projects/1/environments/1")
      .send(backend)
      .asserting { response =>
        response.code.code shouldBe 200
        val env = decode[Environment](response.body)
        env shouldBe Right(testEnv)
      }
  }

  it should "return 404 when environment not found" in {
    val envRepo = mock[EnvironmentRepo[ConnectionIO]]
    (envRepo.getById)
      .expects(testOrgId, testProjectId, testEnvId)
      .returning(connPure(None))
      .once()

    val endpoints = createEndpoints(envRepo)
    val backend   = TapirStubInterpreter(SttpBackendStub(implicitly[MonadError[IO]]))
      .whenServerEndpointRunLogic(endpoints.getEnvironment)
      .backend()

    authenticatedRequest
      .get(uri"http://test/api/v1/orgs/1/projects/1/environments/1")
      .send(backend)
      .asserting { response =>
        response.code.code shouldBe 400
        response.body should include("Not found")
      }
  }

  // ==================== createEnvironment tests ====================

  "createEnvironment" should "create environment and return ID" in {
    val envRepo    = mock[EnvironmentRepo[ConnectionIO]]
    val auditRepo  = mock[AuditLogRepo[ConnectionIO]]
    val apiKeyRepo = mock[ApiKeyRepo[ConnectionIO]]
    val envData    = EnvironmentData("staging", Some("Staging environment"), "#FFFF00")

    (envRepo.insert)
      .expects(testOrgId, testProjectId, envData)
      .returning(connPure(Right(testEnvId)))
      .once()

    // Audit log for environment creation
    (auditRepo.insert)
      .expects(*, *, *, *, *, *, *, *)
      .returning(connPure(auditEntryId(1)))
      .twice() // Once for env, once for API key

    // Auto-created API key
    (apiKeyRepo.createInitialKey)
      .expects(testOrgId, testProjectId, testEnvId, *)
      .returning(connPure(Right(apiKeyId(1))))
      .once()

    val apiKeyEndpoints = createMockApiKeyEndpoints(apiKeyRepo, auditRepo)
    val endpoints       = createEndpoints(envRepo, auditRepo, apiKeyEndpoints)
    val backend         = TapirStubInterpreter(SttpBackendStub(implicitly[MonadError[IO]]))
      .whenServerEndpointRunLogic(endpoints.createEnvironment)
      .backend()

    authedJsonRequest
      .post(uri"http://test/api/v1/orgs/1/projects/1/environments")
      .body("""{"name":"staging","description":"Staging environment","color":"#FFFF00"}""")
      .send(backend)
      .asserting { response =>
        response.code.code shouldBe 201
        response.body shouldBe "1"
      }
  }

  it should "return error when environment name already exists" in {
    val envRepo = mock[EnvironmentRepo[ConnectionIO]]
    val envData = EnvironmentData("production", None, "#FF0000")

    (envRepo.insert)
      .expects(testOrgId, testProjectId, envData)
      .returning(connPure(Left(RepositoryError.UniqueConstraintViolation("duplicate"))))
      .once()

    val endpoints = createEndpoints(envRepo)
    val backend   = TapirStubInterpreter(SttpBackendStub(implicitly[MonadError[IO]]))
      .whenServerEndpointRunLogic(endpoints.createEnvironment)
      .backend()

    authedJsonRequest
      .post(uri"http://test/api/v1/orgs/1/projects/1/environments")
      .body("""{"name":"production","color":"#FF0000"}""")
      .send(backend)
      .asserting { response =>
        response.code.code shouldBe 400
        response.body should include("already exists")
      }
  }

  // ==================== updateEnvironment tests ====================

  "updateEnvironment" should "update environment successfully" in {
    val envRepo    = mock[EnvironmentRepo[ConnectionIO]]
    val auditRepo  = mock[AuditLogRepo[ConnectionIO]]
    val updateData = EnvironmentData("prod", Some("Updated production"), "#00FF00")

    (envRepo.getById)
      .expects(testOrgId, testProjectId, testEnvId)
      .returning(connPure(Some(testEnv)))
      .once()

    (envRepo.update)
      .expects(testOrgId, testProjectId, testEnvId, updateData)
      .returning(connPure(Right(1)))
      .once()

    (auditRepo.insert)
      .expects(*, *, *, *, *, *, *, *)
      .returning(connPure(auditEntryId(1)))
      .once()

    val endpoints = createEndpoints(envRepo, auditRepo)
    val backend   = TapirStubInterpreter(SttpBackendStub(implicitly[MonadError[IO]]))
      .whenServerEndpointRunLogic(endpoints.updateEnvironment)
      .backend()

    authedJsonRequest
      .put(uri"http://test/api/v1/orgs/1/projects/1/environments/1")
      .body("""{"name":"prod","description":"Updated production","color":"#00FF00"}""")
      .send(backend)
      .asserting { response =>
        response.code.code shouldBe 204
      }
  }

  // ==================== deleteEnvironment tests ====================

  "deleteEnvironment" should "delete environment successfully" in {
    val envRepo   = mock[EnvironmentRepo[ConnectionIO]]
    val auditRepo = mock[AuditLogRepo[ConnectionIO]]

    (envRepo.getById)
      .expects(testOrgId, testProjectId, testEnvId)
      .returning(connPure(Some(testEnv)))
      .once()

    (envRepo.delete)
      .expects(testOrgId, testProjectId, testEnvId)
      .returning(connPure(true))
      .once()

    (auditRepo.insert)
      .expects(*, *, *, *, *, *, *, *)
      .returning(connPure(auditEntryId(1)))
      .once()

    val endpoints = createEndpoints(envRepo, auditRepo)
    val backend   = TapirStubInterpreter(SttpBackendStub(implicitly[MonadError[IO]]))
      .whenServerEndpointRunLogic(endpoints.deleteEnvironment)
      .backend()

    authenticatedRequest
      .delete(uri"http://test/api/v1/orgs/1/projects/1/environments/1")
      .send(backend)
      .asserting { response =>
        response.code.code shouldBe 204
      }
  }

  it should "return 404 when environment to delete not found" in {
    val envRepo = mock[EnvironmentRepo[ConnectionIO]]

    (envRepo.getById)
      .expects(testOrgId, testProjectId, testEnvId)
      .returning(connPure(None))
      .once()

    (envRepo.delete)
      .expects(testOrgId, testProjectId, testEnvId)
      .returning(connPure(false))
      .once()

    val endpoints = createEndpoints(envRepo)
    val backend   = TapirStubInterpreter(SttpBackendStub(implicitly[MonadError[IO]]))
      .whenServerEndpointRunLogic(endpoints.deleteEnvironment)
      .backend()

    authenticatedRequest
      .delete(uri"http://test/api/v1/orgs/1/projects/1/environments/1")
      .send(backend)
      .asserting { response =>
        response.code.code shouldBe 400
        response.body should include("Not found")
      }
  }

  // ==================== reorderEnvironments tests ====================

  "reorderEnvironments" should "reorder environments successfully" in {
    val envRepo = mock[EnvironmentRepo[ConnectionIO]]

    (envRepo.reorder)
      .expects(testOrgId, testProjectId, List(envId(2), envId(1), envId(3)))
      .returning(connPure(3))
      .once()

    val endpoints = createEndpoints(envRepo)
    val backend   = TapirStubInterpreter(SttpBackendStub(implicitly[MonadError[IO]]))
      .whenServerEndpointRunLogic(endpoints.reorderEnvironments)
      .backend()

    authedJsonRequest
      .put(uri"http://test/api/v1/orgs/1/projects/1/environments/reorder")
      .body("[2,1,3]")
      .send(backend)
      .asserting { response =>
        response.code.code shouldBe 204
      }
  }

  // ==================== Permission verification tests ====================

  "listEnvironments" should "check Project.Read permission" in {
    val mockPerms = MockPermissionChecks.allowing(Action.Project.Read)
    val envRepo   = mock[EnvironmentRepo[ConnectionIO]]
    (envRepo.listByProjectId)
      .expects(testOrgId, testProjectId)
      .returning(connPure(List.empty))
      .once()

    val endpoints = createEndpoints(envRepo, permissions = mockPerms)
    val backend   = TapirStubInterpreter(SttpBackendStub(implicitly[MonadError[IO]]))
      .whenServerEndpointRunLogic(endpoints.listEnvironments)
      .backend()

    authenticatedRequest
      .get(uri"http://test/api/v1/orgs/1/projects/1/environments")
      .send(backend)
      .asserting { response =>
        response.code.code shouldBe 200
        mockPerms.verifyChecked(Action.Project.Read)
      }
  }

  "createEnvironment" should "check Project.EnvCreate permission" in {
    val mockPerms  = MockPermissionChecks.allowing(Action.Project.EnvCreate, Action.Env.ApiKeyManage)
    val envRepo    = mock[EnvironmentRepo[ConnectionIO]]
    val auditRepo  = mock[AuditLogRepo[ConnectionIO]]
    val apiKeyRepo = mock[ApiKeyRepo[ConnectionIO]]
    val envData    = EnvironmentData("staging", None, "#FFFF00")

    (envRepo.insert)
      .expects(testOrgId, testProjectId, envData)
      .returning(connPure(Right(testEnvId)))
      .once()

    (auditRepo.insert)
      .expects(*, *, *, *, *, *, *, *)
      .returning(connPure(auditEntryId(1)))
      .twice() // Once for env, once for API key

    (apiKeyRepo.createInitialKey)
      .expects(testOrgId, testProjectId, testEnvId, *)
      .returning(connPure(Right(apiKeyId(1))))
      .once()

    val apiKeyEndpoints = createMockApiKeyEndpoints(apiKeyRepo, auditRepo, mockPerms)
    val endpoints       = createEndpoints(envRepo, auditRepo, apiKeyEndpoints, permissions = mockPerms)
    val backend         = TapirStubInterpreter(SttpBackendStub(implicitly[MonadError[IO]]))
      .whenServerEndpointRunLogic(endpoints.createEnvironment)
      .backend()

    authedJsonRequest
      .post(uri"http://test/api/v1/orgs/1/projects/1/environments")
      .body("""{"name":"staging","color":"#FFFF00"}""")
      .send(backend)
      .asserting { response =>
        response.code.code shouldBe 201
        mockPerms.verifyChecked(Action.Project.EnvCreate)
      }
  }

  "updateEnvironment" should "check Env.Manage permission" in {
    val mockPerms  = MockPermissionChecks.allowing(Action.Env.Manage)
    val envRepo    = mock[EnvironmentRepo[ConnectionIO]]
    val auditRepo  = mock[AuditLogRepo[ConnectionIO]]
    val updateData = EnvironmentData("prod", None, "#00FF00")

    (envRepo.getById)
      .expects(testOrgId, testProjectId, testEnvId)
      .returning(connPure(Some(testEnv)))
      .once()

    (envRepo.update)
      .expects(testOrgId, testProjectId, testEnvId, updateData)
      .returning(connPure(Right(1)))
      .once()

    (auditRepo.insert)
      .expects(*, *, *, *, *, *, *, *)
      .returning(connPure(auditEntryId(1)))
      .once()

    val endpoints = createEndpoints(envRepo, auditRepo, permissions = mockPerms)
    val backend   = TapirStubInterpreter(SttpBackendStub(implicitly[MonadError[IO]]))
      .whenServerEndpointRunLogic(endpoints.updateEnvironment)
      .backend()

    authedJsonRequest
      .put(uri"http://test/api/v1/orgs/1/projects/1/environments/1")
      .body("""{"name":"prod","color":"#00FF00"}""")
      .send(backend)
      .asserting { response =>
        response.code.code shouldBe 204
        mockPerms.verifyChecked(Action.Env.Manage)
      }
  }

  it should "deny with only Project.Read permission" in {
    val mockPerms = MockPermissionChecks.allowing(Action.Project.Read)
    val envRepo   = mock[EnvironmentRepo[ConnectionIO]]

    val endpoints = createEndpoints(envRepo, permissions = mockPerms)
    val backend   = TapirStubInterpreter(SttpBackendStub(implicitly[MonadError[IO]]))
      .whenServerEndpointRunLogic(endpoints.updateEnvironment)
      .backend()

    authedJsonRequest
      .put(uri"http://test/api/v1/orgs/1/projects/1/environments/1")
      .body("""{"name":"prod","color":"#00FF00"}""")
      .send(backend)
      .asserting { response =>
        response.code.code shouldBe 400
        response.body should include("Forbidden")
        mockPerms.verifyChecked(Action.Env.Manage)
      }
  }

  "deleteEnvironment" should "check Env.Manage permission" in {
    val mockPerms = MockPermissionChecks.allowing(Action.Env.Manage)
    val envRepo   = mock[EnvironmentRepo[ConnectionIO]]
    val auditRepo = mock[AuditLogRepo[ConnectionIO]]

    (envRepo.getById)
      .expects(testOrgId, testProjectId, testEnvId)
      .returning(connPure(Some(testEnv)))
      .once()

    (envRepo.delete)
      .expects(testOrgId, testProjectId, testEnvId)
      .returning(connPure(true))
      .once()

    (auditRepo.insert)
      .expects(*, *, *, *, *, *, *, *)
      .returning(connPure(auditEntryId(1)))
      .once()

    val endpoints = createEndpoints(envRepo, auditRepo, permissions = mockPerms)
    val backend   = TapirStubInterpreter(SttpBackendStub(implicitly[MonadError[IO]]))
      .whenServerEndpointRunLogic(endpoints.deleteEnvironment)
      .backend()

    authenticatedRequest
      .delete(uri"http://test/api/v1/orgs/1/projects/1/environments/1")
      .send(backend)
      .asserting { response =>
        response.code.code shouldBe 204
        mockPerms.verifyChecked(Action.Env.Manage)
      }
  }

  "reorderEnvironments" should "check Project.Manage permission" in {
    val mockPerms = MockPermissionChecks.allowing(Action.Project.Manage)
    val envRepo   = mock[EnvironmentRepo[ConnectionIO]]

    (envRepo.reorder)
      .expects(testOrgId, testProjectId, List(envId(2), envId(1)))
      .returning(connPure(2))
      .once()

    val endpoints = createEndpoints(envRepo, permissions = mockPerms)
    val backend   = TapirStubInterpreter(SttpBackendStub(implicitly[MonadError[IO]]))
      .whenServerEndpointRunLogic(endpoints.reorderEnvironments)
      .backend()

    authedJsonRequest
      .put(uri"http://test/api/v1/orgs/1/projects/1/environments/reorder")
      .body("[2,1]")
      .send(backend)
      .asserting { response =>
        response.code.code shouldBe 204
        mockPerms.verifyChecked(Action.Project.Manage)
      }
  }
}
