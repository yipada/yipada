package yipada.admin.auth

import cats.effect.IO
import cats.effect.testing.scalatest.AsyncIOSpec
import org.scalamock.scalatest.AsyncMockFactory
import org.scalatest.flatspec.AsyncFlatSpec
import org.scalatest.matchers.should.Matchers
import org.typelevel.doobie.ConnectionIO
import org.typelevel.doobie.free.connection.pure as connPure
import yipada.admin.DbSupport
import yipada.admin.db.{GroupPermissionRepo, OrgMemberRepo}
import yipada.core.model.UserId
import yipada.test.TestSupport

import scala.concurrent.duration.*

class PermissionServiceTest
    extends AsyncFlatSpec
    with AsyncIOSpec
    with Matchers
    with AsyncMockFactory
    with TestSupport
    with DbSupport {

  // Fixtures
  val userId1 = userId(1)

  // Test scopes
  private val orgScope: PermissionScope.Organization = PermissionScope.Organization(orgId(1))
  private val projectScope: PermissionScope.Project  = PermissionScope.Project(orgId(1), projectId(10))
  private val envScope: PermissionScope.Environment  = PermissionScope.Environment(orgId(1), projectId(10), envId(100))
  private val otherOrgScope: PermissionScope.Organization = PermissionScope.Organization(orgId(2))

  private val noopOrgMemberRepo: OrgMemberRepo[ConnectionIO] = new OrgMemberRepo[ConnectionIO] {
    def addMember(orgId: yipada.core.model.OrgId, userId: UserId)    = connPure(())
    def removeMember(orgId: yipada.core.model.OrgId, userId: UserId) = connPure(false)
    def isMember(orgId: yipada.core.model.OrgId, userId: UserId)     = connPure(false)
    def listByUserId(userId: UserId)                                 = connPure(List.empty)
    def countMembers(orgId: yipada.core.model.OrgId)                 = connPure(0)
  }

  private def createService(
      repo: GroupPermissionRepo[ConnectionIO],
      orgMemberRepo: OrgMemberRepo[ConnectionIO] = noopOrgMemberRepo,
      cacheTtl: FiniteDuration = 30.seconds,
  ): IO[PermissionService[IO]] =
    PermissionService[IO](repo, orgMemberRepo, testTransact, cacheTtl)

  // ==================== getPermissions tests ====================

  "getPermissions" should "return empty set for user with no permissions" in {
    val repo = mock[GroupPermissionRepo[ConnectionIO]]
    (repo.getUserActionsViaGroups).expects(userId1).returning(connPure(List.empty)).once()

    createService(repo).flatMap { service =>
      service.getPermissions(userId1)
    }.asserting { perms =>
      perms shouldBe empty
    }
  }

  it should "return permissions for user with permissions" in {
    val repo = mock[GroupPermissionRepo[ConnectionIO]]
    (repo.getUserActionsViaGroups)
      .expects(userId1)
      .returning(connPure(List((Action.Org.Read, orgScope), (Action.Project.Read, projectScope))))
      .once()

    createService(repo).flatMap { service =>
      service.getPermissions(userId1)
    }.asserting { perms =>
      perms should have size 2
      perms should contain(ResolvedPermission(Action.Org.Read, orgScope))
      perms should contain(ResolvedPermission(Action.Project.Read, projectScope))
    }
  }

  it should "filter out invalid action/scope combinations" in {
    val repo = mock[GroupPermissionRepo[ConnectionIO]]
    // Org action at Project scope is invalid
    (repo.getUserActionsViaGroups)
      .expects(userId1)
      .returning(connPure(List((Action.Org.Read, orgScope), (Action.Org.Read, projectScope))))
      .once()

    createService(repo).flatMap { service =>
      service.getPermissions(userId1)
    }.asserting { perms =>
      perms should have size 1
      perms should contain(ResolvedPermission(Action.Org.Read, orgScope))
    }
  }

  // ==================== hasPermission - exact scope matching ====================

  "hasPermission" should "match exact Organization scope" in {
    val repo = mock[GroupPermissionRepo[ConnectionIO]]
    (repo.getUserActionsViaGroups)
      .expects(userId1)
      .returning(connPure(List((Action.Org.Read, orgScope))))
      .once()

    createService(repo).flatMap { service =>
      service.hasPermission(userId1, Action.Org.Read, orgScope)
    }.asserting(_ shouldBe true)
  }

  it should "match exact Project scope" in {
    val repo = mock[GroupPermissionRepo[ConnectionIO]]
    (repo.getUserActionsViaGroups)
      .expects(userId1)
      .returning(connPure(List((Action.Project.Read, projectScope))))
      .once()

    createService(repo).flatMap { service =>
      service.hasPermission(userId1, Action.Project.Read, projectScope)
    }.asserting(_ shouldBe true)
  }

  it should "match exact Environment scope" in {
    val repo = mock[GroupPermissionRepo[ConnectionIO]]
    (repo.getUserActionsViaGroups)
      .expects(userId1)
      .returning(connPure(List((Action.Env.Manage, envScope))))
      .once()

    createService(repo).flatMap { service =>
      service.hasPermission(userId1, Action.Env.Manage, envScope)
    }.asserting(_ shouldBe true)
  }

  // ==================== hasPermission - hierarchy matching ====================

  it should "match Organization scope covering Project scope" in {
    val repo = mock[GroupPermissionRepo[ConnectionIO]]
    (repo.getUserActionsViaGroups)
      .expects(userId1)
      .returning(connPure(List((Action.Project.Read, orgScope))))
      .once()

    createService(repo).flatMap { service =>
      service.hasPermission(userId1, Action.Project.Read, projectScope)
    }.asserting(_ shouldBe true)
  }

  it should "match Organization scope covering Environment scope" in {
    val repo = mock[GroupPermissionRepo[ConnectionIO]]
    (repo.getUserActionsViaGroups)
      .expects(userId1)
      .returning(connPure(List((Action.Env.Manage, orgScope))))
      .once()

    createService(repo).flatMap { service =>
      service.hasPermission(userId1, Action.Env.Manage, envScope)
    }.asserting(_ shouldBe true)
  }

  it should "match Project scope covering Environment scope" in {
    val repo = mock[GroupPermissionRepo[ConnectionIO]]
    (repo.getUserActionsViaGroups)
      .expects(userId1)
      .returning(connPure(List((Action.Env.Manage, projectScope))))
      .once()

    createService(repo).flatMap { service =>
      service.hasPermission(userId1, Action.Env.Manage, envScope)
    }.asserting(_ shouldBe true)
  }

  // ==================== hasPermission - NO match scenarios ====================

  it should "NOT match Project scope for Organization scope requirement" in {
    val repo = mock[GroupPermissionRepo[ConnectionIO]]
    (repo.getUserActionsViaGroups)
      .expects(userId1)
      .returning(connPure(List((Action.Project.Read, projectScope))))
      .once()

    createService(repo).flatMap { service =>
      service.hasPermission(userId1, Action.Project.Read, orgScope)
    }.asserting(_ shouldBe false)
  }

  it should "NOT match Environment scope for Project scope requirement" in {
    val repo = mock[GroupPermissionRepo[ConnectionIO]]
    (repo.getUserActionsViaGroups)
      .expects(userId1)
      .returning(connPure(List((Action.Env.Manage, envScope))))
      .once()

    createService(repo).flatMap { service =>
      service.hasPermission(userId1, Action.Env.Manage, projectScope)
    }.asserting(_ shouldBe false)
  }

  it should "NOT match Environment scope for Organization scope requirement" in {
    val repo = mock[GroupPermissionRepo[ConnectionIO]]
    (repo.getUserActionsViaGroups)
      .expects(userId1)
      .returning(connPure(List((Action.Env.Manage, envScope))))
      .once()

    createService(repo).flatMap { service =>
      service.hasPermission(userId1, Action.Env.Manage, orgScope)
    }.asserting(_ shouldBe false)
  }

  it should "NOT match wrong action" in {
    val repo = mock[GroupPermissionRepo[ConnectionIO]]
    (repo.getUserActionsViaGroups)
      .expects(userId1)
      .returning(connPure(List((Action.Org.Read, orgScope))))
      .once()

    createService(repo).flatMap { service =>
      service.hasPermission(userId1, Action.Org.Manage, orgScope)
    }.asserting(_ shouldBe false)
  }

  it should "NOT match different org's scope" in {
    val repo = mock[GroupPermissionRepo[ConnectionIO]]
    (repo.getUserActionsViaGroups)
      .expects(userId1)
      .returning(connPure(List((Action.Org.Read, orgScope))))
      .once()

    createService(repo).flatMap { service =>
      service.hasPermission(userId1, Action.Org.Read, otherOrgScope)
    }.asserting(_ shouldBe false)
  }

  // ==================== hasOrgAccess tests ====================

  "hasOrgAccess" should "return true when user is an org member" in {
    val repo          = mock[GroupPermissionRepo[ConnectionIO]]
    val orgMemberRepo = mock[OrgMemberRepo[ConnectionIO]]

    (orgMemberRepo.isMember)
      .expects(orgId(1), userId1)
      .returning(connPure(true))
      .once()

    createService(repo, orgMemberRepo = orgMemberRepo).flatMap { service =>
      service.hasOrgAccess(userId1, orgId(1))
    }.asserting(_ shouldBe true)
  }

  it should "return false when user is not an org member" in {
    val repo          = mock[GroupPermissionRepo[ConnectionIO]]
    val orgMemberRepo = mock[OrgMemberRepo[ConnectionIO]]

    (orgMemberRepo.isMember)
      .expects(orgId(2), userId1)
      .returning(connPure(false))
      .once()

    createService(repo, orgMemberRepo = orgMemberRepo).flatMap { service =>
      service.hasOrgAccess(userId1, orgId(2))
    }.asserting(_ shouldBe false)
  }

  // ==================== Cache invalidation tests ====================

  "invalidateUser" should "remove user from cache" in {
    var loadCount = 0
    val repo      = mock[GroupPermissionRepo[ConnectionIO]]
    (repo.getUserActionsViaGroups)
      .expects(*)
      .onCall { (_: UserId) =>
        loadCount += 1
        connPure(List((Action.Org.Read, orgScope)))
      }
      .anyNumberOfTimes()

    createService(repo).flatMap { service =>
      for {
        _ <- service.getPermissions(userId1) // First load
        _ <- service.getPermissions(userId1) // Should be cached
        _ <- service.invalidateUser(userId1)
        _ <- service.getPermissions(userId1) // Should reload
      } yield loadCount
    }.asserting { count =>
      count shouldBe 2 // Initial load + reload after invalidation
    }
  }

  "invalidateAll" should "clear entire cache" in {
    var loadCount = 0
    val repo      = mock[GroupPermissionRepo[ConnectionIO]]
    (repo.getUserActionsViaGroups)
      .expects(*)
      .onCall { (_: UserId) =>
        loadCount += 1
        connPure(List((Action.Org.Read, orgScope)))
      }
      .anyNumberOfTimes()

    createService(repo).flatMap { service =>
      for {
        _ <- service.getPermissions(userId(1)) // First load user 1
        _ <- service.getPermissions(userId(2)) // First load user 2
        _ <- service.invalidateAll
        _ <- service.getPermissions(userId(1)) // Should reload
        _ <- service.getPermissions(userId(2)) // Should reload
      } yield loadCount
    }.asserting { count =>
      count shouldBe 4 // 2 initial loads + 2 reloads after invalidateAll
    }
  }

  // ==================== Caching behavior tests ====================

  "getPermissions" should "cache results (second call doesn't hit repo)" in {
    var loadCount = 0
    val repo      = mock[GroupPermissionRepo[ConnectionIO]]
    (repo.getUserActionsViaGroups)
      .expects(*)
      .onCall { (_: UserId) =>
        loadCount += 1
        connPure(List((Action.Org.Read, orgScope)))
      }
      .anyNumberOfTimes()

    createService(repo).flatMap { service =>
      for {
        _ <- service.getPermissions(userId1)
        _ <- service.getPermissions(userId1)
        _ <- service.getPermissions(userId1)
      } yield loadCount
    }.asserting { count =>
      count shouldBe 1 // Only loaded once
    }
  }
}
