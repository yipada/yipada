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
import yipada.admin.db.{AuditLogRepo, GroupPermissionRepo, GroupRepo, OrgMemberRepo, OrganizationRepo}
import yipada.admin.http.Codecs.given
import yipada.admin.http.endpoints.BaseEndpoints.ErrorResponse
import yipada.admin.model.{AuditAction, EntityType, Organization, OrganizationData}
import yipada.core.model.{OrgId, ProjectId, UserId}
import yipada.test.TestSupport

class OrganizationServerEndpointsTest
    extends AsyncFlatSpec
    with AsyncIOSpec
    with Matchers
    with AsyncMockFactory
    with TestSupport
    with DbSupport
    with ServerEndpointTestSupport {

  // Test-specific fixtures
  private val testOrgData = OrganizationData("test-org")
  private val testOrg     = Organization(testOrgId, testOrgData)

  // Mock PermissionService
  private val defaultOrgScope: PermissionScope.Organization = PermissionScope.Organization(testOrgId)
  private def mockPermissionService(
      permissions: Set[ResolvedPermission] = Set(
        ResolvedPermission(Action.Org.Read, defaultOrgScope)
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
      groupRepo: GroupRepo[ConnectionIO] = mock[GroupRepo[ConnectionIO]],
      groupPermissionRepo: GroupPermissionRepo[ConnectionIO] = mock[GroupPermissionRepo[ConnectionIO]],
      orgMemberRepo: OrgMemberRepo[ConnectionIO] = noopOrgMemberRepo,
      auditRepo: AuditLogRepo[ConnectionIO] = mock[AuditLogRepo[ConnectionIO]],
      permissions: PermissionChecks[IO] = allowAllPermissions,
      permissionService: PermissionService[IO] = mockPermissionService(),
      security: String => IO[Either[ErrorResponse, AuthenticatedUser]] = authenticatedAs(testUser),
  ): OrganizationServerEndpoints[IO] =
    OrganizationServerEndpoints(
      orgRepo,
      groupRepo,
      groupPermissionRepo,
      orgMemberRepo,
      auditRepo,
      permissions,
      permissionService,
      security,
      testTransact,
    )

  // ==================== listOrganizations tests ====================

  "listOrganizations" should "return organizations for the user" in {
    val orgRepo = mock[OrganizationRepo[ConnectionIO]]
    (orgRepo.listByUserId)
      .expects(testUser.id)
      .returning(connPure(List(testOrg)))
      .once()

    val endpoints = createEndpoints(orgRepo)
    val backend   = TapirStubInterpreter(SttpBackendStub(implicitly[MonadError[IO]]))
      .whenServerEndpointRunLogic(endpoints.listOrganizations)
      .backend()

    authenticatedRequest
      .get(uri"http://test/api/v1/orgs")
      .send(backend)
      .asserting { response =>
        response.code.code shouldBe 200
        val orgs = decode[List[Organization]](response.body)
        orgs shouldBe Right(List(testOrg))
      }
  }

  it should "return empty list when user has no organizations" in {
    val orgRepo = mock[OrganizationRepo[ConnectionIO]]
    (orgRepo.listByUserId)
      .expects(testUser.id)
      .returning(connPure(List.empty))
      .once()

    val endpoints = createEndpoints(orgRepo)
    val backend   = TapirStubInterpreter(SttpBackendStub(implicitly[MonadError[IO]]))
      .whenServerEndpointRunLogic(endpoints.listOrganizations)
      .backend()

    authenticatedRequest
      .get(uri"http://test/api/v1/orgs")
      .send(backend)
      .asserting { response =>
        response.code.code shouldBe 200
        val orgs = decode[List[Organization]](response.body)
        orgs shouldBe Right(List.empty)
      }
  }

  // ==================== getOrganization tests ====================

  "getOrganization" should "return organization when found" in {
    val orgRepo = mock[OrganizationRepo[ConnectionIO]]
    (orgRepo.getById)
      .expects(testOrgId)
      .returning(connPure(Some(testOrg)))
      .once()

    val endpoints = createEndpoints(orgRepo)
    val backend   = TapirStubInterpreter(SttpBackendStub(implicitly[MonadError[IO]]))
      .whenServerEndpointRunLogic(endpoints.getOrganization)
      .backend()

    authenticatedRequest
      .get(uri"http://test/api/v1/orgs/1")
      .send(backend)
      .asserting { response =>
        response.code.code shouldBe 200
        val org = decode[Organization](response.body)
        org shouldBe Right(testOrg)
      }
  }

  it should "return 404 when organization not found" in {
    val orgRepo = mock[OrganizationRepo[ConnectionIO]]
    (orgRepo.getById)
      .expects(testOrgId)
      .returning(connPure(None))
      .once()

    val endpoints = createEndpoints(orgRepo)
    val backend   = TapirStubInterpreter(SttpBackendStub(implicitly[MonadError[IO]]))
      .whenServerEndpointRunLogic(endpoints.getOrganization)
      .backend()

    authenticatedRequest
      .get(uri"http://test/api/v1/orgs/1")
      .send(backend)
      .asserting { response =>
        response.code.code shouldBe 400
        response.body should include("Not found")
      }
  }

  // ==================== createOrganization tests ====================

  "createOrganization" should "create organization with admin group and return ID" in {
    val orgRepo             = mock[OrganizationRepo[ConnectionIO]]
    val groupRepo           = mock[GroupRepo[ConnectionIO]]
    val groupPermissionRepo = mock[GroupPermissionRepo[ConnectionIO]]
    val orgMemberRepo       = mock[OrgMemberRepo[ConnectionIO]]
    val auditRepo           = mock[AuditLogRepo[ConnectionIO]]
    val adminGroupId        = groupId(1)

    (orgRepo.insert)
      .expects(testOrgData)
      .returning(connPure(Right(testOrgId)))
      .once()

    (groupRepo
      .insert(_: OrgId, _: yipada.admin.model.GroupData, _: Boolean))
      .expects(testOrgId, *, true)
      .returning(connPure(Right(adminGroupId)))
      .once()

    (groupPermissionRepo.assignActions)
      .expects(testOrgId, adminGroupId, *, *)
      .returning(connPure(()))
      .once()

    // The group only accepts org members, so the order matters
    inSequence {
      (orgMemberRepo.addMember)
        .expects(testOrgId, testUser.id)
        .returning(connPure(()))
        .once()

      (groupRepo.addMember)
        .expects(testOrgId, adminGroupId, testUser.id)
        .returning(connPure(()))
        .once()
    }

    (auditRepo.insert)
      .expects(*, *, *, *, *, *, *, *)
      .returning(connPure(auditEntryId(1)))
      .once()

    val endpoints = createEndpoints(orgRepo, groupRepo, groupPermissionRepo, orgMemberRepo, auditRepo)
    val backend   = TapirStubInterpreter(SttpBackendStub(implicitly[MonadError[IO]]))
      .whenServerEndpointRunLogic(endpoints.createOrganization)
      .backend()

    authedJsonRequest
      .post(uri"http://test/api/v1/orgs")
      .body("""{"name":"test-org"}""")
      .send(backend)
      .asserting { response =>
        response.code.code shouldBe 201
        response.body shouldBe "1"
      }
  }

  it should "return error when organization name already exists" in {
    val orgRepo = mock[OrganizationRepo[ConnectionIO]]

    (orgRepo.insert)
      .expects(testOrgData)
      .returning(connPure(Left("duplicate")))
      .once()

    val endpoints = createEndpoints(orgRepo)
    val backend   = TapirStubInterpreter(SttpBackendStub(implicitly[MonadError[IO]]))
      .whenServerEndpointRunLogic(endpoints.createOrganization)
      .backend()

    authedJsonRequest
      .post(uri"http://test/api/v1/orgs")
      .body("""{"name":"test-org"}""")
      .send(backend)
      .asserting { response =>
        response.code.code shouldBe 400
        response.body should include("already exists")
      }
  }

  // ==================== updateOrganization tests ====================

  "updateOrganization" should "update organization successfully" in {
    val orgRepo     = mock[OrganizationRepo[ConnectionIO]]
    val auditRepo   = mock[AuditLogRepo[ConnectionIO]]
    val updatedData = OrganizationData("updated-org")

    (orgRepo.getById)
      .expects(testOrgId)
      .returning(connPure(Some(testOrg)))
      .once()

    (orgRepo.update)
      .expects(testOrgId, updatedData)
      .returning(connPure(Right(1)))
      .once()

    (auditRepo.insert)
      .expects(*, *, *, *, *, *, *, *)
      .returning(connPure(auditEntryId(1)))
      .once()

    val endpoints = createEndpoints(orgRepo, auditRepo = auditRepo)
    val backend   = TapirStubInterpreter(SttpBackendStub(implicitly[MonadError[IO]]))
      .whenServerEndpointRunLogic(endpoints.updateOrganization)
      .backend()

    authedJsonRequest
      .put(uri"http://test/api/v1/orgs/1")
      .body("""{"name":"updated-org"}""")
      .send(backend)
      .asserting { response =>
        response.code.code shouldBe 204
      }
  }

  it should "return error when updating to duplicate name" in {
    val orgRepo     = mock[OrganizationRepo[ConnectionIO]]
    val updatedData = OrganizationData("duplicate-name")

    (orgRepo.getById)
      .expects(testOrgId)
      .returning(connPure(Some(testOrg)))
      .once()

    (orgRepo.update)
      .expects(testOrgId, updatedData)
      .returning(connPure(Left("duplicate")))
      .once()

    val endpoints = createEndpoints(orgRepo)
    val backend   = TapirStubInterpreter(SttpBackendStub(implicitly[MonadError[IO]]))
      .whenServerEndpointRunLogic(endpoints.updateOrganization)
      .backend()

    authedJsonRequest
      .put(uri"http://test/api/v1/orgs/1")
      .body("""{"name":"duplicate-name"}""")
      .send(backend)
      .asserting { response =>
        response.code.code shouldBe 400
        response.body should include("already exists")
      }
  }

  // ==================== deleteOrganization tests ====================

  "deleteOrganization" should "delete organization successfully" in {
    val orgRepo = mock[OrganizationRepo[ConnectionIO]]

    (orgRepo.delete)
      .expects(testOrgId)
      .returning(connPure(true))
      .once()

    val endpoints = createEndpoints(orgRepo)
    val backend   = TapirStubInterpreter(SttpBackendStub(implicitly[MonadError[IO]]))
      .whenServerEndpointRunLogic(endpoints.deleteOrganization)
      .backend()

    authenticatedRequest
      .delete(uri"http://test/api/v1/orgs/1")
      .send(backend)
      .asserting { response =>
        response.code.code shouldBe 204
      }
  }

  it should "return 404 when organization to delete not found" in {
    val orgRepo = mock[OrganizationRepo[ConnectionIO]]

    (orgRepo.delete)
      .expects(testOrgId)
      .returning(connPure(false))
      .once()

    val endpoints = createEndpoints(orgRepo)
    val backend   = TapirStubInterpreter(SttpBackendStub(implicitly[MonadError[IO]]))
      .whenServerEndpointRunLogic(endpoints.deleteOrganization)
      .backend()

    authenticatedRequest
      .delete(uri"http://test/api/v1/orgs/1")
      .send(backend)
      .asserting { response =>
        response.code.code shouldBe 400
        response.body should include("Not found")
      }
  }

  // ==================== Permission verification tests ====================

  "getOrganization" should "check Org.Read permission" in {
    val mockPerms = MockPermissionChecks.allowing(Action.Org.Read)
    val orgRepo   = mock[OrganizationRepo[ConnectionIO]]

    (orgRepo.getById)
      .expects(testOrgId)
      .returning(connPure(Some(testOrg)))
      .once()

    val endpoints = createEndpoints(orgRepo, permissions = mockPerms)
    val backend   = TapirStubInterpreter(SttpBackendStub(implicitly[MonadError[IO]]))
      .whenServerEndpointRunLogic(endpoints.getOrganization)
      .backend()

    authenticatedRequest
      .get(uri"http://test/api/v1/orgs/1")
      .send(backend)
      .asserting { response =>
        response.code.code shouldBe 200
        mockPerms.verifyChecked(Action.Org.Read)
      }
  }

  "updateOrganization" should "check Org.Manage permission" in {
    val mockPerms   = MockPermissionChecks.allowing(Action.Org.Manage)
    val orgRepo     = mock[OrganizationRepo[ConnectionIO]]
    val auditRepo   = mock[AuditLogRepo[ConnectionIO]]
    val updatedData = OrganizationData("updated-org")

    (orgRepo.getById)
      .expects(testOrgId)
      .returning(connPure(Some(testOrg)))
      .once()

    (orgRepo.update)
      .expects(testOrgId, updatedData)
      .returning(connPure(Right(1)))
      .once()

    (auditRepo.insert)
      .expects(*, *, *, *, *, *, *, *)
      .returning(connPure(auditEntryId(1)))
      .once()

    val endpoints = createEndpoints(orgRepo, auditRepo = auditRepo, permissions = mockPerms)
    val backend   = TapirStubInterpreter(SttpBackendStub(implicitly[MonadError[IO]]))
      .whenServerEndpointRunLogic(endpoints.updateOrganization)
      .backend()

    authedJsonRequest
      .put(uri"http://test/api/v1/orgs/1")
      .body("""{"name":"updated-org"}""")
      .send(backend)
      .asserting { response =>
        response.code.code shouldBe 204
        mockPerms.verifyChecked(Action.Org.Manage)
      }
  }

  it should "deny with only Org.Read permission" in {
    val mockPerms = MockPermissionChecks.allowing(Action.Org.Read)
    val orgRepo   = mock[OrganizationRepo[ConnectionIO]]

    val endpoints = createEndpoints(orgRepo, permissions = mockPerms)
    val backend   = TapirStubInterpreter(SttpBackendStub(implicitly[MonadError[IO]]))
      .whenServerEndpointRunLogic(endpoints.updateOrganization)
      .backend()

    authedJsonRequest
      .put(uri"http://test/api/v1/orgs/1")
      .body("""{"name":"updated-org"}""")
      .send(backend)
      .asserting { response =>
        response.code.code shouldBe 400
        response.body should include("Forbidden")
        mockPerms.verifyChecked(Action.Org.Manage)
      }
  }

  "deleteOrganization" should "check Org.Manage permission" in {
    val mockPerms = MockPermissionChecks.allowing(Action.Org.Manage)
    val orgRepo   = mock[OrganizationRepo[ConnectionIO]]

    (orgRepo.delete)
      .expects(testOrgId)
      .returning(connPure(true))
      .once()

    val endpoints = createEndpoints(orgRepo, permissions = mockPerms)
    val backend   = TapirStubInterpreter(SttpBackendStub(implicitly[MonadError[IO]]))
      .whenServerEndpointRunLogic(endpoints.deleteOrganization)
      .backend()

    authenticatedRequest
      .delete(uri"http://test/api/v1/orgs/1")
      .send(backend)
      .asserting { response =>
        response.code.code shouldBe 204
        mockPerms.verifyChecked(Action.Org.Manage)
      }
  }
}
