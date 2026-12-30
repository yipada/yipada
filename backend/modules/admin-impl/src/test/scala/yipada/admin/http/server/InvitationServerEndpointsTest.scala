package yipada.admin.http.server

import cats.effect.IO
import cats.effect.testing.scalatest.AsyncIOSpec
import io.circe.parser.decode
import org.scalamock.scalatest.AsyncMockFactory
import org.scalatest.flatspec.AsyncFlatSpec
import org.scalatest.matchers.should.Matchers
import org.typelevel.doobie.ConnectionIO
import org.typelevel.doobie.free.connection.pure as connPure
import org.typelevel.log4cats.Logger
import org.typelevel.log4cats.noop.NoOpLogger
import sttp.client3.*
import sttp.client3.testing.SttpBackendStub
import sttp.monad.MonadError
import sttp.tapir.server.stub.TapirStubInterpreter
import yipada.admin.DbSupport
import yipada.admin.auth.*
import yipada.admin.db.{GroupPermissionRepo, GroupRepo, InvitationRepo, OrgMemberRepo, OrganizationRepo, UserRepo}
import yipada.admin.email.{EmailConfirmationData, EmailError, EmailService, InvitationEmailData, PasswordResetEmailData}
import yipada.admin.http.endpoints.*
import yipada.admin.http.endpoints.BaseEndpoints.ErrorResponse
import yipada.admin.model.*
import yipada.core.model.{Email, OrgId, UserId}
import yipada.test.TestSupport

import java.time.Instant
import java.time.temporal.ChronoUnit

