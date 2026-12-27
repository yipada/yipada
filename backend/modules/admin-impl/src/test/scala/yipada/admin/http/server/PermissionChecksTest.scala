package yipada.admin.http.server

import cats.effect.IO
import cats.effect.testing.scalatest.AsyncIOSpec
import org.scalatest.flatspec.AsyncFlatSpec
import org.scalatest.matchers.should.Matchers
import yipada.admin.auth.{Action, AuthenticatedUser, PermissionScope, PermissionService, ResolvedPermission}
import yipada.admin.http.endpoints.BaseEndpoints.ErrorResponse
import yipada.admin.model.AuthMethod
import yipada.core.model.{EnvId, OrgId, ProjectId, UserId}
import yipada.test.TestSupport

class PermissionChecksTest extends AsyncFlatSpec with AsyncIOSpec with Matchers with TestSupport {

  // Test fixtures
  private val testUser: AuthenticatedUser =
    AuthenticatedUser(userId(1), None, "test@example.com", "Test", "User", AuthMethod.Password)
  private val testOrgId: OrgId          = orgId(1)
  private val otherOrgId: OrgId         = orgId(2)
  private val testProjectId: ProjectId  = projectId(1)
  private val otherProjectId: ProjectId = projectId(2)
  private val testEnvId: EnvId          = envId(1)

  // Mock ScopeVerifier that tracks verification calls
  class MockScopeVerifier(
      projectOrgMap: Map[ProjectId, OrgId] = Map.empty,
      envProjectMap: Map[EnvId, ProjectId] = Map.empty,
  ) extends ScopeVerifier[IO] {
    var projectVerifications: List[(OrgId, ProjectId)]    = List.empty
    var envVerifications: List[(OrgId, ProjectId, EnvId)] = List.empty

    override def verifyProjectInOrg(orgId: OrgId, projectId: ProjectId): IO[Boolean] = IO {
      projectVerifications = projectVerifications :+ (orgId, projectId)
      projectOrgMap.get(projectId).contains(orgId)
    }

    override def verifyEnvInOrgAndProject(orgId: OrgId, projectId: ProjectId, envId: EnvId): IO[Boolean] = IO {
      envVerifications = envVerifications :+ (orgId, projectId, envId)
      // Verify full hierarchy: env belongs to project which belongs to org
      val projectBelongsToOrg = projectOrgMap.get(projectId).contains(orgId)
      val envBelongsToProject = envProjectMap.get(envId).contains(projectId)
      projectBelongsToOrg && envBelongsToProject
    }
  }

  // Mock PermissionService that can be configured
  class MockPermissionService(
      allowedScopes: Set[PermissionScope] = Set.empty,
      hasOrgAccessResult: Boolean = true,
  ) extends PermissionService[IO] {
    var permissionChecks: List[(UserId, Action, PermissionScope)] = List.empty

    override def getPermissions(userId: UserId): IO[Set[ResolvedPermission]] = IO.pure(Set.empty)

    override def hasPermission(userId: UserId, action: Action, scope: PermissionScope): IO[Boolean] = IO {
      permissionChecks = permissionChecks :+ (userId, action, scope)
      allowedScopes.contains(scope)
    }

    override def hasOrgAccess(userId: UserId, orgId: OrgId): IO[Boolean] = IO.pure(hasOrgAccessResult)

    override def invalidateUser(userId: UserId): IO[Unit] = IO.unit
    override def invalidateAll: IO[Unit]                  = IO.unit
  }

  // Helper to run permission check and get result
  private def runCheck[A](result: IO[Either[ErrorResponse, A]]): IO[Either[String, A]] =
    result.map(_.left.map(_.message))

  // ==================== requireProjectPermission tests ====================

  "requireProjectPermission" should "return NotFound when project doesn't belong to org" in {
    val scopeVerifier = new MockScopeVerifier(
      projectOrgMap = Map(testProjectId -> otherOrgId) // project belongs to different org
    )
    val permissionService = new MockPermissionService()
    val permissionChecks  = new PermissionChecks[IO](permissionService, scopeVerifier)

    runCheck(
      permissionChecks.requireProjectPermission(testUser, testOrgId, testProjectId)(Action.Project.Read) {
        IO.pure(Right("success"))
      }
    ).asserting { result =>
      result shouldBe Left("Not found")
      // Scope verification should have been called
      scopeVerifier.projectVerifications should contain((testOrgId, testProjectId))
      // Permission service should NOT have been called (short-circuit)
      permissionService.permissionChecks shouldBe empty
    }
  }

