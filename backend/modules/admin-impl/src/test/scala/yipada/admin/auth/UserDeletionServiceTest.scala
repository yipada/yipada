package yipada.admin.auth

import cats.effect.IO
import cats.effect.testing.scalatest.AsyncIOSpec
import org.http4s.ResponseCookie
import org.scalamock.scalatest.AsyncMockFactory
import org.scalatest.flatspec.AsyncFlatSpec
import org.scalatest.matchers.should.Matchers
import org.typelevel.doobie.ConnectionIO
import org.typelevel.doobie.free.connection.pure as connPure
import yipada.admin.DbSupport
import yipada.admin.db.{AuditLogRepo, GroupRepo, OrgMemberRepo, OrganizationRepo, UserRepo}
import yipada.admin.model.{
  AuditAction,
  AuditEntry,
  AuditEntryWithUser,
  EntityType,
  Group,
  Organization,
  OrganizationData,
}
import yipada.core.model.{AuditEntryId, OrgId, ProjectId, UserId}
import yipada.test.TestSupport

import scala.collection.mutable

class UserDeletionServiceTest
    extends AsyncFlatSpec
    with AsyncIOSpec
    with Matchers
    with AsyncMockFactory
    with TestSupport
    with DbSupport {

  private val actorId    = userId(1)
  private val targetId   = userId(2)
  private val beforeJson = """{"id":2,"email":"target@example.com"}"""

  private def org(id: Int, name: String): Organization =
    Organization(orgId(id), OrganizationData(name))

  private val adminGroup         = Group(groupId(1), orgId(1), "Administrators", None, false)
  private val nonAdminGroup      = Group(groupId(2), orgId(1), "Members", None, false)
  private val recordedDeletes    = mutable.ListBuffer[UserId]()
  private val recordedRevokes    = mutable.ListBuffer[UserId]()
  private val recordedAudits     = mutable.ListBuffer[(Option[OrgId], UserId, AuditAction, EntityType, Int)]()
  private val recordedOrgDeletes = mutable.ListBuffer[OrgId]()

  private def resetState(): Unit = {
    recordedDeletes.clear()
    recordedRevokes.clear()
    recordedAudits.clear()
    recordedOrgDeletes.clear()
  }

  private val recordingRefreshTokenService: RefreshTokenService[IO] = new RefreshTokenService[IO] {
    override def createToken(userId: UserId): IO[ResponseCookie] = IO.raiseError(new NotImplementedError)
    override def validateAndRotate(token: String): IO[Either[RefreshTokenError, (UserId, ResponseCookie)]] =
      IO.raiseError(new NotImplementedError)
    override def revokeAllForUser(userId: UserId): IO[Unit]            = IO.delay(recordedRevokes += userId).void
    override def replaceAllForUser(userId: UserId): IO[ResponseCookie] = createToken(userId)
    override def clearCookie: ResponseCookie                           =
      ResponseCookie("refresh", "", maxAge = Some(0), path = Some("/"))
  }

  private val noopPermissionService: PermissionService[IO] = new PermissionService[IO] {
    override def getPermissions(userId: UserId): IO[Set[ResolvedPermission]]                        = IO.pure(Set.empty)
    override def hasPermission(userId: UserId, action: Action, scope: PermissionScope): IO[Boolean] = IO.pure(false)
    override def hasOrgAccess(userId: UserId, orgId: OrgId): IO[Boolean]                            = IO.pure(false)
    override def invalidateUser(userId: UserId): IO[Unit]                                           = IO.unit
    override def invalidateAll: IO[Unit]                                                            = IO.unit
  }

  private def auditLogRepoStub: AuditLogRepo[ConnectionIO] = new AuditLogRepo[ConnectionIO] {
    override def insert(
        organizationId: Option[OrgId],
        projectId: Option[ProjectId],
        userId: UserId,
        action: AuditAction,
        entityType: EntityType,
        entityId: Int,
        beforeValue: Option[String],
        afterValue: Option[String],
    ): ConnectionIO[AuditEntryId] = {
      recordedAudits += ((organizationId, userId, action, entityType, entityId))
      connPure(AuditEntryId(1))
    }
    override def listByProject(orgId: OrgId, projectId: ProjectId, limit: Int, offset: Int) =
      connPure(List.empty[AuditEntry])
    override def listByProjectWithUser(orgId: OrgId, projectId: ProjectId, limit: Int, offset: Int) =
      connPure(List.empty[AuditEntryWithUser])
    override def listByEntity(entityType: EntityType, entityId: Int, limit: Int) =
      connPure(List.empty[AuditEntry])
  }

  private def buildService(
      userRepo: UserRepo[ConnectionIO],
      orgMemberRepo: OrgMemberRepo[ConnectionIO],
      groupRepo: GroupRepo[ConnectionIO],
      organizationRepo: OrganizationRepo[ConnectionIO],
  ): UserDeletionService[IO] =
    new UserDeletionServiceImpl[IO](
      userRepo,
      orgMemberRepo,
      groupRepo,
      organizationRepo,
      auditLogRepoStub,
      recordingRefreshTokenService,
      noopPermissionService,
      testTransact,
    )

  "deleteUser" should "perform full deletion when user has no orgs" in {
    resetState()
    val userRepo         = mock[UserRepo[ConnectionIO]]
    val organizationRepo = mock[OrganizationRepo[ConnectionIO]]
    val orgMemberRepo    = mock[OrgMemberRepo[ConnectionIO]]
    val groupRepo        = mock[GroupRepo[ConnectionIO]]

    (organizationRepo.listByUserId).expects(targetId).returning(connPure(List.empty)).once()
    (userRepo.delete).expects(targetId).returning(connPure(true)).once().onCall { id =>
      recordedDeletes += id
      connPure(true)
    }

    val service = buildService(userRepo, orgMemberRepo, groupRepo, organizationRepo)

    service.deleteUser(actorId, targetId, beforeJson).asserting { result =>
      result shouldBe Right(())
      recordedRevokes.toList shouldBe List(targetId)
      recordedDeletes.toList shouldBe List(targetId)
      recordedAudits.toList shouldBe List(
        (None, actorId, AuditAction.Delete, EntityType.User, targetId.value)
      )
    }
  }

  it should "cascade-delete sole-member orgs" in {
    resetState()
    val userRepo         = mock[UserRepo[ConnectionIO]]
    val organizationRepo = mock[OrganizationRepo[ConnectionIO]]
    val orgMemberRepo    = mock[OrgMemberRepo[ConnectionIO]]
    val groupRepo        = mock[GroupRepo[ConnectionIO]]

    val soleOrg = org(1, "SoleOrg")
    (organizationRepo.listByUserId).expects(targetId).returning(connPure(List(soleOrg))).once()
    (orgMemberRepo.countMembers).expects(soleOrg.id).returning(connPure(1)).once()
    (groupRepo.countOrgAdminGroupMembers).expects(soleOrg.id).returning(connPure(1)).once()
    (groupRepo.listUserGroups)
      .expects(soleOrg.id, targetId)
      .returning(connPure(List(adminGroup)))
      .once()
    (organizationRepo.delete).expects(soleOrg.id).returning(connPure(true)).once().onCall { id =>
      recordedOrgDeletes += id
      connPure(true)
    }
    (userRepo.delete).expects(targetId).returning(connPure(true)).once()

    val service = buildService(userRepo, orgMemberRepo, groupRepo, organizationRepo)

    service.deleteUser(actorId, targetId, beforeJson).asserting { result =>
      result shouldBe Right(())
      recordedOrgDeletes.toList shouldBe List(soleOrg.id)
    }
  }

  it should "block deletion when user is sole admin of an org with other members" in {
    resetState()
    val userRepo         = mock[UserRepo[ConnectionIO]]
    val organizationRepo = mock[OrganizationRepo[ConnectionIO]]
    val orgMemberRepo    = mock[OrgMemberRepo[ConnectionIO]]
    val groupRepo        = mock[GroupRepo[ConnectionIO]]

    val populatedOrg = org(1, "Acme")
    (organizationRepo.listByUserId).expects(targetId).returning(connPure(List(populatedOrg))).once()
    (orgMemberRepo.countMembers).expects(populatedOrg.id).returning(connPure(5)).once()
    (groupRepo.countOrgAdminGroupMembers).expects(populatedOrg.id).returning(connPure(1)).once()
    (groupRepo.listUserGroups)
      .expects(populatedOrg.id, targetId)
      .returning(connPure(List(adminGroup)))
      .once()

    val service = buildService(userRepo, orgMemberRepo, groupRepo, organizationRepo)

    service.deleteUser(actorId, targetId, beforeJson).asserting { result =>
      result.isLeft shouldBe true
      result.left.toOption.get should include("Acme")
      recordedDeletes.toList shouldBe empty
      recordedRevokes.toList shouldBe empty
      recordedAudits.toList shouldBe empty
    }
  }

  it should "proceed when user is a member but not the sole admin" in {
    resetState()
    val userRepo         = mock[UserRepo[ConnectionIO]]
    val organizationRepo = mock[OrganizationRepo[ConnectionIO]]
    val orgMemberRepo    = mock[OrgMemberRepo[ConnectionIO]]
    val groupRepo        = mock[GroupRepo[ConnectionIO]]

    val sharedOrg = org(1, "Shared")
    (organizationRepo.listByUserId).expects(targetId).returning(connPure(List(sharedOrg))).once()
    (orgMemberRepo.countMembers).expects(sharedOrg.id).returning(connPure(5)).once()
    (groupRepo.countOrgAdminGroupMembers).expects(sharedOrg.id).returning(connPure(2)).once()
    (groupRepo.listUserGroups)
      .expects(sharedOrg.id, targetId)
      .returning(connPure(List(nonAdminGroup)))
      .once()
    (userRepo.delete).expects(targetId).returning(connPure(true)).once()

    val service = buildService(userRepo, orgMemberRepo, groupRepo, organizationRepo)

    service.deleteUser(actorId, targetId, beforeJson).asserting { result =>
      result shouldBe Right(())
      recordedRevokes.toList shouldBe List(targetId)
    }
  }

}
