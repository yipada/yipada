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
import yipada.admin.db.{GroupPermissionRepo, GroupRepo, OrgMemberRepo, OrganizationRepo}
import yipada.admin.http.endpoints.BaseEndpoints.ErrorResponse
import yipada.admin.http.endpoints.OrgMemberEndpoints
import yipada.admin.model.{AuthMethod, Group, GroupData, GroupSummary, OrgMemberInfo}
import yipada.core.model.{OrgId, UserId}
import yipada.test.TestSupport

class OrgMemberServerEndpointsTest
    extends AsyncFlatSpec
    with AsyncIOSpec
    with Matchers
    with AsyncMockFactory
    with TestSupport
    with DbSupport
    with ServerEndpointTestSupport {

  // Test-specific fixtures
  private val targetUserId   = userId(2)
  private val testMemberInfo = OrgMemberInfo(
    userId = targetUserId,
    email = "member@example.com",
    firstName = "Test",
    lastName = "Member",
    authMethod = AuthMethod.Password,
    groups = List(GroupSummary(groupId(1), "Developers")),
  )

  private val adminGroupId = groupId(1)
  private val devGroupId   = groupId(2)
  private val adminGroup   = Group(adminGroupId, testOrgId, "Administrators", None, isProtected = true)
  private val devGroup     = Group(devGroupId, testOrgId, "Developers", None, isProtected = false)

  // Mock PermissionService
  private val noopPermissionService: PermissionService[IO] = new PermissionService[IO] {
    override def getPermissions(userId: UserId): IO[Set[ResolvedPermission]]                        = IO.pure(Set.empty)
    override def hasPermission(userId: UserId, action: Action, scope: PermissionScope): IO[Boolean] = IO.pure(false)
    override def hasOrgAccess(userId: UserId, orgId: OrgId): IO[Boolean]                            = IO.pure(false)
    override def invalidateUser(userId: UserId): IO[Unit]                                           = IO.unit
    override def invalidateAll: IO[Unit]                                                            = IO.unit
  }

  // Noop OrgMemberRepo for tests
  private val noopOrgMemberRepo: OrgMemberRepo[ConnectionIO] = new OrgMemberRepo[ConnectionIO] {
    override def addMember(orgId: OrgId, userId: UserId): ConnectionIO[Unit]       = connPure(())
    override def removeMember(orgId: OrgId, userId: UserId): ConnectionIO[Boolean] = connPure(true)
    override def isMember(orgId: OrgId, userId: UserId): ConnectionIO[Boolean]     = connPure(true)
    override def listByUserId(userId: UserId): ConnectionIO[List[OrgId]]           = connPure(List.empty)
    override def countMembers(orgId: OrgId): ConnectionIO[Int]                     = connPure(0)
  }

  // Helper to create endpoints with mocked dependencies
  private def createEndpoints(
      orgRepo: OrganizationRepo[ConnectionIO],
      groupRepo: GroupRepo[ConnectionIO],
      orgMemberRepo: OrgMemberRepo[ConnectionIO] = noopOrgMemberRepo,
      permissions: PermissionChecks[IO] = allowAllPermissions,
      groupPermissionRepo: GroupPermissionRepo[ConnectionIO] = new StubGroupPermissionRepo(),
      permissionService: PermissionService[IO] = noopPermissionService,
      security: String => IO[Either[ErrorResponse, AuthenticatedUser]] = authenticatedAs(testUser),
  ): OrgMemberServerEndpoints[IO] =
    OrgMemberServerEndpoints(
      orgRepo,
      groupRepo,
      groupPermissionRepo,
      orgMemberRepo,
      permissions,
      permissionService,
      security,
      testTransact,
    )

  // ==================== listMembers tests ====================

  "listMembers" should "return members for valid org" in {
    val orgRepo   = mock[OrganizationRepo[ConnectionIO]]
    val groupRepo = mock[GroupRepo[ConnectionIO]]

    (orgRepo.listMembersWithGroupsPaginated)
      .expects(testOrgId, None, 50, 0)
      .returning(connPure((List(testMemberInfo), 1)))
      .once()

    val endpoints = createEndpoints(orgRepo, groupRepo)
    val backend   = TapirStubInterpreter(SttpBackendStub(implicitly[MonadError[IO]]))
      .whenServerEndpointRunLogic(endpoints.listMembers)
      .backend()

    authenticatedRequest
      .get(uri"http://test/api/v1/orgs/1/members")
      .send(backend)
      .asserting { response =>
        response.code.code shouldBe 200
        val result = decode[OrgMemberEndpoints.PaginatedMembersResponse](response.body)
        result.isRight shouldBe true
        result.toOption.get.items.head.email shouldBe "member@example.com"
        result.toOption.get.total shouldBe 1
      }
  }

  it should "return empty list when no members" in {
    val orgRepo   = mock[OrganizationRepo[ConnectionIO]]
    val groupRepo = mock[GroupRepo[ConnectionIO]]

    (orgRepo.listMembersWithGroupsPaginated)
      .expects(testOrgId, None, 50, 0)
      .returning(connPure((List.empty[OrgMemberInfo], 0)))
      .once()

    val endpoints = createEndpoints(orgRepo, groupRepo)
    val backend   = TapirStubInterpreter(SttpBackendStub(implicitly[MonadError[IO]]))
      .whenServerEndpointRunLogic(endpoints.listMembers)
      .backend()

    authenticatedRequest
      .get(uri"http://test/api/v1/orgs/1/members")
      .send(backend)
      .asserting { response =>
        response.code.code shouldBe 200
        val result = decode[OrgMemberEndpoints.PaginatedMembersResponse](response.body)
        result.isRight shouldBe true
        result.toOption.get.items shouldBe List.empty
        result.toOption.get.total shouldBe 0
      }
  }

  // ==================== removeMember tests ====================

  "removeMember" should "remove member from org successfully" in {
    val orgRepo       = mock[OrganizationRepo[ConnectionIO]]
    val groupRepo     = mock[GroupRepo[ConnectionIO]]
    val orgMemberRepo = mock[OrgMemberRepo[ConnectionIO]]

    (orgMemberRepo.isMember)
      .expects(testOrgId, targetUserId)
      .returning(connPure(true))
      .once()

    (groupRepo.listUserGroups)
      .expects(testOrgId, targetUserId)
      .returning(connPure(List(devGroup))) // User in non-admin group
      .once()

    (groupRepo.removeMember)
      .expects(testOrgId, devGroupId, targetUserId)
      .returning(connPure(true))
      .once()

    (orgMemberRepo.removeMember)
      .expects(testOrgId, targetUserId)
      .returning(connPure(true))
      .once()

    val endpoints = createEndpoints(orgRepo, groupRepo, orgMemberRepo)
    val backend   = TapirStubInterpreter(SttpBackendStub(implicitly[MonadError[IO]]))
      .whenServerEndpointRunLogic(endpoints.removeMember)
      .backend()

    authenticatedRequest
      .delete(uri"http://test/api/v1/orgs/1/members/2")
      .send(backend)
      .asserting { response =>
        response.code.code shouldBe 204
      }
  }

  it should "return error when trying to self-remove" in {
    val orgRepo   = mock[OrganizationRepo[ConnectionIO]]
    val groupRepo = mock[GroupRepo[ConnectionIO]]

    val endpoints = createEndpoints(orgRepo, groupRepo)
    val backend   = TapirStubInterpreter(SttpBackendStub(implicitly[MonadError[IO]]))
      .whenServerEndpointRunLogic(endpoints.removeMember)
      .backend()

    // testUser.id is userId(1), so trying to remove userId(1) should fail
    authenticatedRequest
      .delete(uri"http://test/api/v1/orgs/1/members/1")
      .send(backend)
      .asserting { response =>
        response.code.code shouldBe 400
        response.body should include("yourself")
      }
  }

  it should "return error when user is not a member" in {
    val orgRepo       = mock[OrganizationRepo[ConnectionIO]]
    val groupRepo     = mock[GroupRepo[ConnectionIO]]
    val orgMemberRepo = mock[OrgMemberRepo[ConnectionIO]]

    (orgMemberRepo.isMember)
      .expects(testOrgId, targetUserId)
      .returning(connPure(false)) // Not a member
      .once()

    val endpoints = createEndpoints(orgRepo, groupRepo, orgMemberRepo)
    val backend   = TapirStubInterpreter(SttpBackendStub(implicitly[MonadError[IO]]))
      .whenServerEndpointRunLogic(endpoints.removeMember)
      .backend()

    authenticatedRequest
      .delete(uri"http://test/api/v1/orgs/1/members/2")
      .send(backend)
      .asserting { response =>
        response.code.code shouldBe 400
        response.body should include("not a member")
      }
  }

  it should "return error when removing last admin" in {
    val orgRepo       = mock[OrganizationRepo[ConnectionIO]]
    val groupRepo     = mock[GroupRepo[ConnectionIO]]
    val orgMemberRepo = mock[OrgMemberRepo[ConnectionIO]]

    (orgMemberRepo.isMember)
      .expects(testOrgId, targetUserId)
      .returning(connPure(true))
      .once()

    (groupRepo.listUserGroups)
      .expects(testOrgId, targetUserId)
      .returning(connPure(List(adminGroup))) // User in Administrators group
      .once()

    (groupRepo.countOrgAdminGroupMembers)
      .expects(testOrgId)
      .returning(connPure(1)) // Only 1 admin
      .once()

    val endpoints = createEndpoints(orgRepo, groupRepo, orgMemberRepo)
    val backend   = TapirStubInterpreter(SttpBackendStub(implicitly[MonadError[IO]]))
      .whenServerEndpointRunLogic(endpoints.removeMember)
      .backend()

    authenticatedRequest
      .delete(uri"http://test/api/v1/orgs/1/members/2")
      .send(backend)
      .asserting { response =>
        response.code.code shouldBe 400
        response.body should include("last admin")
      }
  }

  // ==================== updateMemberGroups tests ====================

  "updateMemberGroups" should "update member groups successfully" in {
    val orgRepo   = mock[OrganizationRepo[ConnectionIO]]
    val groupRepo = mock[GroupRepo[ConnectionIO]]

    // Validate requested groupIds belong to this org
    (groupRepo.getById)
      .expects(testOrgId, adminGroupId)
      .returning(connPure(Some(adminGroup)))
      .once()

    (groupRepo.listUserGroups)
      .expects(testOrgId, targetUserId)
      .returning(connPure(List(devGroup))) // Currently in Developers
      .once()

    // Adding to admin group (groupId(1)), removing from dev group (groupId(2))
    (groupRepo.removeMember)
      .expects(testOrgId, devGroupId, targetUserId)
      .returning(connPure(true))
      .once()

    (groupRepo.addMember)
      .expects(testOrgId, adminGroupId, targetUserId)
      .returning(connPure(()))
      .once()

    val endpoints = createEndpoints(orgRepo, groupRepo)
    val backend   = TapirStubInterpreter(SttpBackendStub(implicitly[MonadError[IO]]))
      .whenServerEndpointRunLogic(endpoints.updateMemberGroups)
      .backend()

    authedJsonRequest
      .put(uri"http://test/api/v1/orgs/1/members/2/groups")
      .body("""{"groupIds":[1]}""")
      .send(backend)
      .asserting { response =>
        response.code.code shouldBe 204
      }
  }

  it should "reject a user who is not a member of the organization" in {
    // No expectations on groupRepo - nothing should be read or changed
    val orgMemberRepo = mock[OrgMemberRepo[ConnectionIO]]
    (orgMemberRepo.isMember).expects(testOrgId, targetUserId).returning(connPure(false)).once()

    val endpoints =
      createEndpoints(mock[OrganizationRepo[ConnectionIO]], mock[GroupRepo[ConnectionIO]], orgMemberRepo)
    val backend = TapirStubInterpreter(SttpBackendStub(implicitly[MonadError[IO]]))
      .whenServerEndpointRunLogic(endpoints.updateMemberGroups)
      .backend()

    authedJsonRequest
      .put(uri"http://test/api/v1/orgs/1/members/2/groups")
      .body("""{"groupIds":[1]}""")
      .send(backend)
      .asserting { response =>
        response.code.code shouldBe 400
        response.body should include("not a member")
      }
  }

  it should "return error when removing last admin from Administrators group" in {
    val orgRepo   = mock[OrganizationRepo[ConnectionIO]]
    val groupRepo = mock[GroupRepo[ConnectionIO]]

    // Validate requested groupIds belong to this org
    (groupRepo.getById)
      .expects(testOrgId, devGroupId)
      .returning(connPure(Some(devGroup)))
      .once()

    (groupRepo.listUserGroups)
      .expects(testOrgId, targetUserId)
      .returning(connPure(List(adminGroup))) // Currently in Administrators
      .once()

    (groupRepo.countOrgAdminGroupMembers)
      .expects(testOrgId)
      .returning(connPure(1)) // Only 1 admin
      .once()

    val endpoints = createEndpoints(orgRepo, groupRepo)
    val backend   = TapirStubInterpreter(SttpBackendStub(implicitly[MonadError[IO]]))
      .whenServerEndpointRunLogic(endpoints.updateMemberGroups)
      .backend()

    // Trying to remove user from Administrators group
    authedJsonRequest
      .put(uri"http://test/api/v1/orgs/1/members/2/groups")
      .body("""{"groupIds":[2]}""") // Moving to dev group, removing from admin
      .send(backend)
      .asserting { response =>
        response.code.code shouldBe 400
        response.body should include("last admin")
      }
  }

  it should "not let a member manager put themselves in Administrators" in {
    // No addMember or removeMember expectations - the groups should stay as they are
    val groupRepo = mock[GroupRepo[ConnectionIO]]
    (groupRepo.getById).expects(testOrgId, adminGroupId).returning(connPure(Some(adminGroup))).once()
    (groupRepo.listUserGroups).expects(testOrgId, testUser.id).returning(connPure(List(devGroup))).once()

    val scope          = PermissionScope.Organization(testOrgId)
    val permissionRepo = new StubGroupPermissionRepo(
      Map(adminGroupId -> Action.all.toList.map(_ -> scope), devGroupId -> List(Action.Org.MemberManage -> scope)),
      callerGroups = List(devGroupId),
    )

    realPermissionChecks(permissionRepo, testTransact).flatMap { checks =>
      val endpoints = createEndpoints(
        mock[OrganizationRepo[ConnectionIO]],
        groupRepo,
        permissions = checks,
        groupPermissionRepo = permissionRepo,
      )
      authedJsonRequest
        .put(uri"http://test/api/v1/orgs/1/members/1/groups")
        .body("""{"groupIds":[1]}""")
        .send(
          TapirStubInterpreter(SttpBackendStub(implicitly[MonadError[IO]]))
            .whenServerEndpointRunLogic(endpoints.updateMemberGroups)
            .backend()
        )
    }.asserting { response =>
      response.code.code shouldBe 400
      response.body should include("You can only grant permissions that you have yourself")
    }
  }

  it should "reject when groupIds contain groups from another org" in {
    val orgRepo   = mock[OrganizationRepo[ConnectionIO]]
    val groupRepo = mock[GroupRepo[ConnectionIO]]

    val crossOrgGroupId = groupId(99)

    // groupId(99) doesn't belong to testOrgId, so getById returns None
    (groupRepo.getById)
      .expects(testOrgId, crossOrgGroupId)
      .returning(connPure(None))
      .once()

    val endpoints = createEndpoints(orgRepo, groupRepo)
    val backend   = TapirStubInterpreter(SttpBackendStub(implicitly[MonadError[IO]]))
      .whenServerEndpointRunLogic(endpoints.updateMemberGroups)
      .backend()

    authedJsonRequest
      .put(uri"http://test/api/v1/orgs/1/members/2/groups")
      .body("""{"groupIds":[99]}""")
      .send(backend)
      .asserting { response =>
        response.code.code shouldBe 400
        response.body should include("not found")
      }
  }

  // ==================== Permission verification tests ====================

  "listMembers" should "check Org.MemberManage permission" in {
    val mockPerms = MockPermissionChecks.allowing(Action.Org.MemberManage)
    val orgRepo   = mock[OrganizationRepo[ConnectionIO]]
    val groupRepo = mock[GroupRepo[ConnectionIO]]

    (orgRepo.listMembersWithGroupsPaginated)
      .expects(testOrgId, None, 50, 0)
      .returning(connPure((List.empty[OrgMemberInfo], 0)))
      .once()

    val endpoints = createEndpoints(orgRepo, groupRepo, permissions = mockPerms)
    val backend   = TapirStubInterpreter(SttpBackendStub(implicitly[MonadError[IO]]))
      .whenServerEndpointRunLogic(endpoints.listMembers)
      .backend()

    authenticatedRequest
      .get(uri"http://test/api/v1/orgs/1/members")
      .send(backend)
      .asserting { response =>
        response.code.code shouldBe 200
        mockPerms.verifyChecked(Action.Org.MemberManage)
      }
  }

  it should "deny with only Org.Read permission" in {
    val mockPerms = MockPermissionChecks.allowing(Action.Org.Read)
    val orgRepo   = mock[OrganizationRepo[ConnectionIO]]
    val groupRepo = mock[GroupRepo[ConnectionIO]]

    val endpoints = createEndpoints(orgRepo, groupRepo, permissions = mockPerms)
    val backend   = TapirStubInterpreter(SttpBackendStub(implicitly[MonadError[IO]]))
      .whenServerEndpointRunLogic(endpoints.listMembers)
      .backend()

    authenticatedRequest
      .get(uri"http://test/api/v1/orgs/1/members")
      .send(backend)
      .asserting { response =>
        response.code.code shouldBe 400
        response.body should include("Forbidden")
        mockPerms.verifyChecked(Action.Org.MemberManage)
      }
  }

  "removeMember" should "check Org.MemberManage permission" in {
    val mockPerms     = MockPermissionChecks.allowing(Action.Org.MemberManage)
    val orgRepo       = mock[OrganizationRepo[ConnectionIO]]
    val groupRepo     = mock[GroupRepo[ConnectionIO]]
    val orgMemberRepo = mock[OrgMemberRepo[ConnectionIO]]

    (orgMemberRepo.isMember)
      .expects(testOrgId, targetUserId)
      .returning(connPure(true))
      .once()

    (groupRepo.listUserGroups)
      .expects(testOrgId, targetUserId)
      .returning(connPure(List(devGroup)))
      .once()

    (groupRepo.removeMember)
      .expects(testOrgId, devGroupId, targetUserId)
      .returning(connPure(true))
      .once()

    (orgMemberRepo.removeMember)
      .expects(testOrgId, targetUserId)
      .returning(connPure(true))
      .once()

    val endpoints = createEndpoints(orgRepo, groupRepo, orgMemberRepo, permissions = mockPerms)
    val backend   = TapirStubInterpreter(SttpBackendStub(implicitly[MonadError[IO]]))
      .whenServerEndpointRunLogic(endpoints.removeMember)
      .backend()

    authenticatedRequest
      .delete(uri"http://test/api/v1/orgs/1/members/2")
      .send(backend)
      .asserting { response =>
        response.code.code shouldBe 204
        mockPerms.verifyChecked(Action.Org.MemberManage)
      }
  }
}