  it should "return NotFound when project doesn't exist" in {
    val scopeVerifier     = new MockScopeVerifier(projectOrgMap = Map.empty) // project doesn't exist
    val permissionService = new MockPermissionService()
    val permissionChecks  = new PermissionChecks[IO](permissionService, scopeVerifier)

    runCheck(
      permissionChecks.requireProjectPermission(testUser, testOrgId, testProjectId)(Action.Project.Read) {
        IO.pure(Right("success"))
      }
    ).asserting { result =>
      result shouldBe Left("Not found")
      permissionService.permissionChecks shouldBe empty
    }
  }

  it should "return Allowed when project belongs to org and user has permission" in {
    val projectScope  = PermissionScope.Project(testOrgId, testProjectId)
    val scopeVerifier = new MockScopeVerifier(
      projectOrgMap = Map(testProjectId -> testOrgId)
    )
    val permissionService = new MockPermissionService(allowedScopes = Set(projectScope))
    val permissionChecks  = new PermissionChecks[IO](permissionService, scopeVerifier)

    runCheck(
      permissionChecks.requireProjectPermission(testUser, testOrgId, testProjectId)(Action.Project.Read) {
        IO.pure(Right("success"))
      }
    ).asserting { result =>
      result shouldBe Right("success")
      scopeVerifier.projectVerifications should contain((testOrgId, testProjectId))
    }
  }

  it should "return Forbidden when project belongs to org but user lacks permission" in {
    val scopeVerifier = new MockScopeVerifier(
      projectOrgMap = Map(testProjectId -> testOrgId)
    )
    val permissionService = new MockPermissionService(allowedScopes = Set.empty) // no permissions
    val permissionChecks  = new PermissionChecks[IO](permissionService, scopeVerifier)

    runCheck(
      permissionChecks.requireProjectPermission(testUser, testOrgId, testProjectId)(Action.Project.Read) {
        IO.pure(Right("success"))
      }
    ).asserting { result =>
      result shouldBe Left("Forbidden")
      // Both scope verification and permission check should have been called
      scopeVerifier.projectVerifications should contain((testOrgId, testProjectId))
      permissionService.permissionChecks should not be empty
    }
  }

  it should "verify scope BEFORE checking permissions" in {
    var scopeVerifiedFirst     = false
    var permissionCheckedFirst = false

    val scopeVerifier = new ScopeVerifier[IO] {
      override def verifyProjectInOrg(orgId: OrgId, projectId: ProjectId): IO[Boolean] = IO {
        if (permissionCheckedFirst) scopeVerifiedFirst = false
        else scopeVerifiedFirst = true
        false // fail verification
      }
      override def verifyEnvInOrgAndProject(orgId: OrgId, projectId: ProjectId, envId: EnvId): IO[Boolean] =
        IO.pure(false)
    }

    val permissionService = new PermissionService[IO] {
      override def getPermissions(userId: UserId): IO[Set[ResolvedPermission]] = IO.pure(Set.empty)
      override def hasPermission(userId: UserId, action: Action, scope: PermissionScope): IO[Boolean] = IO {
        if (!scopeVerifiedFirst) permissionCheckedFirst = true
        true
      }
      override def hasOrgAccess(userId: UserId, orgId: OrgId): IO[Boolean] = IO {
        if (!scopeVerifiedFirst) permissionCheckedFirst = true
        true
      }
      override def invalidateUser(userId: UserId): IO[Unit] = IO.unit
      override def invalidateAll: IO[Unit]                  = IO.unit
    }

    val permissionChecks = new PermissionChecks[IO](permissionService, scopeVerifier)

    runCheck(
      permissionChecks.requireProjectPermission(testUser, testOrgId, testProjectId)(Action.Project.Read) {
        IO.pure(Right("success"))
      }
    ).asserting { _ =>
      scopeVerifiedFirst shouldBe true
      permissionCheckedFirst shouldBe false
    }
  }

  // ==================== requireEnvPermission tests ====================

  "requireEnvPermission" should "return NotFound when project doesn't belong to org" in {
    val scopeVerifier = new MockScopeVerifier(
      projectOrgMap = Map(testProjectId -> otherOrgId), // project belongs to different org
      envProjectMap = Map(testEnvId -> testProjectId),
    )
    val permissionService = new MockPermissionService()
    val permissionChecks  = new PermissionChecks[IO](permissionService, scopeVerifier)

    runCheck(
      permissionChecks.requireEnvPermission(testUser, testOrgId, testProjectId, testEnvId)(Action.Env.Manage) {
        IO.pure(Right("success"))
      }
    ).asserting { result =>
      result shouldBe Left("Not found")
      permissionService.permissionChecks shouldBe empty
    }
  }

