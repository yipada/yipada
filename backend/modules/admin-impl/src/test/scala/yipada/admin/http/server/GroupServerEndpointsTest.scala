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
import yipada.admin.db.{GroupPermissionRepo, GroupRepo, OrgMemberRepo}
import yipada.admin.http.endpoints.*
import yipada.admin.http.endpoints.BaseEndpoints.ErrorResponse
import yipada.admin.model.{Group, GroupData, GroupMember}
import yipada.core.model.{EnvId, OrgId, ProjectId, UserId}
import yipada.test.TestSupport

class GroupServerEndpointsTest
    extends AsyncFlatSpec
    with AsyncIOSpec
    with Matchers
    with AsyncMockFactory
    with TestSupport
    with DbSupport
    with ServerEndpointTestSupport {

  // Test-specific fixtures
  private val testGroupId    = groupId(1)
  private val testGroupData  = GroupData("Test Group", Some("A test group"))
  private val testGroup      = Group(testGroupId, testOrgId, "Test Group", Some("A test group"), isProtected = false)
  private val protectedGroup = Group(groupId(2), testOrgId, "Administrators", Some("Admin group"), isProtected = true)

  private val testGroupMember = GroupMember(
    userId = userId(2),
    email = "member@example.com",
    firstName = "Test",
    lastName = "Member",
  )

  // Mock PermissionService
  private val noopPermissionService: PermissionService[IO] = new PermissionService[IO] {
    override def getPermissions(userId: UserId): IO[Set[ResolvedPermission]]                        = IO.pure(Set.empty)
    override def hasPermission(userId: UserId, action: Action, scope: PermissionScope): IO[Boolean] = IO.pure(false)
    override def hasOrgAccess(userId: UserId, orgId: OrgId): IO[Boolean]                            = IO.pure(false)
    override def invalidateUser(userId: UserId): IO[Unit]                                           = IO.unit
    override def invalidateAll: IO[Unit]                                                            = IO.unit
  }

  // Helper to create endpoints with mocked dependencies
  private def createEndpoints(
      groupRepo: GroupRepo[ConnectionIO],
      groupPermissionRepo: GroupPermissionRepo[ConnectionIO] = mock[GroupPermissionRepo[ConnectionIO]],
      orgMemberRepo: OrgMemberRepo[ConnectionIO] = mock[OrgMemberRepo[ConnectionIO]],
      permissions: PermissionChecks[IO] = allowAllPermissions,
      permissionService: PermissionService[IO] = noopPermissionService,
      scopeVerifier: ScopeVerifier[IO] = ScopeVerifier.allowAll[IO],
      security: String => IO[Either[ErrorResponse, AuthenticatedUser]] = authenticatedAs(testUser),
  ): GroupServerEndpoints[IO] =
    GroupServerEndpoints(
      groupRepo,
      groupPermissionRepo,
      orgMemberRepo,
      permissions,
      permissionService,
      scopeVerifier,
      security,
      testTransact,
    )

  // ==================== listGroups tests ====================

  "listGroups" should "return groups for valid org" in {
    val groupRepo = mock[GroupRepo[ConnectionIO]]
    (groupRepo.listByOrg)
      .expects(testOrgId)
      .returning(connPure(List(testGroup)))
      .once()

    (groupRepo.listMembers)
      .expects(testOrgId, testGroupId)
      .returning(connPure(List(testGroupMember)))
      .once()

    val endpoints = createEndpoints(groupRepo)
    val backend   = TapirStubInterpreter(SttpBackendStub(implicitly[MonadError[IO]]))
      .whenServerEndpointRunLogic(endpoints.listGroups)
      .backend()

    authenticatedRequest
      .get(uri"http://test/api/v1/orgs/1/groups")
      .send(backend)
      .asserting { response =>
        response.code.code shouldBe 200
        val groups = decode[List[GroupResponse]](response.body)
        groups.isRight shouldBe true
        groups.toOption.get.head.name shouldBe "Test Group"
        groups.toOption.get.head.memberCount shouldBe 1
      }
  }

  it should "return empty list when no groups exist" in {
    val groupRepo = mock[GroupRepo[ConnectionIO]]
    (groupRepo.listByOrg)
      .expects(testOrgId)
      .returning(connPure(List.empty))
      .once()

    val endpoints = createEndpoints(groupRepo)
    val backend   = TapirStubInterpreter(SttpBackendStub(implicitly[MonadError[IO]]))
      .whenServerEndpointRunLogic(endpoints.listGroups)
      .backend()

    authenticatedRequest
      .get(uri"http://test/api/v1/orgs/1/groups")
      .send(backend)
      .asserting { response =>
        response.code.code shouldBe 200
        val groups = decode[List[GroupResponse]](response.body)
        groups shouldBe Right(List.empty)
      }
  }

  // ==================== createGroup tests ====================

  "createGroup" should "create group and return ID" in {
    val groupRepo = mock[GroupRepo[ConnectionIO]]

    (groupRepo
      .insert(_: OrgId, _: GroupData))
      .expects(testOrgId, testGroupData)
      .returning(connPure(Right(testGroupId)))
      .once()

    val endpoints = createEndpoints(groupRepo)
    val backend   = TapirStubInterpreter(SttpBackendStub(implicitly[MonadError[IO]]))
      .whenServerEndpointRunLogic(endpoints.createGroup)
      .backend()

    authedJsonRequest
      .post(uri"http://test/api/v1/orgs/1/groups")
      .body("""{"name":"Test Group","description":"A test group"}""")
      .send(backend)
      .asserting { response =>
        response.code.code shouldBe 201
        response.body shouldBe "1"
      }
  }

  it should "return error when group name already exists" in {
    val groupRepo = mock[GroupRepo[ConnectionIO]]

    (groupRepo
      .insert(_: OrgId, _: GroupData))
      .expects(testOrgId, *)
      .returning(connPure(Left("duplicate")))
      .once()

    val endpoints = createEndpoints(groupRepo)
    val backend   = TapirStubInterpreter(SttpBackendStub(implicitly[MonadError[IO]]))
      .whenServerEndpointRunLogic(endpoints.createGroup)
      .backend()

    authedJsonRequest
      .post(uri"http://test/api/v1/orgs/1/groups")
      .body("""{"name":"Duplicate Group"}""")
      .send(backend)
      .asserting { response =>
        response.code.code shouldBe 400
      }
  }

  // ==================== Plan gate tests ====================

  // ==================== getGroup tests ====================

  "getGroup" should "return group when found" in {
    val groupRepo = mock[GroupRepo[ConnectionIO]]
    (groupRepo.getById)
      .expects(testOrgId, testGroupId)
      .returning(connPure(Some(testGroup)))
      .once()

    (groupRepo.listMembers)
      .expects(testOrgId, testGroupId)
      .returning(connPure(List(testGroupMember)))
      .once()

    val endpoints = createEndpoints(groupRepo)
    val backend   = TapirStubInterpreter(SttpBackendStub(implicitly[MonadError[IO]]))
      .whenServerEndpointRunLogic(endpoints.getGroup)
      .backend()

    authenticatedRequest
      .get(uri"http://test/api/v1/orgs/1/groups/1")
      .send(backend)
      .asserting { response =>
        response.code.code shouldBe 200
        val group = decode[GroupResponse](response.body)
        group.isRight shouldBe true
        group.toOption.get.name shouldBe "Test Group"
      }
  }

  it should "return 404 when group not found" in {
    val groupRepo = mock[GroupRepo[ConnectionIO]]
    (groupRepo.getById)
      .expects(testOrgId, testGroupId)
      .returning(connPure(None))
      .once()

    val endpoints = createEndpoints(groupRepo)
    val backend   = TapirStubInterpreter(SttpBackendStub(implicitly[MonadError[IO]]))
      .whenServerEndpointRunLogic(endpoints.getGroup)
      .backend()

    authenticatedRequest
      .get(uri"http://test/api/v1/orgs/1/groups/1")
      .send(backend)
      .asserting { response =>
        response.code.code shouldBe 400
        response.body should include("not found")
      }
  }

  it should "return 404 when group belongs to different org" in {
    val groupRepo = mock[GroupRepo[ConnectionIO]]
    // The repo now enforces org hierarchy, so it returns None when group doesn't belong to the org
    (groupRepo.getById)
      .expects(testOrgId, testGroupId)
      .returning(connPure(None))
      .once()

    val endpoints = createEndpoints(groupRepo)
    val backend   = TapirStubInterpreter(SttpBackendStub(implicitly[MonadError[IO]]))
      .whenServerEndpointRunLogic(endpoints.getGroup)
      .backend()

    authenticatedRequest
      .get(uri"http://test/api/v1/orgs/1/groups/1")
      .send(backend)
      .asserting { response =>
        response.code.code shouldBe 400
        response.body should include("not found")
      }
  }

  // ==================== updateGroup tests ====================

  "updateGroup" should "update group successfully" in {
    val groupRepo = mock[GroupRepo[ConnectionIO]]

    (groupRepo.getById)
      .expects(testOrgId, testGroupId)
      .returning(connPure(Some(testGroup)))
      .once()

    (groupRepo.update)
      .expects(testOrgId, testGroupId, *)
      .returning(connPure(Right(true)))
      .once()

    val endpoints = createEndpoints(groupRepo)
    val backend   = TapirStubInterpreter(SttpBackendStub(implicitly[MonadError[IO]]))
      .whenServerEndpointRunLogic(endpoints.updateGroup)
      .backend()

    authedJsonRequest
      .put(uri"http://test/api/v1/orgs/1/groups/1")
      .body("""{"name":"Updated Group","description":"Updated description"}""")
      .send(backend)
      .asserting { response =>
        response.code.code shouldBe 204
      }
  }

  it should "return error when trying to rename protected group" in {
    val groupRepo = mock[GroupRepo[ConnectionIO]]

    (groupRepo.getById)
      .expects(testOrgId, groupId(2))
      .returning(connPure(Some(protectedGroup)))
      .once()

    val endpoints = createEndpoints(groupRepo)
    val backend   = TapirStubInterpreter(SttpBackendStub(implicitly[MonadError[IO]]))
      .whenServerEndpointRunLogic(endpoints.updateGroup)
      .backend()

    authedJsonRequest
      .put(uri"http://test/api/v1/orgs/1/groups/2")
      .body("""{"name":"Renamed Admin","description":"Updated"}""")
      .send(backend)
      .asserting { response =>
        response.code.code shouldBe 400
        response.body should include("protected")
      }
  }

  // ==================== deleteGroup tests ====================

  "deleteGroup" should "delete group successfully" in {
    val groupRepo = mock[GroupRepo[ConnectionIO]]

    (groupRepo.getById)
      .expects(testOrgId, testGroupId)
      .returning(connPure(Some(testGroup)))
      .once()

    (groupRepo.listMembers)
      .expects(testOrgId, testGroupId)
      .returning(connPure(List(testGroupMember)))
      .once()

    (groupRepo.delete)
      .expects(testOrgId, testGroupId)
      .returning(connPure(true))
      .once()

    val endpoints = createEndpoints(groupRepo)
    val backend   = TapirStubInterpreter(SttpBackendStub(implicitly[MonadError[IO]]))
      .whenServerEndpointRunLogic(endpoints.deleteGroup)
      .backend()

    authenticatedRequest
      .delete(uri"http://test/api/v1/orgs/1/groups/1")
      .send(backend)
      .asserting { response =>
        response.code.code shouldBe 204
      }
  }

  it should "return error when trying to delete protected group" in {
    val groupRepo = mock[GroupRepo[ConnectionIO]]

    (groupRepo.getById)
      .expects(testOrgId, groupId(2))
      .returning(connPure(Some(protectedGroup)))
      .once()

    val endpoints = createEndpoints(groupRepo)
    val backend   = TapirStubInterpreter(SttpBackendStub(implicitly[MonadError[IO]]))
      .whenServerEndpointRunLogic(endpoints.deleteGroup)
      .backend()

    authenticatedRequest
      .delete(uri"http://test/api/v1/orgs/1/groups/2")
      .send(backend)
      .asserting { response =>
        response.code.code shouldBe 400
        response.body should include("protected")
      }
  }

  // ==================== listGroupMembers tests ====================

  "listGroupMembers" should "return members for valid group" in {
    val groupRepo = mock[GroupRepo[ConnectionIO]]

    (groupRepo.getById)
      .expects(testOrgId, testGroupId)
      .returning(connPure(Some(testGroup)))
      .once()

    (groupRepo.listMembersPaginated)
      .expects(testOrgId, testGroupId, None, 50, 0)
      .returning(connPure((List(testGroupMember), 1)))
      .once()

    val endpoints = createEndpoints(groupRepo)
    val backend   = TapirStubInterpreter(SttpBackendStub(implicitly[MonadError[IO]]))
      .whenServerEndpointRunLogic(endpoints.listGroupMembers)
      .backend()

    authenticatedRequest
      .get(uri"http://test/api/v1/orgs/1/groups/1/members")
      .send(backend)
      .asserting { response =>
        response.code.code shouldBe 200
        val result = decode[PaginatedGroupMembersResponse](response.body)
        result.isRight shouldBe true
        result.toOption.get.items.head.email shouldBe "member@example.com"
        result.toOption.get.total shouldBe 1
      }
  }

  // ==================== addGroupMember tests ====================

  "addGroupMember" should "add member to group" in {
    val groupRepo = mock[GroupRepo[ConnectionIO]]
    val newUserId = userId(3)

    (groupRepo.getById)
      .expects(testOrgId, testGroupId)
      .returning(connPure(Some(testGroup)))
      .once()

    val orgMemberRepo = mock[OrgMemberRepo[ConnectionIO]]
    (orgMemberRepo.isMember).expects(testOrgId, newUserId).returning(connPure(true)).once()

    (groupRepo.addMember)
      .expects(testOrgId, testGroupId, newUserId)
      .returning(connPure(()))
      .once()

    val endpoints = createEndpoints(groupRepo, orgMemberRepo = orgMemberRepo)
    val backend   = TapirStubInterpreter(SttpBackendStub(implicitly[MonadError[IO]]))
      .whenServerEndpointRunLogic(endpoints.addGroupMember)
      .backend()

    authedJsonRequest
      .post(uri"http://test/api/v1/orgs/1/groups/1/members")
      .body("""{"userId":3}""")
      .send(backend)
      .asserting { response =>
        response.code.code shouldBe 201
      }
  }

  it should "reject a user who is not a member of the organization" in {
    // No addMember expectation - nobody should be added
    val groupRepo     = mock[GroupRepo[ConnectionIO]]
    val orgMemberRepo = mock[OrgMemberRepo[ConnectionIO]]

    (groupRepo.getById).expects(testOrgId, testGroupId).returning(connPure(Some(testGroup))).once()
    (orgMemberRepo.isMember).expects(testOrgId, userId(3)).returning(connPure(false)).once()

    val endpoints = createEndpoints(groupRepo, orgMemberRepo = orgMemberRepo)
    val backend   = TapirStubInterpreter(SttpBackendStub(implicitly[MonadError[IO]]))
      .whenServerEndpointRunLogic(endpoints.addGroupMember)
      .backend()

    authedJsonRequest
      .post(uri"http://test/api/v1/orgs/1/groups/1/members")
      .body("""{"userId":3}""")
      .send(backend)
      .asserting { response =>
        response.code.code shouldBe 400
        response.body should include("not a member")
      }
  }

  // ==================== addGroupMembers (batch) tests ====================

  "addGroupMembers" should "add multiple members to group" in {
    val groupRepo = mock[GroupRepo[ConnectionIO]]
    val user2     = userId(2)
    val user3     = userId(3)

    (groupRepo.getById)
      .expects(testOrgId, testGroupId)
      .returning(connPure(Some(testGroup)))
      .once()

    (groupRepo.addMembers)
      .expects(testOrgId, testGroupId, List(user2, user3))
      .returning(connPure(2))
      .once()

    val endpoints = createEndpoints(groupRepo)
    val backend   = TapirStubInterpreter(SttpBackendStub(implicitly[MonadError[IO]]))
      .whenServerEndpointRunLogic(endpoints.addGroupMembers)
      .backend()

    authedJsonRequest
      .post(uri"http://test/api/v1/orgs/1/groups/1/members/batch")
      .body("""{"userIds":[2,3]}""")
      .send(backend)
      .asserting { response =>
        response.code.code shouldBe 200
        val result = decode[AddGroupMembersResponse](response.body)
        result.isRight shouldBe true
        result.toOption.get.addedCount shouldBe 2
      }
  }

  it should "return error when group not found" in {
    val groupRepo = mock[GroupRepo[ConnectionIO]]

    (groupRepo.getById)
      .expects(testOrgId, testGroupId)
      .returning(connPure(None))
      .once()

    val endpoints = createEndpoints(groupRepo)
    val backend   = TapirStubInterpreter(SttpBackendStub(implicitly[MonadError[IO]]))
      .whenServerEndpointRunLogic(endpoints.addGroupMembers)
      .backend()

    authedJsonRequest
      .post(uri"http://test/api/v1/orgs/1/groups/1/members/batch")
      .body("""{"userIds":[2,3]}""")
      .send(backend)
      .asserting { response =>
        response.code.code shouldBe 400
        response.body should include("not found")
      }
  }

  it should "return error when no user IDs provided" in {
    val groupRepo = mock[GroupRepo[ConnectionIO]]

    val endpoints = createEndpoints(groupRepo)
    val backend   = TapirStubInterpreter(SttpBackendStub(implicitly[MonadError[IO]]))
      .whenServerEndpointRunLogic(endpoints.addGroupMembers)
      .backend()

    authedJsonRequest
      .post(uri"http://test/api/v1/orgs/1/groups/1/members/batch")
      .body("""{"userIds":[]}""")
      .send(backend)
      .asserting { response =>
        response.code.code shouldBe 400
        response.body should include("No user IDs")
      }
  }

  // ==================== removeGroupMember tests ====================

  "removeGroupMember" should "remove member from group" in {
    val groupRepo      = mock[GroupRepo[ConnectionIO]]
    val memberToRemove = userId(2)

    (groupRepo.getById)
      .expects(testOrgId, testGroupId)
      .returning(connPure(Some(testGroup)))
      .once()

    (groupRepo.removeMember)
      .expects(testOrgId, testGroupId, memberToRemove)
      .returning(connPure(true))
      .once()

    val endpoints = createEndpoints(groupRepo)
    val backend   = TapirStubInterpreter(SttpBackendStub(implicitly[MonadError[IO]]))
      .whenServerEndpointRunLogic(endpoints.removeGroupMember)
      .backend()

    authenticatedRequest
      .delete(uri"http://test/api/v1/orgs/1/groups/1/members/2")
      .send(backend)
      .asserting { response =>
        response.code.code shouldBe 204
      }
  }

  it should "return error when removing last member from protected group" in {
    val groupRepo  = mock[GroupRepo[ConnectionIO]]
    val lastMember = testGroupMember.copy(userId = userId(2))

    (groupRepo.getById)
      .expects(testOrgId, groupId(2))
      .returning(connPure(Some(protectedGroup)))
      .once()

    (groupRepo.listMembers)
      .expects(testOrgId, groupId(2))
      .returning(connPure(List(lastMember))) // Only one member
      .once()

    val endpoints = createEndpoints(groupRepo)
    val backend   = TapirStubInterpreter(SttpBackendStub(implicitly[MonadError[IO]]))
      .whenServerEndpointRunLogic(endpoints.removeGroupMember)
      .backend()

    authenticatedRequest
      .delete(uri"http://test/api/v1/orgs/1/groups/2/members/2")
      .send(backend)
      .asserting { response =>
        response.code.code shouldBe 400
        response.body should include("last member")
      }
  }

  // ==================== Cross-org membership tests ====================

  "addGroupMember" should "return error when group belongs to different org" in {
    val groupRepo = mock[GroupRepo[ConnectionIO]]

    // Group doesn't belong to this org
    (groupRepo.getById)
      .expects(testOrgId, testGroupId)
      .returning(connPure(None))
      .once()

    val endpoints = createEndpoints(groupRepo)
    val backend   = TapirStubInterpreter(SttpBackendStub(implicitly[MonadError[IO]]))
      .whenServerEndpointRunLogic(endpoints.addGroupMember)
      .backend()

    authedJsonRequest
      .post(uri"http://test/api/v1/orgs/1/groups/1/members")
      .body("""{"userId":3}""")
      .send(backend)
      .asserting { response =>
        response.code.code shouldBe 400
        response.body should include("not found")
      }
  }

  "removeGroupMember" should "return error when group belongs to different org" in {
    val groupRepo = mock[GroupRepo[ConnectionIO]]

    // Group doesn't belong to this org
    (groupRepo.getById)
      .expects(testOrgId, testGroupId)
      .returning(connPure(None))
      .once()

    val endpoints = createEndpoints(groupRepo)
    val backend   = TapirStubInterpreter(SttpBackendStub(implicitly[MonadError[IO]]))
      .whenServerEndpointRunLogic(endpoints.removeGroupMember)
      .backend()

    authenticatedRequest
      .delete(uri"http://test/api/v1/orgs/1/groups/1/members/2")
      .send(backend)
      .asserting { response =>
        response.code.code shouldBe 400
        response.body should include("not found")
      }
  }

  // ==================== Permission verification tests ====================

  "listGroups" should "check Org.Read permission" in {
    val mockPerms = MockPermissionChecks.allowing(Action.Org.Read)
    val groupRepo = mock[GroupRepo[ConnectionIO]]

    (groupRepo.listByOrg)
      .expects(testOrgId)
      .returning(connPure(List.empty))
      .once()

    val endpoints = createEndpoints(groupRepo, permissions = mockPerms)
    val backend   = TapirStubInterpreter(SttpBackendStub(implicitly[MonadError[IO]]))
      .whenServerEndpointRunLogic(endpoints.listGroups)
      .backend()

    authenticatedRequest
      .get(uri"http://test/api/v1/orgs/1/groups")
      .send(backend)
      .asserting { response =>
        response.code.code shouldBe 200
        mockPerms.verifyChecked(Action.Org.Read)
      }
  }

  "createGroup" should "check Org.MemberManage permission" in {
    val mockPerms = MockPermissionChecks.allowing(Action.Org.MemberManage)
    val groupRepo = mock[GroupRepo[ConnectionIO]]

    (groupRepo
      .insert(_: OrgId, _: GroupData))
      .expects(testOrgId, *)
      .returning(connPure(Right(testGroupId)))
      .once()

    val endpoints = createEndpoints(groupRepo, permissions = mockPerms)
    val backend   = TapirStubInterpreter(SttpBackendStub(implicitly[MonadError[IO]]))
      .whenServerEndpointRunLogic(endpoints.createGroup)
      .backend()

    authedJsonRequest
      .post(uri"http://test/api/v1/orgs/1/groups")
      .body("""{"name":"Test Group"}""")
      .send(backend)
      .asserting { response =>
        response.code.code shouldBe 201
        mockPerms.verifyChecked(Action.Org.MemberManage)
      }
  }

  it should "deny with only Org.Read permission" in {
    val mockPerms = MockPermissionChecks.allowing(Action.Org.Read)
    val groupRepo = mock[GroupRepo[ConnectionIO]]

    val endpoints = createEndpoints(groupRepo, permissions = mockPerms)
    val backend   = TapirStubInterpreter(SttpBackendStub(implicitly[MonadError[IO]]))
      .whenServerEndpointRunLogic(endpoints.createGroup)
      .backend()

    authedJsonRequest
      .post(uri"http://test/api/v1/orgs/1/groups")
      .body("""{"name":"Test Group"}""")
      .send(backend)
      .asserting { response =>
        response.code.code shouldBe 400
        response.body should include("Forbidden")
        mockPerms.verifyChecked(Action.Org.MemberManage)
      }
  }

  "deleteGroup" should "check Org.MemberManage permission" in {
    val mockPerms = MockPermissionChecks.allowing(Action.Org.MemberManage)
    val groupRepo = mock[GroupRepo[ConnectionIO]]

    (groupRepo.getById)
      .expects(testOrgId, testGroupId)
      .returning(connPure(Some(testGroup)))
      .once()

    (groupRepo.listMembers)
      .expects(testOrgId, testGroupId)
      .returning(connPure(List.empty))
      .once()

    (groupRepo.delete)
      .expects(testOrgId, testGroupId)
      .returning(connPure(true))
      .once()

    val endpoints = createEndpoints(groupRepo, permissions = mockPerms)
    val backend   = TapirStubInterpreter(SttpBackendStub(implicitly[MonadError[IO]]))
      .whenServerEndpointRunLogic(endpoints.deleteGroup)
      .backend()

    authenticatedRequest
      .delete(uri"http://test/api/v1/orgs/1/groups/1")
      .send(backend)
      .asserting { response =>
        response.code.code shouldBe 204
        mockPerms.verifyChecked(Action.Org.MemberManage)
      }
  }

  // ==================== updateGroupPermissions scope validation tests ====================

  "updateGroupPermissions" should "accept org-level permissions without projectId/envId" in {
    val groupRepo           = mock[GroupRepo[ConnectionIO]]
    val groupPermissionRepo = mock[GroupPermissionRepo[ConnectionIO]]

    (groupRepo.getById)
      .expects(testOrgId, testGroupId)
      .returning(connPure(Some(testGroup)))
      .once()

    (groupPermissionRepo.clearAllPermissions)
      .expects(testOrgId, testGroupId)
      .returning(connPure(0))
      .once()

    (groupPermissionRepo.setActionsAtScope)
      .expects(testOrgId, testGroupId, *, *)
      .returning(connPure(()))
      .anyNumberOfTimes()

    (groupRepo.listMembers)
      .expects(testOrgId, testGroupId)
      .returning(connPure(List.empty))
      .once()

    val endpoints = createEndpoints(groupRepo, groupPermissionRepo)
    val backend   = TapirStubInterpreter(SttpBackendStub(implicitly[MonadError[IO]]))
      .whenServerEndpointRunLogic(endpoints.updateGroupPermissions)
      .backend()

    authedJsonRequest
      .put(uri"http://test/api/v1/orgs/1/groups/1/permissions")
      .body("""{"permissions":[{"action":"org:read"}]}""")
      .send(backend)
      .asserting { response =>
        response.code.code shouldBe 204
      }
  }

  it should "accept project-level permissions when project belongs to org" in {
    val groupRepo           = mock[GroupRepo[ConnectionIO]]
    val groupPermissionRepo = mock[GroupPermissionRepo[ConnectionIO]]

    // ScopeVerifier that allows the specific project
    val scopeVerifier = new ScopeVerifier[IO] {
      override def verifyProjectInOrg(orgId: OrgId, projectId: ProjectId): IO[Boolean] =
        IO.pure(projectId.value == 1 && orgId.value == 1)
      override def verifyEnvInOrgAndProject(orgId: OrgId, projectId: ProjectId, envId: EnvId): IO[Boolean] =
        IO.pure(false)
    }

    (groupRepo.getById)
      .expects(testOrgId, testGroupId)
      .returning(connPure(Some(testGroup)))
      .once()

    (groupPermissionRepo.clearAllPermissions)
      .expects(testOrgId, testGroupId)
      .returning(connPure(0))
      .once()

    (groupPermissionRepo.setActionsAtScope)
      .expects(testOrgId, testGroupId, *, *)
      .returning(connPure(()))
      .anyNumberOfTimes()

    (groupRepo.listMembers)
      .expects(testOrgId, testGroupId)
      .returning(connPure(List.empty))
      .once()

    val endpoints = createEndpoints(groupRepo, groupPermissionRepo, scopeVerifier = scopeVerifier)
    val backend   = TapirStubInterpreter(SttpBackendStub(implicitly[MonadError[IO]]))
      .whenServerEndpointRunLogic(endpoints.updateGroupPermissions)
      .backend()

    authedJsonRequest
      .put(uri"http://test/api/v1/orgs/1/groups/1/permissions")
      .body("""{"permissions":[{"action":"project:read","projectId":1}]}""")
      .send(backend)
      .asserting { response =>
        response.code.code shouldBe 204
      }
  }

  it should "reject project-level permissions when project belongs to different org" in {
    val groupRepo           = mock[GroupRepo[ConnectionIO]]
    val groupPermissionRepo = mock[GroupPermissionRepo[ConnectionIO]]

    // ScopeVerifier that rejects cross-org projects
    val scopeVerifier = new ScopeVerifier[IO] {
      override def verifyProjectInOrg(orgId: OrgId, projectId: ProjectId): IO[Boolean] =
        IO.pure(false) // Project 999 does not belong to org 1
      override def verifyEnvInOrgAndProject(orgId: OrgId, projectId: ProjectId, envId: EnvId): IO[Boolean] =
        IO.pure(false)
    }

    (groupRepo.getById)
      .expects(testOrgId, testGroupId)
      .returning(connPure(Some(testGroup)))
      .once()

    val endpoints = createEndpoints(groupRepo, groupPermissionRepo, scopeVerifier = scopeVerifier)
    val backend   = TapirStubInterpreter(SttpBackendStub(implicitly[MonadError[IO]]))
      .whenServerEndpointRunLogic(endpoints.updateGroupPermissions)
      .backend()

    authedJsonRequest
      .put(uri"http://test/api/v1/orgs/1/groups/1/permissions")
      .body("""{"permissions":[{"action":"project:read","projectId":999}]}""")
      .send(backend)
      .asserting { response =>
        response.code.code shouldBe 400
        response.body should include("Not found")
      }
  }

  it should "accept env-level permissions when hierarchy is valid" in {
    val groupRepo           = mock[GroupRepo[ConnectionIO]]
    val groupPermissionRepo = mock[GroupPermissionRepo[ConnectionIO]]

    // ScopeVerifier that allows the specific env in the hierarchy
    val scopeVerifier = new ScopeVerifier[IO] {
      override def verifyProjectInOrg(orgId: OrgId, projectId: ProjectId): IO[Boolean] =
        IO.pure(true)
      override def verifyEnvInOrgAndProject(orgId: OrgId, projectId: ProjectId, envId: EnvId): IO[Boolean] =
        IO.pure(orgId.value == 1 && projectId.value == 1 && envId.value == 1)
    }

    (groupRepo.getById)
      .expects(testOrgId, testGroupId)
      .returning(connPure(Some(testGroup)))
      .once()

    (groupPermissionRepo.clearAllPermissions)
      .expects(testOrgId, testGroupId)
      .returning(connPure(0))
      .once()

    (groupPermissionRepo.setActionsAtScope)
      .expects(testOrgId, testGroupId, *, *)
      .returning(connPure(()))
      .anyNumberOfTimes()

    (groupRepo.listMembers)
      .expects(testOrgId, testGroupId)
      .returning(connPure(List.empty))
      .once()

    val endpoints = createEndpoints(groupRepo, groupPermissionRepo, scopeVerifier = scopeVerifier)
    val backend   = TapirStubInterpreter(SttpBackendStub(implicitly[MonadError[IO]]))
      .whenServerEndpointRunLogic(endpoints.updateGroupPermissions)
      .backend()

    authedJsonRequest
      .put(uri"http://test/api/v1/orgs/1/groups/1/permissions")
      .body("""{"permissions":[{"action":"env:read","projectId":1,"environmentId":1}]}""")
      .send(backend)
      .asserting { response =>
        response.code.code shouldBe 204
      }
  }

  it should "reject env-level permissions when env belongs to different org" in {
    val groupRepo           = mock[GroupRepo[ConnectionIO]]
    val groupPermissionRepo = mock[GroupPermissionRepo[ConnectionIO]]

    // ScopeVerifier that rejects cross-org environments
    val scopeVerifier = new ScopeVerifier[IO] {
      override def verifyProjectInOrg(orgId: OrgId, projectId: ProjectId): IO[Boolean] =
        IO.pure(true)
      override def verifyEnvInOrgAndProject(orgId: OrgId, projectId: ProjectId, envId: EnvId): IO[Boolean] =
        IO.pure(false) // Environment 999 does not belong to this org/project
    }

    (groupRepo.getById)
      .expects(testOrgId, testGroupId)
      .returning(connPure(Some(testGroup)))
      .once()

    val endpoints = createEndpoints(groupRepo, groupPermissionRepo, scopeVerifier = scopeVerifier)
    val backend   = TapirStubInterpreter(SttpBackendStub(implicitly[MonadError[IO]]))
      .whenServerEndpointRunLogic(endpoints.updateGroupPermissions)
      .backend()

    authedJsonRequest
      .put(uri"http://test/api/v1/orgs/1/groups/1/permissions")
      .body("""{"permissions":[{"action":"env:read","projectId":1,"environmentId":999}]}""")
      .send(backend)
      .asserting { response =>
        response.code.code shouldBe 400
        response.body should include("Not found")
      }
  }

  it should "reject an environmentId without a projectId instead of granting org-wide" in {
    val groupRepo           = mock[GroupRepo[ConnectionIO]]
    val groupPermissionRepo = mock[GroupPermissionRepo[ConnectionIO]]

    (groupRepo.getById)
      .expects(testOrgId, testGroupId)
      .returning(connPure(Some(testGroup)))
      .once()

    // Existing permissions must be left untouched
    (groupPermissionRepo.clearAllPermissions).expects(*, *).never()
    (groupPermissionRepo.setActionsAtScope).expects(*, *, *, *).never()

    val endpoints = createEndpoints(groupRepo, groupPermissionRepo)
    val backend   = TapirStubInterpreter(SttpBackendStub(implicitly[MonadError[IO]]))
      .whenServerEndpointRunLogic(endpoints.updateGroupPermissions)
      .backend()

    authedJsonRequest
      .put(uri"http://test/api/v1/orgs/1/groups/1/permissions")
      .body("""{"permissions":[{"action":"env:manage","environmentId":1}]}""")
      .send(backend)
      .asserting { response =>
        response.code.code shouldBe 400
        response.body should include("projectId is required when environmentId is set")
      }
  }

  it should "reject if any permission in the batch references a cross-org resource" in {
    val groupRepo           = mock[GroupRepo[ConnectionIO]]
    val groupPermissionRepo = mock[GroupPermissionRepo[ConnectionIO]]

    // ScopeVerifier that allows project 1 but rejects project 999
    val scopeVerifier = new ScopeVerifier[IO] {
      override def verifyProjectInOrg(orgId: OrgId, projectId: ProjectId): IO[Boolean] =
        IO.pure(projectId.value == 1)
      override def verifyEnvInOrgAndProject(orgId: OrgId, projectId: ProjectId, envId: EnvId): IO[Boolean] =
        IO.pure(false)
    }

    (groupRepo.getById)
      .expects(testOrgId, testGroupId)
      .returning(connPure(Some(testGroup)))
      .once()

    val endpoints = createEndpoints(groupRepo, groupPermissionRepo, scopeVerifier = scopeVerifier)
    val backend   = TapirStubInterpreter(SttpBackendStub(implicitly[MonadError[IO]]))
      .whenServerEndpointRunLogic(endpoints.updateGroupPermissions)
      .backend()

    // Request includes valid project 1 AND invalid project 999
    authedJsonRequest
      .put(uri"http://test/api/v1/orgs/1/groups/1/permissions")
      .body("""{"permissions":[{"action":"project:read","projectId":1},{"action":"project:read","projectId":999}]}""")
      .send(backend)
      .asserting { response =>
        response.code.code shouldBe 400
        response.body should include("Not found")
      }
  }
}