class InvitationServerEndpointsTest
    extends AsyncFlatSpec
    with AsyncIOSpec
    with Matchers
    with AsyncMockFactory
    with TestSupport
    with DbSupport
    with ServerEndpointTestSupport {

  // Provide a no-op logger for tests
  given Logger[IO] = NoOpLogger[IO]

  // Test-specific fixtures
  private val testInvitationId = invitationId(1)
  private val testToken        = "test-token-123"
  private val inviteeEmail     = Email.fromStringUnsafe("invitee@example.com")
  private val now              = Instant.now()
  private val expiresAt        = now.plus(7, ChronoUnit.DAYS)

  private val testInvitation = Invitation(
    id = testInvitationId,
    organizationId = testOrgId,
    email = inviteeEmail,
    groupIds = List(groupId(1)),
    token = testToken,
    invitedBy = testUser.id,
    createdAt = now,
    expiresAt = expiresAt,
    acceptedAt = None,
    acceptedBy = None,
  )

  private val testGroup = Group(groupId(1), testOrgId, "Developers", None, isProtected = false)

  private val testOrg = Organization(testOrgId, OrganizationData("Test Org"))

  private val inviterUser = User(
    id = testUser.id,
    data = UserData(
      externalId = None,
      authMethod = AuthMethod.Password,
      details = UserDetails(email = Email.fromStringUnsafe("admin@example.com"), firstName = "Admin", lastName = "User"),
    ),
  )

  // Mock PermissionService
  private val noopPermissionService: PermissionService[IO] = new PermissionService[IO] {
    override def getPermissions(userId: UserId): IO[Set[ResolvedPermission]]                        = IO.pure(Set.empty)
    override def hasPermission(userId: UserId, action: Action, scope: PermissionScope): IO[Boolean] =
      IO.pure(false)
    override def hasOrgAccess(userId: UserId, orgId: OrgId): IO[Boolean] = IO.pure(false)
    override def invalidateUser(userId: UserId): IO[Unit]                = IO.unit
    override def invalidateAll: IO[Unit]                                 = IO.unit
  }

  // Mock PasswordAuth
  private val mockPasswordAuth: PasswordAuth[IO] = new PasswordAuth[IO] {
    override def hashPassword(plainText: String): IO[String]                 = IO.pure("hashed-password")
    override def checkPassword(plainText: String, hash: String): IO[Boolean] = IO.pure(true)
  }

  // Mock EmailService (no-op for tests)
  private class TestEmailService(val isEnabled: Boolean, invitationResult: Either[EmailError, Unit])
      extends EmailService[IO] {
    override def sendPasswordReset(data: PasswordResetEmailData): IO[Either[EmailError, Unit]] = IO.pure(Right(()))
    override def sendInvitation(data: InvitationEmailData): IO[Either[EmailError, Unit]] = IO.pure(invitationResult)
    override def sendEmailConfirmation(data: EmailConfirmationData): IO[Either[EmailError, Unit]] = IO.pure(Right(()))
  }

  private val mockEmailService: EmailService[IO] = new TestEmailService(isEnabled = true, Right(()))

  // Noop OrgMemberRepo for tests
  private val noopOrgMemberRepo: OrgMemberRepo[ConnectionIO] = new OrgMemberRepo[ConnectionIO] {
    override def addMember(orgId: OrgId, userId: UserId): ConnectionIO[Unit]       = connPure(())
    override def removeMember(orgId: OrgId, userId: UserId): ConnectionIO[Boolean] = connPure(true)
    override def isMember(orgId: OrgId, userId: UserId): ConnectionIO[Boolean]     = connPure(false)
    override def listByUserId(userId: UserId): ConnectionIO[List[OrgId]]           = connPure(List.empty)
    override def countMembers(orgId: OrgId): ConnectionIO[Int]                     = connPure(0)
  }

  // Helper to create endpoints with mocked dependencies
  private def createEndpoints(
      invitationRepo: InvitationRepo[ConnectionIO],
      orgRepo: OrganizationRepo[ConnectionIO] = mock[OrganizationRepo[ConnectionIO]],
      userRepo: UserRepo[ConnectionIO] = mock[UserRepo[ConnectionIO]],
      groupRepo: GroupRepo[ConnectionIO] = mock[GroupRepo[ConnectionIO]],
      orgMemberRepo: OrgMemberRepo[ConnectionIO] = noopOrgMemberRepo,
      passwordAuth: PasswordAuth[IO] = mockPasswordAuth,
      emailService: EmailService[IO] = mockEmailService,
      permissions: PermissionChecks[IO] = allowAllPermissions,
      groupPermissionRepo: GroupPermissionRepo[ConnectionIO] = new StubGroupPermissionRepo(),
      permissionService: PermissionService[IO] = noopPermissionService,
      security: String => IO[Either[ErrorResponse, AuthenticatedUser]] = authenticatedAs(testUser),
  ): InvitationServerEndpoints[IO] =
    InvitationServerEndpoints(
      invitationRepo,
      orgRepo,
      userRepo,
      groupRepo,
      groupPermissionRepo,
      orgMemberRepo,
      passwordAuth,
      emailService,
      permissions,
      permissionService,
      security,
      testTransact,
    )

  // ==================== createInvitation tests ====================

  "createInvitation" should "create invitation successfully" in {
    val invitationRepo = mock[InvitationRepo[ConnectionIO]]
    val orgRepo        = mock[OrganizationRepo[ConnectionIO]]
    val userRepo       = mock[UserRepo[ConnectionIO]]
    val groupRepo      = mock[GroupRepo[ConnectionIO]]

    (groupRepo.getById)
      .expects(testOrgId, groupId(1))
      .returning(connPure(Some(testGroup)))
      .once()

    // User doesn't exist yet
    (userRepo.findByEmail)
      .expects(inviteeEmail)
      .returning(connPure(None))
      .once()

    // For email sending
    (orgRepo.getById)
      .expects(testOrgId)
      .returning(connPure(Some(testOrg)))
      .once()

    (userRepo.getById)
      .expects(testUser.id)
      .returning(connPure(Some(inviterUser)))
      .once()

    (invitationRepo.create)
      .expects(testOrgId, inviteeEmail, List(groupId(1)), testUser.id, *)
      .returning(connPure(Right((testInvitationId, testToken))))
      .once()

    val endpoints = createEndpoints(invitationRepo, orgRepo, userRepo, groupRepo)
    val backend   = TapirStubInterpreter(SttpBackendStub(implicitly[MonadError[IO]]))
      .whenServerEndpointRunLogic(endpoints.createInvitation)
      .backend()

    authedJsonRequest
      .post(uri"http://test/api/v1/orgs/1/invitations")
      .body("""{"email":"invitee@example.com","groupIds":[1]}""")
      .send(backend)
      .asserting { response =>
        response.code.code shouldBe 201
        val result = decode[CreateInvitationResponse](response.body)
        result.isRight shouldBe true
        result.toOption.get.id shouldBe testInvitationId
        result.toOption.get.emailSent shouldBe true
      }
  }

  private def createInvitationWith(emailService: EmailService[IO]): IO[CreateInvitationResponse] = {
    val invitationRepo = mock[InvitationRepo[ConnectionIO]]
    val orgRepo        = mock[OrganizationRepo[ConnectionIO]]
    val userRepo       = mock[UserRepo[ConnectionIO]]
    val groupRepo      = mock[GroupRepo[ConnectionIO]]
    (groupRepo.getById).expects(*, *).returning(connPure(Some(testGroup)))
    (userRepo.findByEmail).expects(*).returning(connPure(None))
    (orgRepo.getById).expects(*).returning(connPure(Some(testOrg)))
    (userRepo.getById).expects(*).returning(connPure(Some(inviterUser)))
    (invitationRepo.create).expects(*, *, *, *, *).returning(connPure(Right((testInvitationId, testToken))))

    val endpoints = createEndpoints(invitationRepo, orgRepo, userRepo, groupRepo, emailService = emailService)
    val backend   = TapirStubInterpreter(SttpBackendStub(implicitly[MonadError[IO]]))
      .whenServerEndpointRunLogic(endpoints.createInvitation)
      .backend()
    authedJsonRequest
      .post(uri"http://test/api/v1/orgs/1/invitations")
      .body("""{"email":"invitee@example.com","groupIds":[1]}""")
      .send(backend)
      .flatMap(response => IO.fromEither(decode[CreateInvitationResponse](response.body)))
  }

  it should "return the link and emailSent=false when email is not set up" in
    createInvitationWith(new TestEmailService(isEnabled = false, Right(()))).asserting { result =>
      result.emailSent shouldBe false
      result.inviteUrl should endWith(s"/invite/$testToken")
    }

  it should "still create the invitation with emailSent=false when sending fails" in
    createInvitationWith(new TestEmailService(isEnabled = true, Left(EmailError.ServiceUnavailable))).asserting {
      result =>
        result.emailSent shouldBe false
        result.inviteUrl should endWith(s"/invite/$testToken")
    }

  it should "return error when no groups provided" in {
    val invitationRepo = mock[InvitationRepo[ConnectionIO]]

    val endpoints = createEndpoints(invitationRepo)
    val backend   = TapirStubInterpreter(SttpBackendStub(implicitly[MonadError[IO]]))
      .whenServerEndpointRunLogic(endpoints.createInvitation)
      .backend()

    authedJsonRequest
      .post(uri"http://test/api/v1/orgs/1/invitations")
      .body("""{"email":"invitee@example.com","groupIds":[]}""")
      .send(backend)
      .asserting { response =>
        response.code.code shouldBe 400
        response.body should include("At least one group")
      }
  }

  it should "reject when groupIds contain groups from another org" in {
    val invitationRepo = mock[InvitationRepo[ConnectionIO]]
    val groupRepo      = mock[GroupRepo[ConnectionIO]]

    val crossOrgGroupId = groupId(99)

    // Group doesn't belong to this org
    (groupRepo.getById)
      .expects(testOrgId, crossOrgGroupId)
      .returning(connPure(None))
      .once()

    val endpoints = createEndpoints(invitationRepo, groupRepo = groupRepo)
    val backend   = TapirStubInterpreter(SttpBackendStub(implicitly[MonadError[IO]]))
      .whenServerEndpointRunLogic(endpoints.createInvitation)
      .backend()

    authedJsonRequest
      .post(uri"http://test/api/v1/orgs/1/invitations")
      .body("""{"email":"invitee@example.com","groupIds":[99]}""")
      .send(backend)
      .asserting { response =>
        response.code.code shouldBe 400
        response.body should include("not found")
      }
  }

  it should "return error when group not found" in {
    val invitationRepo = mock[InvitationRepo[ConnectionIO]]
    val groupRepo      = mock[GroupRepo[ConnectionIO]]

    (groupRepo.getById)
      .expects(testOrgId, groupId(1))
      .returning(connPure(None))
      .once()

    val endpoints = createEndpoints(invitationRepo, groupRepo = groupRepo)
    val backend   = TapirStubInterpreter(SttpBackendStub(implicitly[MonadError[IO]]))
      .whenServerEndpointRunLogic(endpoints.createInvitation)
      .backend()

    authedJsonRequest
      .post(uri"http://test/api/v1/orgs/1/invitations")
      .body("""{"email":"invitee@example.com","groupIds":[1]}""")
      .send(backend)
      .asserting { response =>
        response.code.code shouldBe 400
        response.body should include("not found")
      }
  }

  it should "return error when inviting existing organization member" in {
    val invitationRepo = mock[InvitationRepo[ConnectionIO]]
    val userRepo       = mock[UserRepo[ConnectionIO]]
    val groupRepo      = mock[GroupRepo[ConnectionIO]]
    val orgMemberRepo  = mock[OrgMemberRepo[ConnectionIO]]

    val existingMember = User(
      id = userId(5),
      data = UserData(
        externalId = None,
        authMethod = AuthMethod.Password,
        details = UserDetails(email = inviteeEmail, firstName = "Existing", lastName = "Member"),
      ),
    )

    (groupRepo.getById)
      .expects(testOrgId, groupId(1))
      .returning(connPure(Some(testGroup)))
      .once()

    (userRepo.findByEmail)
      .expects(inviteeEmail)
      .returning(connPure(Some(existingMember)))
      .once()

    // User is already an org member
    (orgMemberRepo.isMember)
      .expects(testOrgId, userId(5))
      .returning(connPure(true))
      .once()

    val endpoints =
      createEndpoints(invitationRepo, userRepo = userRepo, groupRepo = groupRepo, orgMemberRepo = orgMemberRepo)
    val backend = TapirStubInterpreter(SttpBackendStub(implicitly[MonadError[IO]]))
      .whenServerEndpointRunLogic(endpoints.createInvitation)
      .backend()

    authedJsonRequest
      .post(uri"http://test/api/v1/orgs/1/invitations")
      .body("""{"email":"invitee@example.com","groupIds":[1]}""")
      .send(backend)
      .asserting { response =>
        response.code.code shouldBe 400
        response.body should include("already a member")
      }
  }

  it should "allow inviting user who exists but is not a member of this org" in {
    val invitationRepo = mock[InvitationRepo[ConnectionIO]]
    val orgRepo        = mock[OrganizationRepo[ConnectionIO]]
    val userRepo       = mock[UserRepo[ConnectionIO]]
    val groupRepo      = mock[GroupRepo[ConnectionIO]]
    val orgMemberRepo  = mock[OrgMemberRepo[ConnectionIO]]

    val existingUserNotMember = User(
      id = userId(5),
      data = UserData(
        externalId = None,
        authMethod = AuthMethod.Password,
        details = UserDetails(email = inviteeEmail, firstName = "Existing", lastName = "NonMember"),
      ),
    )

    (groupRepo.getById)
      .expects(testOrgId, groupId(1))
      .returning(connPure(Some(testGroup)))
      .once()

    (userRepo.findByEmail)
      .expects(inviteeEmail)
      .returning(connPure(Some(existingUserNotMember)))
      .once()

    // User is not an org member
    (orgMemberRepo.isMember)
      .expects(testOrgId, userId(5))
      .returning(connPure(false))
      .once()

    // For email sending
    (orgRepo.getById)
      .expects(testOrgId)
      .returning(connPure(Some(testOrg)))
      .once()

    (userRepo.getById)
      .expects(testUser.id)
      .returning(connPure(Some(inviterUser)))
      .once()

    (invitationRepo.create)
      .expects(testOrgId, inviteeEmail, List(groupId(1)), testUser.id, *)
      .returning(connPure(Right((testInvitationId, testToken))))
      .once()

    val endpoints =
      createEndpoints(invitationRepo, orgRepo, userRepo, groupRepo, orgMemberRepo)
    val backend = TapirStubInterpreter(SttpBackendStub(implicitly[MonadError[IO]]))
      .whenServerEndpointRunLogic(endpoints.createInvitation)
      .backend()

    authedJsonRequest
      .post(uri"http://test/api/v1/orgs/1/invitations")
      .body("""{"email":"invitee@example.com","groupIds":[1]}""")
      .send(backend)
      .asserting { response =>
        response.code.code shouldBe 201
      }
  }

  // The invitation is for a group with full access, the caller can only manage members
  private val adminInvitationRepo = {
    val scope = PermissionScope.Organization(testOrgId)
    new StubGroupPermissionRepo(
      Map(groupId(1) -> Action.all.toList.map(_ -> scope), groupId(2) -> List(Action.Org.MemberManage -> scope)),
      callerGroups = List(groupId(2)),
    )
  }

  it should "not let a member manager invite someone to a group with more access than they have" in {
    // No create expectation - no invitation should be made
    val invitationRepo = mock[InvitationRepo[ConnectionIO]]
    val groupRepo      = mock[GroupRepo[ConnectionIO]]
    (groupRepo.getById).expects(testOrgId, groupId(1)).returning(connPure(Some(testGroup))).once()

    realPermissionChecks(adminInvitationRepo, testTransact).flatMap { checks =>
      val endpoints = createEndpoints(
        invitationRepo,
        groupRepo = groupRepo,
        permissions = checks,
        groupPermissionRepo = adminInvitationRepo,
      )
      authedJsonRequest
        .post(uri"http://test/api/v1/orgs/1/invitations")
        .body("""{"email":"invitee@example.com","groupIds":[1]}""")
        .send(
          TapirStubInterpreter(SttpBackendStub(implicitly[MonadError[IO]]))
            .whenServerEndpointRunLogic(endpoints.createInvitation)
            .backend()
        )
    }.asserting { response =>
      response.code.code shouldBe 400
      response.body should include("You can only grant permissions that you have yourself")
    }
  }

  // ==================== listInvitations tests ====================

  "listInvitations" should "return invitations for org" in {
    val invitationRepo = mock[InvitationRepo[ConnectionIO]]
    val groupRepo      = mock[GroupRepo[ConnectionIO]]

    (invitationRepo.listByOrg)
      .expects(testOrgId)
      .returning(connPure(List(testInvitation)))
      .once()

    (groupRepo.getById)
      .expects(testOrgId, groupId(1))
      .returning(connPure(Some(testGroup)))
      .once()

    val endpoints = createEndpoints(invitationRepo, groupRepo = groupRepo)
    val backend   = TapirStubInterpreter(SttpBackendStub(implicitly[MonadError[IO]]))
      .whenServerEndpointRunLogic(endpoints.listInvitations)
      .backend()

    authenticatedRequest
      .get(uri"http://test/api/v1/orgs/1/invitations")
      .send(backend)
      .asserting { response =>
        response.code.code shouldBe 200
        val result = decode[List[InvitationListResponse]](response.body)
        result.isRight shouldBe true
        result.toOption.get.head.email shouldBe inviteeEmail.value
      }
  }

  it should "include the link only for invitations that can still be accepted" in {
    val invitationRepo = mock[InvitationRepo[ConnectionIO]]
    val groupRepo      = mock[GroupRepo[ConnectionIO]]
    val expired        = testInvitation.copy(expiresAt = now.minus(1, ChronoUnit.DAYS))
    val accepted       = testInvitation.copy(acceptedAt = Some(now), acceptedBy = Some(testUser.id))
    (invitationRepo.listByOrg).expects(testOrgId).returning(connPure(List(testInvitation, expired, accepted)))
    (groupRepo.getById).expects(*, *).returning(connPure(Some(testGroup))).anyNumberOfTimes()

    val backend = TapirStubInterpreter(SttpBackendStub(implicitly[MonadError[IO]]))
      .whenServerEndpointRunLogic(createEndpoints(invitationRepo, groupRepo = groupRepo).listInvitations)
      .backend()

    authenticatedRequest.get(uri"http://test/api/v1/orgs/1/invitations").send(backend).asserting { response =>
      decode[List[InvitationListResponse]](response.body).map(_.map(_.inviteUrl)) shouldBe
        Right(List(Some(s"/invite/$testToken"), None, None))
    }
  }

  it should "hide the link from a member manager when the invitation gives more access than they have" in {
    val invitationRepo = mock[InvitationRepo[ConnectionIO]]
    val groupRepo      = mock[GroupRepo[ConnectionIO]]
    (invitationRepo.listByOrg).expects(testOrgId).returning(connPure(List(testInvitation)))
    (groupRepo.getById).expects(*, *).returning(connPure(Some(testGroup))).anyNumberOfTimes()

    realPermissionChecks(adminInvitationRepo, testTransact).flatMap { checks =>
      val endpoints = createEndpoints(
        invitationRepo,
        groupRepo = groupRepo,
        permissions = checks,
        groupPermissionRepo = adminInvitationRepo,
      )
      authenticatedRequest
        .get(uri"http://test/api/v1/orgs/1/invitations")
        .send(
          TapirStubInterpreter(SttpBackendStub(implicitly[MonadError[IO]]))
            .whenServerEndpointRunLogic(endpoints.listInvitations)
            .backend()
        )
    }.asserting { response =>
      decode[List[InvitationListResponse]](response.body).map(_.map(i => (i.email, i.inviteUrl))) shouldBe
        Right(List((inviteeEmail.value, None)))
    }
  }

  it should "return empty list when no invitations" in {
    val invitationRepo = mock[InvitationRepo[ConnectionIO]]

    (invitationRepo.listByOrg)
      .expects(testOrgId)
      .returning(connPure(List.empty))
      .once()

    val endpoints = createEndpoints(invitationRepo)
    val backend   = TapirStubInterpreter(SttpBackendStub(implicitly[MonadError[IO]]))
      .whenServerEndpointRunLogic(endpoints.listInvitations)
      .backend()

    authenticatedRequest
      .get(uri"http://test/api/v1/orgs/1/invitations")
      .send(backend)
      .asserting { response =>
        response.code.code shouldBe 200
        val result = decode[List[InvitationListResponse]](response.body)
        result shouldBe Right(List.empty)
      }
  }

  // ==================== deleteInvitation tests ====================

  "deleteInvitation" should "delete invitation successfully" in {
    val invitationRepo = mock[InvitationRepo[ConnectionIO]]

    (invitationRepo.getById)
      .expects(testInvitationId)
      .returning(connPure(Some(testInvitation)))
      .once()

    (invitationRepo.delete)
      .expects(testInvitationId)
      .returning(connPure(true))
      .once()

    val endpoints = createEndpoints(invitationRepo)
    val backend   = TapirStubInterpreter(SttpBackendStub(implicitly[MonadError[IO]]))
      .whenServerEndpointRunLogic(endpoints.deleteInvitation)
      .backend()

    authenticatedRequest
      .delete(uri"http://test/api/v1/orgs/1/invitations/1")
      .send(backend)
      .asserting { response =>
        response.code.code shouldBe 204
      }
  }

  it should "return error when invitation not found" in {
    val invitationRepo = mock[InvitationRepo[ConnectionIO]]

    (invitationRepo.getById)
      .expects(testInvitationId)
      .returning(connPure(None))
      .once()

    val endpoints = createEndpoints(invitationRepo)
    val backend   = TapirStubInterpreter(SttpBackendStub(implicitly[MonadError[IO]]))
      .whenServerEndpointRunLogic(endpoints.deleteInvitation)
      .backend()

    authenticatedRequest
      .delete(uri"http://test/api/v1/orgs/1/invitations/1")
      .send(backend)
      .asserting { response =>
        response.code.code shouldBe 400
        response.body should include("not found")
      }
  }

  it should "return error when invitation belongs to different org" in {
    val invitationRepo         = mock[InvitationRepo[ConnectionIO]]
    val differentOrgInvitation = testInvitation.copy(organizationId = orgId(999))

    (invitationRepo.getById)
      .expects(testInvitationId)
      .returning(connPure(Some(differentOrgInvitation)))
      .once()

    val endpoints = createEndpoints(invitationRepo)
    val backend   = TapirStubInterpreter(SttpBackendStub(implicitly[MonadError[IO]]))
      .whenServerEndpointRunLogic(endpoints.deleteInvitation)
      .backend()

    authenticatedRequest
      .delete(uri"http://test/api/v1/orgs/1/invitations/1")
      .send(backend)
      .asserting { response =>
        response.code.code shouldBe 400
        response.body should include("not found")
      }
  }

  // ==================== getInvitationByToken tests (public endpoint) ====================

  "getInvitationByToken" should "return invitation details" in {
    val invitationRepo = mock[InvitationRepo[ConnectionIO]]
    val orgRepo        = mock[OrganizationRepo[ConnectionIO]]
    val userRepo       = mock[UserRepo[ConnectionIO]]
    val groupRepo      = mock[GroupRepo[ConnectionIO]]

    (invitationRepo.getByToken)
      .expects(testToken)
      .returning(connPure(Some(testInvitation)))
      .once()

    (orgRepo.getById)
      .expects(testOrgId)
      .returning(connPure(Some(testOrg)))
      .once()

    (userRepo.getById)
      .expects(testUser.id)
      .returning(connPure(Some(inviterUser)))
      .once()

    (userRepo.findByEmail).expects(inviteeEmail).returning(connPure(Some(inviterUser))).once()

    (groupRepo.getById)
      .expects(testOrgId, groupId(1))
      .returning(connPure(Some(testGroup)))
      .once()

    val endpoints = createEndpoints(invitationRepo, orgRepo, userRepo, groupRepo)
    val backend   = TapirStubInterpreter(SttpBackendStub(implicitly[MonadError[IO]]))
      .whenServerEndpointRunLogic(endpoints.getInvitationByToken)
      .backend()

    // Public endpoint - no auth header needed
    basicRequest
      .get(uri"http://test/api/v1/invitations/$testToken")
      .send(backend)
      .asserting { response =>
        response.code.code shouldBe 200
        val result = decode[InvitationDetailsResponse](response.body.getOrElse(""))
        result.isRight shouldBe true
        result.toOption.get.organizationName shouldBe "Test Org"
        result.toOption.get.accountExists shouldBe true
        result.toOption.get.email shouldBe inviteeEmail.value
      }
  }

  it should "return error when token not found" in {
    val invitationRepo = mock[InvitationRepo[ConnectionIO]]

    (invitationRepo.getByToken)
      .expects("invalid-token")
      .returning(connPure(None))
      .once()

    val endpoints = createEndpoints(invitationRepo)
    val backend   = TapirStubInterpreter(SttpBackendStub(implicitly[MonadError[IO]]))
      .whenServerEndpointRunLogic(endpoints.getInvitationByToken)
      .backend()

    basicRequest
      .get(uri"http://test/api/v1/invitations/invalid-token")
      .send(backend)
      .asserting { response =>
        response.code.code shouldBe 400
        response.body.left.getOrElse("") should include("not found")
      }
  }

  // ==================== acceptInvitation tests (public endpoint) ====================

  "acceptInvitation" should "accept invitation and create user successfully" in {
    val invitationRepo = mock[InvitationRepo[ConnectionIO]]
    val userRepo       = mock[UserRepo[ConnectionIO]]
    val groupRepo      = mock[GroupRepo[ConnectionIO]]
    val newUserId      = userId(10)

    (invitationRepo.getByToken)
      .expects(testToken)
      .returning(connPure(Some(testInvitation)))
      .once()

    (userRepo.findByEmail)
      .expects(inviteeEmail)
      .returning(connPure(None))
      .once()

    (userRepo.createPasswordUser)
      .expects(inviteeEmail, "hashed-password", "John", "Doe")
      .returning(connPure(Right(newUserId)))
      .once()

    // Auto-verify email since they proved access by clicking the invite link
    (userRepo.setEmailVerified)
      .expects(newUserId, true)
      .returning(connPure(true))
      .once()

    (groupRepo.addMember)
      .expects(testOrgId, groupId(1), newUserId)
      .returning(connPure(()))
      .once()

    (invitationRepo.markAccepted)
      .expects(testInvitationId, newUserId)
      .returning(connPure(true))
      .once()

    val endpoints = createEndpoints(invitationRepo, userRepo = userRepo, groupRepo = groupRepo)
    val backend   = TapirStubInterpreter(SttpBackendStub(implicitly[MonadError[IO]]))
      .whenServerEndpointRunLogic(endpoints.acceptInvitation)
      .backend()

    basicRequest
      .post(uri"http://test/api/v1/invitations/$testToken/accept")
      .header("Content-Type", "application/json")
      .body("""{"firstName":"John","lastName":"Doe","password":"ValidPassword123!"}""")
      .send(backend)
      .asserting { response =>
        response.code.code shouldBe 200
        val result = decode[AcceptInvitationResponse](response.body.getOrElse(""))
        result.isRight shouldBe true
        result.toOption.get.userId shouldBe newUserId
      }
  }

  it should "return error when invitation not found" in {
    val invitationRepo = mock[InvitationRepo[ConnectionIO]]

    (invitationRepo.getByToken)
      .expects(testToken)
      .returning(connPure(None))
      .once()

    val endpoints = createEndpoints(invitationRepo)
    val backend   = TapirStubInterpreter(SttpBackendStub(implicitly[MonadError[IO]]))
      .whenServerEndpointRunLogic(endpoints.acceptInvitation)
      .backend()

    basicRequest
      .post(uri"http://test/api/v1/invitations/$testToken/accept")
      .header("Content-Type", "application/json")
      .body("""{"firstName":"John","lastName":"Doe","password":"ValidPassword123!"}""")
      .send(backend)
      .asserting { response =>
        response.code.code shouldBe 400
        response.body.left.getOrElse("") should include("not found")
      }
  }

  it should "return error when invitation already accepted" in {
    val invitationRepo     = mock[InvitationRepo[ConnectionIO]]
    val acceptedInvitation = testInvitation.copy(acceptedAt = Some(now))

    (invitationRepo.getByToken)
      .expects(testToken)
      .returning(connPure(Some(acceptedInvitation)))
      .once()

    val endpoints = createEndpoints(invitationRepo)
    val backend   = TapirStubInterpreter(SttpBackendStub(implicitly[MonadError[IO]]))
      .whenServerEndpointRunLogic(endpoints.acceptInvitation)
      .backend()

    basicRequest
      .post(uri"http://test/api/v1/invitations/$testToken/accept")
      .header("Content-Type", "application/json")
      .body("""{"firstName":"John","lastName":"Doe","password":"ValidPassword123!"}""")
      .send(backend)
      .asserting { response =>
        response.code.code shouldBe 400
        response.body.left.getOrElse("") should include("already been accepted")
      }
  }

  it should "require sign-in when the email already has an account" in {
    val invitationRepo = mock[InvitationRepo[ConnectionIO]]
    val userRepo       = mock[UserRepo[ConnectionIO]]
    val groupRepo      = mock[GroupRepo[ConnectionIO]]
    val existingUser   = User(
      id = userId(5),
      data = UserData(
        externalId = None,
        authMethod = AuthMethod.Password,
        details = UserDetails(email = inviteeEmail, firstName = "Existing", lastName = "User"),
      ),
    )

    (invitationRepo.getByToken)
      .expects(testToken)
      .returning(connPure(Some(testInvitation)))
      .once()

    (userRepo.findByEmail)
      .expects(inviteeEmail)
      .returning(connPure(Some(existingUser)))
      .once()

    (groupRepo.addMember).expects(*, *, *).never()
    (invitationRepo.markAccepted).expects(*, *).never()

    val endpoints = createEndpoints(invitationRepo, userRepo = userRepo, groupRepo = groupRepo)
    val backend   = TapirStubInterpreter(SttpBackendStub(implicitly[MonadError[IO]]))
      .whenServerEndpointRunLogic(endpoints.acceptInvitation)
      .backend()

    basicRequest
      .post(uri"http://test/api/v1/invitations/$testToken/accept")
      .header("Content-Type", "application/json")
      .body("""{"firstName":"John","lastName":"Doe","password":"ValidPassword123!"}""")
      .send(backend)
      .asserting { response =>
        response.code.code shouldBe 400
        response.body.left.getOrElse("") should include("Sign in to join")
      }
  }

  // ==================== acceptInvitationAuthenticated tests ====================

  "acceptInvitationAuthenticated" should "accept invitation for authenticated user" in {
    val invitationRepo = mock[InvitationRepo[ConnectionIO]]
    val userRepo       = mock[UserRepo[ConnectionIO]]
    val groupRepo      = mock[GroupRepo[ConnectionIO]]

    // Create invitation for the test user's email
    val userEmail          = Email.fromStringUnsafe("user@example.com")
    val matchingInvitation = testInvitation.copy(email = userEmail)
    val matchingUser       = User(
      id = testUser.id,
      data = UserData(
        externalId = None,
        authMethod = AuthMethod.Password,
        details = UserDetails(email = userEmail, firstName = "Test", lastName = "User"),
      ),
    )

    (invitationRepo.getByToken)
      .expects(testToken)
      .returning(connPure(Some(matchingInvitation)))
      .once()

    (userRepo.getById)
      .expects(testUser.id)
      .returning(connPure(Some(matchingUser)))
      .once()

    (groupRepo.addMember)
      .expects(testOrgId, groupId(1), testUser.id)
      .returning(connPure(()))
      .once()

    (invitationRepo.markAccepted)
      .expects(testInvitationId, testUser.id)
      .returning(connPure(true))
      .once()

    val endpoints = createEndpoints(invitationRepo, userRepo = userRepo, groupRepo = groupRepo)
    val backend   = TapirStubInterpreter(SttpBackendStub(implicitly[MonadError[IO]]))
      .whenServerEndpointRunLogic(endpoints.acceptInvitationAuthenticated)
      .backend()

    authenticatedRequest
      .post(uri"http://test/api/v1/invitations/$testToken/join")
      .send(backend)
      .asserting { response =>
        response.code.code shouldBe 200
        val result = decode[AcceptInvitationResponse](response.body)
        result.isRight shouldBe true
        result.toOption.get.userId shouldBe testUser.id
      }
  }

  it should "return error when email doesn't match" in {
    val invitationRepo = mock[InvitationRepo[ConnectionIO]]
    val userRepo       = mock[UserRepo[ConnectionIO]]

    // User has different email than invitation
    val differentEmailUser = User(
      id = testUser.id,
      data = UserData(
        externalId = None,
        authMethod = AuthMethod.Password,
        details =
          UserDetails(email = Email.fromStringUnsafe("different@example.com"), firstName = "Test", lastName = "User"),
      ),
    )

    (invitationRepo.getByToken)
      .expects(testToken)
      .returning(connPure(Some(testInvitation))) // invitation email: invitee@example.com
      .once()

    (userRepo.getById)
      .expects(testUser.id)
      .returning(connPure(Some(differentEmailUser)))
      .once()

    val endpoints = createEndpoints(invitationRepo, userRepo = userRepo)
    val backend   = TapirStubInterpreter(SttpBackendStub(implicitly[MonadError[IO]]))
      .whenServerEndpointRunLogic(endpoints.acceptInvitationAuthenticated)
      .backend()

    authenticatedRequest
      .post(uri"http://test/api/v1/invitations/$testToken/join")
      .send(backend)
      .asserting { response =>
        response.code.code shouldBe 400
        response.body should include("not your email")
      }
  }

  // ==================== Permission verification tests ====================

  "createInvitation" should "check Org.MemberManage permission" in {
    val mockPerms      = MockPermissionChecks.allowing(Action.Org.MemberManage)
    val invitationRepo = mock[InvitationRepo[ConnectionIO]]
    val orgRepo        = mock[OrganizationRepo[ConnectionIO]]
    val userRepo       = mock[UserRepo[ConnectionIO]]
    val groupRepo      = mock[GroupRepo[ConnectionIO]]

    (groupRepo.getById)
      .expects(testOrgId, groupId(1))
      .returning(connPure(Some(testGroup)))
      .once()

    // User doesn't exist yet
    (userRepo.findByEmail)
      .expects(inviteeEmail)
      .returning(connPure(None))
      .once()

    // For email sending
    (orgRepo.getById)
      .expects(testOrgId)
      .returning(connPure(Some(testOrg)))
      .once()

    (userRepo.getById)
      .expects(testUser.id)
      .returning(connPure(Some(inviterUser)))
      .once()

    (invitationRepo.create)
      .expects(testOrgId, inviteeEmail, List(groupId(1)), testUser.id, *)
      .returning(connPure(Right((testInvitationId, testToken))))
      .once()

    val endpoints = createEndpoints(invitationRepo, orgRepo, userRepo, groupRepo, permissions = mockPerms)
    val backend   = TapirStubInterpreter(SttpBackendStub(implicitly[MonadError[IO]]))
      .whenServerEndpointRunLogic(endpoints.createInvitation)
      .backend()

    authedJsonRequest
      .post(uri"http://test/api/v1/orgs/1/invitations")
      .body("""{"email":"invitee@example.com","groupIds":[1]}""")
      .send(backend)
      .asserting { response =>
        response.code.code shouldBe 201
        mockPerms.verifyChecked(Action.Org.MemberManage)
      }
  }

  it should "deny without Org.MemberManage permission" in {
    val mockPerms      = MockPermissionChecks.allowing(Action.Org.Read)
    val invitationRepo = mock[InvitationRepo[ConnectionIO]]

    val endpoints = createEndpoints(invitationRepo, permissions = mockPerms)
    val backend   = TapirStubInterpreter(SttpBackendStub(implicitly[MonadError[IO]]))
      .whenServerEndpointRunLogic(endpoints.createInvitation)
      .backend()

    authedJsonRequest
      .post(uri"http://test/api/v1/orgs/1/invitations")
      .body("""{"email":"invitee@example.com","groupIds":[1]}""")
      .send(backend)
      .asserting { response =>
        response.code.code shouldBe 400
        response.body should include("Forbidden")
        mockPerms.verifyChecked(Action.Org.MemberManage)
      }
  }

  "listInvitations" should "check Org.MemberManage permission" in {
    val mockPerms      = MockPermissionChecks.allowing(Action.Org.MemberManage)
    val invitationRepo = mock[InvitationRepo[ConnectionIO]]

    (invitationRepo.listByOrg)
      .expects(testOrgId)
      .returning(connPure(List.empty))
      .once()

    val endpoints = createEndpoints(invitationRepo, permissions = mockPerms)
    val backend   = TapirStubInterpreter(SttpBackendStub(implicitly[MonadError[IO]]))
      .whenServerEndpointRunLogic(endpoints.listInvitations)
      .backend()

    authenticatedRequest
      .get(uri"http://test/api/v1/orgs/1/invitations")
      .send(backend)
      .asserting { response =>
        response.code.code shouldBe 200
        mockPerms.verifyChecked(Action.Org.MemberManage)
      }
  }

  "deleteInvitation" should "check Org.MemberManage permission" in {
    val mockPerms      = MockPermissionChecks.allowing(Action.Org.MemberManage)
    val invitationRepo = mock[InvitationRepo[ConnectionIO]]

    (invitationRepo.getById)
      .expects(testInvitationId)
      .returning(connPure(Some(testInvitation)))
      .once()

    (invitationRepo.delete)
      .expects(testInvitationId)
      .returning(connPure(true))
      .once()

    val endpoints = createEndpoints(invitationRepo, permissions = mockPerms)
    val backend   = TapirStubInterpreter(SttpBackendStub(implicitly[MonadError[IO]]))
      .whenServerEndpointRunLogic(endpoints.deleteInvitation)
      .backend()

    authenticatedRequest
      .delete(uri"http://test/api/v1/orgs/1/invitations/1")
      .send(backend)
      .asserting { response =>
        response.code.code shouldBe 204
        mockPerms.verifyChecked(Action.Org.MemberManage)
      }
  }
}