  it should "return NotFound when env doesn't belong to project" in {
    val scopeVerifier = new MockScopeVerifier(
      projectOrgMap = Map(testProjectId -> testOrgId),
      envProjectMap = Map(testEnvId -> otherProjectId), // env belongs to different project
    )
    val permissionService = new MockPermissionService()
    val permissionChecks  = new PermissionChecks[IO](permissionService, scopeVerifier)

    runCheck(
      permissionChecks.requireEnvPermission(testUser, testOrgId, testProjectId, testEnvId)(Action.Env.Manage) {
        IO.pure(Right("success"))
      }
    ).asserting { result =>
      result shouldBe Left("Not found")
      permissionService.permissionChecks shouldBe empty
    }
  }

  it should "return NotFound when env doesn't exist" in {
    val scopeVerifier = new MockScopeVerifier(
      projectOrgMap = Map(testProjectId -> testOrgId),
      envProjectMap = Map.empty, // env doesn't exist
    )
    val permissionService = new MockPermissionService()
    val permissionChecks  = new PermissionChecks[IO](permissionService, scopeVerifier)

    runCheck(
      permissionChecks.requireEnvPermission(testUser, testOrgId, testProjectId, testEnvId)(Action.Env.Manage) {
        IO.pure(Right("success"))
      }
    ).asserting { result =>
      result shouldBe Left("Not found")
    }
  }

  it should "return Allowed when hierarchy is valid and user has permission" in {
    val envScope      = PermissionScope.Environment(testOrgId, testProjectId, testEnvId)
    val scopeVerifier = new MockScopeVerifier(
      projectOrgMap = Map(testProjectId -> testOrgId),
      envProjectMap = Map(testEnvId -> testProjectId),
    )
    val permissionService = new MockPermissionService(allowedScopes = Set(envScope))
    val permissionChecks  = new PermissionChecks[IO](permissionService, scopeVerifier)

    runCheck(
      permissionChecks.requireEnvPermission(testUser, testOrgId, testProjectId, testEnvId)(Action.Env.Manage) {
        IO.pure(Right("success"))
      }
    ).asserting { result =>
      result shouldBe Right("success")
    }
  }

  it should "return Forbidden when hierarchy is valid but user lacks permission" in {
    val scopeVerifier = new MockScopeVerifier(
      projectOrgMap = Map(testProjectId -> testOrgId),
      envProjectMap = Map(testEnvId -> testProjectId),
    )
    val permissionService = new MockPermissionService(allowedScopes = Set.empty)
    val permissionChecks  = new PermissionChecks[IO](permissionService, scopeVerifier)

    runCheck(
      permissionChecks.requireEnvPermission(testUser, testOrgId, testProjectId, testEnvId)(Action.Env.Manage) {
        IO.pure(Right("success"))
      }
    ).asserting { result =>
      result shouldBe Left("Forbidden")
    }
  }

  // ==================== requireOrgPermission tests (baseline) ====================

  "requireOrgPermission" should "return Allowed when user has org permission" in {
    val orgScope          = PermissionScope.Organization(testOrgId)
    val scopeVerifier     = new MockScopeVerifier()
    val permissionService = new MockPermissionService(allowedScopes = Set(orgScope))
    val permissionChecks  = new PermissionChecks[IO](permissionService, scopeVerifier)

    runCheck(
      permissionChecks.requireOrgPermission(testUser, testOrgId)(Action.Org.Read) {
        IO.pure(Right("success"))
      }
    ).asserting { result =>
      result shouldBe Right("success")
    }
  }

  it should "return Forbidden when user lacks org permission" in {
    val scopeVerifier     = new MockScopeVerifier()
    val permissionService = new MockPermissionService(allowedScopes = Set.empty)
    val permissionChecks  = new PermissionChecks[IO](permissionService, scopeVerifier)

    runCheck(
      permissionChecks.requireOrgPermission(testUser, testOrgId)(Action.Org.Read) {
        IO.pure(Right("success"))
      }
    ).asserting { result =>
      result shouldBe Left("Forbidden")
    }
  }

  it should "return NotFound when user has no access to org" in {
    val scopeVerifier     = new MockScopeVerifier()
    val permissionService = new MockPermissionService(hasOrgAccessResult = false)
    val permissionChecks  = new PermissionChecks[IO](permissionService, scopeVerifier)

    runCheck(
      permissionChecks.requireOrgPermission(testUser, testOrgId)(Action.Org.Read) {
        IO.pure(Right("success"))
      }
    ).asserting { result =>
      result shouldBe Left("Not found")
    }
  }
}
