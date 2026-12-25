package yipada.admin.auth

import org.scalatest.flatspec.AnyFlatSpec
import org.scalatest.matchers.should.Matchers
import org.scalatest.{EitherValues, OptionValues}
import yipada.test.TestSupport

class PermissionsTest extends AnyFlatSpec with Matchers with TestSupport with EitherValues with OptionValues {

  // ==================== PermissionScope extension tests ====================

  "PermissionScope.orgId" should "extract orgId from Organization scope" in {
    val scope = PermissionScope.Organization(orgId(1))
    scope.orgId shouldBe orgId(1)
  }

  it should "extract orgId from Project scope" in {
    val scope = PermissionScope.Project(orgId(1), projectId(2))
    scope.orgId shouldBe orgId(1)
  }

  it should "extract orgId from Environment scope" in {
    val scope = PermissionScope.Environment(orgId(1), projectId(2), envId(3))
    scope.orgId shouldBe orgId(1)
  }

  "PermissionScope.projectId" should "return None for Organization scope" in {
    val scope = PermissionScope.Organization(orgId(1))
    scope.projectId shouldBe None
  }

  it should "return Some(projectId) for Project scope" in {
    val scope = PermissionScope.Project(orgId(1), projectId(2))
    scope.projectId.value shouldBe projectId(2)
  }

  it should "return Some(projectId) for Environment scope" in {
    val scope = PermissionScope.Environment(orgId(1), projectId(2), envId(3))
    scope.projectId.value shouldBe projectId(2)
  }

  "PermissionScope.envId" should "return None for Organization scope" in {
    val scope = PermissionScope.Organization(orgId(1))
    scope.envId shouldBe None
  }

  it should "return None for Project scope" in {
    val scope = PermissionScope.Project(orgId(1), projectId(2))
    scope.envId shouldBe None
  }

  it should "return Some(envId) for Environment scope" in {
    val scope = PermissionScope.Environment(orgId(1), projectId(2), envId(3))
    scope.envId.value shouldBe envId(3)
  }

  // ==================== ResolvedPermission tests ====================

  "ResolvedPermission" should "allow Org actions at Organization scope" in {
    val orgScope: PermissionScope.Organization = PermissionScope.Organization(orgId(1))
    val perm                                   = ResolvedPermission(Action.Org.Read, orgScope)
    perm.action shouldBe Action.Org.Read
    perm.scope shouldBe PermissionScope.Organization(orgId(1))
  }

  it should "allow Project actions at Organization scope" in {
    val orgScope: PermissionScope.Organization = PermissionScope.Organization(orgId(1))
    val perm                                   = ResolvedPermission(Action.Project.Read, orgScope)
    perm.action shouldBe Action.Project.Read
    perm.scope shouldBe PermissionScope.Organization(orgId(1))
  }

  it should "allow Project actions at Project scope" in {
    val projectScope: PermissionScope.Project = PermissionScope.Project(orgId(1), projectId(2))
    val perm                                  = ResolvedPermission(Action.Project.Read, projectScope)
    perm.action shouldBe Action.Project.Read
    perm.scope shouldBe PermissionScope.Project(orgId(1), projectId(2))
  }

  it should "allow Env actions at Organization scope" in {
    val orgScope: PermissionScope.Organization = PermissionScope.Organization(orgId(1))
    val perm                                   = ResolvedPermission(Action.Env.Manage, orgScope)
    perm.action shouldBe Action.Env.Manage
    perm.scope shouldBe PermissionScope.Organization(orgId(1))
  }

  it should "allow Env actions at Project scope" in {
    val projectScope: PermissionScope.Project = PermissionScope.Project(orgId(1), projectId(2))
    val perm                                  = ResolvedPermission(Action.Env.Manage, projectScope)
    perm.action shouldBe Action.Env.Manage
    perm.scope shouldBe PermissionScope.Project(orgId(1), projectId(2))
  }

  it should "allow Env actions at Environment scope" in {
    val envScope: PermissionScope.Environment = PermissionScope.Environment(orgId(1), projectId(2), envId(3))
    val perm                                  = ResolvedPermission(Action.Env.Manage, envScope)
    perm.action shouldBe Action.Env.Manage
    perm.scope shouldBe PermissionScope.Environment(orgId(1), projectId(2), envId(3))
  }
}

// Note: Invalid combinations (e.g., Org action at Project scope) are prevented
// at compile time via overloaded apply methods - no runtime test needed
