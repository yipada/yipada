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
import yipada.admin.auth.{Action, AuthenticatedUser, PermissionScope, PermissionService, ResolvedPermission}
import yipada.admin.db.{AuditLogRepo, EnvironmentRepo, ProjectRepo}
import yipada.admin.http.Codecs.given
import yipada.admin.http.endpoints.BaseEndpoints.ErrorResponse
import yipada.admin.model.{AuditAction, EntityType, EnvironmentData, FlagKeyStyle, Project, ProjectData}
import yipada.core.db.RepositoryError
import yipada.core.model.{EnvId, OrgId, ProjectId, UserId}
import yipada.test.TestSupport

class ProjectServerEndpointsTest
    extends AsyncFlatSpec
    with AsyncIOSpec
    with Matchers
    with AsyncMockFactory
    with TestSupport
    with DbSupport
    with ServerEndpointTestSupport {

  // Test-specific fixtures
  private val testProjectData = ProjectData("test-project", "#FF5733", FlagKeyStyle.Kebab)
  private val testProject     = Project(testProjectId, testProjectData)

  // Mock PermissionService that allows access to test project
  private val defaultProjectScope: PermissionScope.Project = PermissionScope.Project(testOrgId, testProjectId)
  private def mockPermissionService(
      permissions: Set[ResolvedPermission] = Set(
        ResolvedPermission(Action.Project.Read, defaultProjectScope)
      )
  ): PermissionService[IO] = new PermissionService[IO] {
    override def getPermissions(userId: UserId): IO[Set[ResolvedPermission]] =
      IO.pure(permissions)
    override def hasPermission(userId: UserId, action: Action, scope: PermissionScope): IO[Boolean] =
      IO.pure(permissions.exists(p => p.action == action && p.scope == scope))
    override def hasOrgAccess(userId: UserId, orgId: OrgId): IO[Boolean] =
      IO.pure(permissions.exists(_.scope match {
        case PermissionScope.Organization(o)      => o == orgId
        case PermissionScope.Project(o, _)        => o == orgId
        case PermissionScope.Environment(o, _, _) => o == orgId
      }))
    override def invalidateUser(userId: UserId): IO[Unit] = IO.unit
    override def invalidateAll: IO[Unit]                  = IO.unit
  }

  // Noop EnvironmentRepo for tests that don't exercise environment creation
  private val noopEnvRepo: EnvironmentRepo[ConnectionIO] = mock[EnvironmentRepo[ConnectionIO]]

  // Create ApiKeyServerEndpoints with mock repo that accepts any createInitialKey call
  private def stubApiKeyEndpoints: ApiKeyServerEndpoints[IO] = {
    val apiKeyRepo = mock[yipada.admin.db.ApiKeyRepo[ConnectionIO]]
    val auditRepo  = mock[AuditLogRepo[ConnectionIO]]
    (apiKeyRepo.createInitialKey)
      .expects(*, *, *, *)
      .returning(connPure(Right(apiKeyId(1))))
      .anyNumberOfTimes()
    (auditRepo.insert)
      .expects(*, *, *, *, *, *, *, *)
      .returning(connPure(auditEntryId(99)))
      .anyNumberOfTimes()
    new ApiKeyServerEndpoints[IO](
      apiKeyRepo,
      auditRepo,
      noopOutboxRepo,
      allowAllPermissions,
      authenticatedAs(testUser),
      testTransact,
    )
  }

  // Helper to create endpoints with mocked dependencies
  private def createEndpoints(
      projectRepo: ProjectRepo[ConnectionIO],
      auditRepo: AuditLogRepo[ConnectionIO] = mock[AuditLogRepo[ConnectionIO]],
      envRepo: EnvironmentRepo[ConnectionIO] = noopEnvRepo,
      apiKeyEndpoints: ApiKeyServerEndpoints[IO] = stubApiKeyEndpoints,
      permissions: PermissionChecks[IO] = allowAllPermissions,
      permissionService: PermissionService[IO] = mockPermissionService(),
      security: String => IO[Either[ErrorResponse, AuthenticatedUser]] = authenticatedAs(testUser),
  ): ProjectServerEndpoints[IO] =
    ProjectServerEndpoints(
      projectRepo,
      envRepo,
      auditRepo,
      noopOutboxRepo,
      apiKeyEndpoints,
      permissions,
      permissionService,
      security,
      testTransact,
    )

  // ==================== listProjects tests ====================

  "listProjects" should "return projects user has access to" in {
    val projectRepo = mock[ProjectRepo[ConnectionIO]]
    (projectRepo.list)
      .expects(testOrgId)
      .returning(connPure(List(testProject)))
      .once()

    val endpoints = createEndpoints(projectRepo)
    val backend   = TapirStubInterpreter(SttpBackendStub(implicitly[MonadError[IO]]))
      .whenServerEndpointRunLogic(endpoints.listProjects)
      .backend()

    authenticatedRequest
      .get(uri"http://test/api/v1/orgs/1/projects")
      .send(backend)
      .asserting { response =>
        response.code.code shouldBe 200
        val projects = decode[List[Project]](response.body)
        projects shouldBe Right(List(testProject))
      }
  }

  it should "filter out projects user has no access to" in {
    val projectRepo  = mock[ProjectRepo[ConnectionIO]]
    val otherProject = Project(projectId(2), ProjectData("other-project", "#0000FF", FlagKeyStyle.Kebab))

    (projectRepo.list)
      .expects(testOrgId)
      .returning(connPure(List(testProject, otherProject)))
      .once()

    // Only has access to testProject (projectId(1))
    val endpoints = createEndpoints(projectRepo)
    val backend   = TapirStubInterpreter(SttpBackendStub(implicitly[MonadError[IO]]))
      .whenServerEndpointRunLogic(endpoints.listProjects)
      .backend()

    authenticatedRequest
      .get(uri"http://test/api/v1/orgs/1/projects")
      .send(backend)
      .asserting { response =>
        response.code.code shouldBe 200
        val projects = decode[List[Project]](response.body)
        projects shouldBe Right(List(testProject))
      }
  }

  it should "return empty list when user has no project access" in {
    val projectRepo      = mock[ProjectRepo[ConnectionIO]]
    val emptyPermissions = mockPermissionService(Set.empty)

    (projectRepo.list)
      .expects(testOrgId)
      .returning(connPure(List(testProject)))
      .once()

    val endpoints = createEndpoints(projectRepo, permissionService = emptyPermissions)
    val backend   = TapirStubInterpreter(SttpBackendStub(implicitly[MonadError[IO]]))
      .whenServerEndpointRunLogic(endpoints.listProjects)
      .backend()

    authenticatedRequest
      .get(uri"http://test/api/v1/orgs/1/projects")
      .send(backend)
      .asserting { response =>
        response.code.code shouldBe 200
        val projects = decode[List[Project]](response.body)
        projects shouldBe Right(List.empty)
      }
  }

  // ==================== getProject tests ====================

  "getProject" should "return project when found" in {
    val projectRepo = mock[ProjectRepo[ConnectionIO]]
    (projectRepo.getById)
      .expects(testOrgId, testProjectId)
      .returning(connPure(Some(testProject)))
      .once()

    val endpoints = createEndpoints(projectRepo)
    val backend   = TapirStubInterpreter(SttpBackendStub(implicitly[MonadError[IO]]))
      .whenServerEndpointRunLogic(endpoints.getProject)
      .backend()

    authenticatedRequest
      .get(uri"http://test/api/v1/orgs/1/projects/1")
      .send(backend)
      .asserting { response =>
        response.code.code shouldBe 200
        val project = decode[Project](response.body)
        project shouldBe Right(testProject)
      }
  }

  it should "return 404 when project not found" in {
    val projectRepo = mock[ProjectRepo[ConnectionIO]]
    (projectRepo.getById)
      .expects(testOrgId, testProjectId)
      .returning(connPure(None))
      .once()

    val endpoints = createEndpoints(projectRepo)
    val backend   = TapirStubInterpreter(SttpBackendStub(implicitly[MonadError[IO]]))
      .whenServerEndpointRunLogic(endpoints.getProject)
      .backend()

    authenticatedRequest
      .get(uri"http://test/api/v1/orgs/1/projects/1")
      .send(backend)
      .asserting { response =>
        response.code.code shouldBe 400
        response.body should include("Not found")
      }
  }

  // ==================== createProject tests ====================

  "createProject" should "create project and return ID" in {
    val projectRepo = mock[ProjectRepo[ConnectionIO]]
    val auditRepo   = mock[AuditLogRepo[ConnectionIO]]

    (projectRepo.insert)
      .expects(testOrgId, testProjectData)
      .returning(connPure(Right(testProjectId)))
      .once()

    (auditRepo.insert)
      .expects(*, *, *, *, *, *, *, *)
      .returning(connPure(auditEntryId(1)))
      .once()

    val endpoints = createEndpoints(projectRepo, auditRepo)
    val backend   = TapirStubInterpreter(SttpBackendStub(implicitly[MonadError[IO]]))
      .whenServerEndpointRunLogic(endpoints.createProject)
      .backend()

    authedJsonRequest
      .post(uri"http://test/api/v1/orgs/1/projects")
      .body("""{"name":"test-project","color":"#FF5733"}""")
      .send(backend)
      .asserting { response =>
        response.code.code shouldBe 201
        response.body shouldBe "1"
      }
  }

  it should "return error when project name already exists" in {
    val projectRepo = mock[ProjectRepo[ConnectionIO]]

    (projectRepo.insert)
      .expects(testOrgId, testProjectData)
      .returning(connPure(Left(RepositoryError.UniqueConstraintViolation("duplicate"))))
      .once()

    val endpoints = createEndpoints(projectRepo)
    val backend   = TapirStubInterpreter(SttpBackendStub(implicitly[MonadError[IO]]))
      .whenServerEndpointRunLogic(endpoints.createProject)
      .backend()

    authedJsonRequest
      .post(uri"http://test/api/v1/orgs/1/projects")
      .body("""{"name":"test-project","color":"#FF5733"}""")
      .send(backend)
      .asserting { response =>
        response.code.code shouldBe 400
        response.body should include("already exists")
      }
  }

  // ==================== updateProject tests ====================

  "updateProject" should "update project successfully" in {
    val projectRepo = mock[ProjectRepo[ConnectionIO]]
    val auditRepo   = mock[AuditLogRepo[ConnectionIO]]
    val updatedData = ProjectData("updated-project", "#00FF00", FlagKeyStyle.Kebab)

    (projectRepo.getById)
      .expects(testOrgId, testProjectId)
      .returning(connPure(Some(testProject)))
      .once()

    (projectRepo.update)
      .expects(testOrgId, testProjectId, updatedData)
      .returning(connPure(Right(1)))
      .once()

    (auditRepo.insert)
      .expects(*, *, *, *, *, *, *, *)
      .returning(connPure(auditEntryId(1)))
      .once()

    val endpoints = createEndpoints(projectRepo, auditRepo)
    val backend   = TapirStubInterpreter(SttpBackendStub(implicitly[MonadError[IO]]))
      .whenServerEndpointRunLogic(endpoints.updateProject)
      .backend()

    authedJsonRequest
      .put(uri"http://test/api/v1/orgs/1/projects/1")
      .body("""{"name":"updated-project","color":"#00FF00"}""")
      .send(backend)
      .asserting { response =>
        response.code.code shouldBe 204
      }
  }

  it should "return error when updating to duplicate name" in {
    val projectRepo = mock[ProjectRepo[ConnectionIO]]
    val updatedData = ProjectData("duplicate-name", "#00FF00", FlagKeyStyle.Kebab)

    (projectRepo.getById)
      .expects(testOrgId, testProjectId)
      .returning(connPure(Some(testProject)))
      .once()

    (projectRepo.update)
      .expects(testOrgId, testProjectId, updatedData)
      .returning(connPure(Left(RepositoryError.UniqueConstraintViolation("duplicate"))))
      .once()

    val endpoints = createEndpoints(projectRepo)
    val backend   = TapirStubInterpreter(SttpBackendStub(implicitly[MonadError[IO]]))
      .whenServerEndpointRunLogic(endpoints.updateProject)
      .backend()

    authedJsonRequest
      .put(uri"http://test/api/v1/orgs/1/projects/1")
      .body("""{"name":"duplicate-name","color":"#00FF00"}""")
      .send(backend)
      .asserting { response =>
        response.code.code shouldBe 400
        response.body should include("already exists")
      }
  }

  // ==================== deleteProject tests ====================

  "deleteProject" should "delete project successfully" in {
    val projectRepo = mock[ProjectRepo[ConnectionIO]]
    val auditRepo   = mock[AuditLogRepo[ConnectionIO]]

    (projectRepo.getById)
      .expects(testOrgId, testProjectId)
      .returning(connPure(Some(testProject)))
      .once()

    (projectRepo.delete)
      .expects(testOrgId, testProjectId)
      .returning(connPure(true))
      .once()

    (auditRepo.insert)
      .expects(*, *, *, *, *, *, *, *)
      .returning(connPure(auditEntryId(1)))
      .once()

    val endpoints = createEndpoints(projectRepo, auditRepo)
    val backend   = TapirStubInterpreter(SttpBackendStub(implicitly[MonadError[IO]]))
      .whenServerEndpointRunLogic(endpoints.deleteProject)
      .backend()

    authenticatedRequest
      .delete(uri"http://test/api/v1/orgs/1/projects/1")
      .send(backend)
      .asserting { response =>
        response.code.code shouldBe 204
      }
  }

  it should "return 404 when project to delete not found" in {
    val projectRepo = mock[ProjectRepo[ConnectionIO]]

    (projectRepo.getById)
      .expects(testOrgId, testProjectId)
      .returning(connPure(None))
      .once()

    (projectRepo.delete)
      .expects(testOrgId, testProjectId)
      .returning(connPure(false))
      .once()

    val endpoints = createEndpoints(projectRepo)
    val backend   = TapirStubInterpreter(SttpBackendStub(implicitly[MonadError[IO]]))
      .whenServerEndpointRunLogic(endpoints.deleteProject)
      .backend()

    authenticatedRequest
      .delete(uri"http://test/api/v1/orgs/1/projects/1")
      .send(backend)
      .asserting { response =>
        response.code.code shouldBe 400
        response.body should include("Not found")
      }
  }

  // ==================== Permission verification tests ====================

  "getProject" should "check Project.Read permission" in {
    val mockPerms   = MockPermissionChecks.allowing(Action.Project.Read)
    val projectRepo = mock[ProjectRepo[ConnectionIO]]

    (projectRepo.getById)
      .expects(testOrgId, testProjectId)
      .returning(connPure(Some(testProject)))
      .once()

    val endpoints = createEndpoints(projectRepo, permissions = mockPerms)
    val backend   = TapirStubInterpreter(SttpBackendStub(implicitly[MonadError[IO]]))
      .whenServerEndpointRunLogic(endpoints.getProject)
      .backend()

    authenticatedRequest
      .get(uri"http://test/api/v1/orgs/1/projects/1")
      .send(backend)
      .asserting { response =>
        response.code.code shouldBe 200
        mockPerms.verifyChecked(Action.Project.Read)
      }
  }

  "createProject" should "check Org.ProjectCreate permission" in {
    val mockPerms   = MockPermissionChecks.allowing(Action.Org.ProjectCreate)
    val projectRepo = mock[ProjectRepo[ConnectionIO]]
    val auditRepo   = mock[AuditLogRepo[ConnectionIO]]

    (projectRepo.insert)
      .expects(testOrgId, testProjectData)
      .returning(connPure(Right(testProjectId)))
      .once()

    (auditRepo.insert)
      .expects(*, *, *, *, *, *, *, *)
      .returning(connPure(auditEntryId(1)))
      .once()

    val endpoints = createEndpoints(projectRepo, auditRepo, permissions = mockPerms)
    val backend   = TapirStubInterpreter(SttpBackendStub(implicitly[MonadError[IO]]))
      .whenServerEndpointRunLogic(endpoints.createProject)
      .backend()

    authedJsonRequest
      .post(uri"http://test/api/v1/orgs/1/projects")
      .body("""{"name":"test-project","color":"#FF5733"}""")
      .send(backend)
      .asserting { response =>
        response.code.code shouldBe 201
        mockPerms.verifyChecked(Action.Org.ProjectCreate)
      }
  }

  "updateProject" should "check Project.Manage permission" in {
    val mockPerms   = MockPermissionChecks.allowing(Action.Project.Manage)
    val projectRepo = mock[ProjectRepo[ConnectionIO]]
    val auditRepo   = mock[AuditLogRepo[ConnectionIO]]
    val updatedData = ProjectData("updated-project", "#00FF00", FlagKeyStyle.Kebab)

    (projectRepo.getById)
      .expects(testOrgId, testProjectId)
      .returning(connPure(Some(testProject)))
      .once()

    (projectRepo.update)
      .expects(testOrgId, testProjectId, updatedData)
      .returning(connPure(Right(1)))
      .once()

    (auditRepo.insert)
      .expects(*, *, *, *, *, *, *, *)
      .returning(connPure(auditEntryId(1)))
      .once()

    val endpoints = createEndpoints(projectRepo, auditRepo, permissions = mockPerms)
    val backend   = TapirStubInterpreter(SttpBackendStub(implicitly[MonadError[IO]]))
      .whenServerEndpointRunLogic(endpoints.updateProject)
      .backend()

    authedJsonRequest
      .put(uri"http://test/api/v1/orgs/1/projects/1")
      .body("""{"name":"updated-project","color":"#00FF00"}""")
      .send(backend)
      .asserting { response =>
        response.code.code shouldBe 204
        mockPerms.verifyChecked(Action.Project.Manage)
      }
  }

  it should "deny with only Project.Read permission" in {
    val mockPerms   = MockPermissionChecks.allowing(Action.Project.Read)
    val projectRepo = mock[ProjectRepo[ConnectionIO]]

    val endpoints = createEndpoints(projectRepo, permissions = mockPerms)
    val backend   = TapirStubInterpreter(SttpBackendStub(implicitly[MonadError[IO]]))
      .whenServerEndpointRunLogic(endpoints.updateProject)
      .backend()

    authedJsonRequest
      .put(uri"http://test/api/v1/orgs/1/projects/1")
      .body("""{"name":"updated-project","color":"#00FF00"}""")
      .send(backend)
      .asserting { response =>
        response.code.code shouldBe 400
        response.body should include("Forbidden")
        mockPerms.verifyChecked(Action.Project.Manage)
      }
  }

  "deleteProject" should "check Project.Manage permission" in {
    val mockPerms   = MockPermissionChecks.allowing(Action.Project.Manage)
    val projectRepo = mock[ProjectRepo[ConnectionIO]]
    val auditRepo   = mock[AuditLogRepo[ConnectionIO]]

    (projectRepo.getById)
      .expects(testOrgId, testProjectId)
      .returning(connPure(Some(testProject)))
      .once()

    (projectRepo.delete)
      .expects(testOrgId, testProjectId)
      .returning(connPure(true))
      .once()

    (auditRepo.insert)
      .expects(*, *, *, *, *, *, *, *)
      .returning(connPure(auditEntryId(1)))
      .once()

    val endpoints = createEndpoints(projectRepo, auditRepo, permissions = mockPerms)
    val backend   = TapirStubInterpreter(SttpBackendStub(implicitly[MonadError[IO]]))
      .whenServerEndpointRunLogic(endpoints.deleteProject)
      .backend()

    authenticatedRequest
      .delete(uri"http://test/api/v1/orgs/1/projects/1")
      .send(backend)
      .asserting { response =>
        response.code.code shouldBe 204
        mockPerms.verifyChecked(Action.Project.Manage)
      }
  }

  // ==================== createProject with environments tests ====================

  "createProject" should "create project with environments atomically" in {
    val projectRepo = mock[ProjectRepo[ConnectionIO]]
    val envRepo     = mock[EnvironmentRepo[ConnectionIO]]
    val auditRepo   = mock[AuditLogRepo[ConnectionIO]]

    (projectRepo.insert)
      .expects(testOrgId, testProjectData)
      .returning(connPure(Right(testProjectId)))
      .once()

    val env1 = EnvironmentData("Development", None, "#12b76a", 0)
    val env2 = EnvironmentData("Production", None, "#f43f5e", 1)

    (envRepo.insert)
      .expects(testOrgId, testProjectId, env1)
      .returning(connPure(Right(envId(1))))
      .once()

    (envRepo.insert)
      .expects(testOrgId, testProjectId, env2)
      .returning(connPure(Right(envId(2))))
      .once()

    // 1 audit for project + 2 audits for environments
    (auditRepo.insert)
      .expects(*, *, *, *, *, *, *, *)
      .returning(connPure(auditEntryId(1)))
      .repeat(3)

    val endpoints = createEndpoints(projectRepo, auditRepo, envRepo)
    val backend   = TapirStubInterpreter(SttpBackendStub(implicitly[MonadError[IO]]))
      .whenServerEndpointRunLogic(endpoints.createProject)
      .backend()

    authedJsonRequest
      .post(uri"http://test/api/v1/orgs/1/projects")
      .body(
        """{"name":"test-project","color":"#FF5733","environments":[{"name":"Development","color":"#12b76a","sortOrder":0},{"name":"Production","color":"#f43f5e","sortOrder":1}]}"""
      )
      .send(backend)
      .asserting { response =>
        response.code.code shouldBe 201
        response.body shouldBe "1"
      }
  }
}
