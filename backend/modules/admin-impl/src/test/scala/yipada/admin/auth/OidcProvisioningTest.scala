package yipada.admin.auth

import cats.effect.IO
import cats.effect.testing.scalatest.AsyncIOSpec
import org.scalamock.scalatest.AsyncMockFactory
import org.scalatest.flatspec.AsyncFlatSpec
import org.scalatest.matchers.should.Matchers
import org.typelevel.doobie.ConnectionIO
import org.typelevel.doobie.free.connection.pure as connPure
import org.typelevel.log4cats.Logger
import org.typelevel.log4cats.noop.NoOpLogger
import yipada.admin.DbSupport
import yipada.admin.db.*
import yipada.admin.model.*
import yipada.core.model.Email
import yipada.test.TestSupport

import java.time.Instant

class OidcProvisioningTest
    extends AsyncFlatSpec
    with AsyncIOSpec
    with Matchers
    with AsyncMockFactory
    with TestSupport
    with DbSupport {

  given Logger[IO] = NoOpLogger[IO]

  private val email  = Email.fromStringUnsafe("new.user@example.com")
  private val uid    = userId(7)
  private val org    = Organization(orgId(1), OrganizationData("Acme"))
  private val oidcIn = OidcUser("sub-7", email, "New", "User", emailVerified = true)

  private val existingUser =
    User(uid, UserData(Some("sub-7"), AuthMethod.Oidc, UserDetails(email, "New", "User")))

  private class Repos {
    val users                                             = mock[UserRepo[ConnectionIO]]
    val systemAdmins                                      = mock[SystemAdminRepo[ConnectionIO]]
    val orgs                                              = mock[OrganizationRepo[ConnectionIO]]
    val orgMembers                                        = mock[OrgMemberRepo[ConnectionIO]]
    val groups                                            = mock[GroupRepo[ConnectionIO]]
    val invitations                                       = mock[InvitationRepo[ConnectionIO]]
    def service(config: OidcConfig): OidcProvisioning[IO] =
      new OidcProvisioning[IO](config, users, systemAdmins, orgs, orgMembers, groups, invitations, testTransact)
  }

  private val baseConfig = testOidcConfigFor()

  private def testOidcConfigFor(
      adminEmails: Set[String] = Set.empty,
      defaultOrg: Option[String] = None,
      defaultGroup: Option[String] = None,
      trustEmail: Boolean = false,
  ) =
    OidcConfig(
      issuerUrl = "https://idp.example.com",
      clientId = "client",
      clientSecret = "secret",
      redirectUrl = "https://api.example.com/api/v1/auth/oidc/callback",
      frontendUrl = "https://app.example.com",
      adminEmails = adminEmails,
      defaultOrg = defaultOrg,
      defaultGroup = defaultGroup,
      trustEmail = trustEmail,
    )

  "provision" should "grant system admin to a verified email on the admin list" in {
    val r = new Repos
    r.users.findByExternalId.expects("sub-7").returning(connPure(None)).once()
    r.users.upsertFromOidc.expects("sub-7", email, "New", "User").returning(connPure(uid)).once()
    (r.users.setEmailVerified).expects(uid, true).returning(connPure(true)).once()
    r.systemAdmins.addSystemAdmin.expects(uid).returning(connPure(())).once()
    r.invitations.listPendingByEmail.expects(email).returning(connPure(Nil)).once()

    r.service(testOidcConfigFor(adminEmails = Set("new.user@example.com"))).provision(oidcIn).asserting(_ shouldBe uid)
  }

  it should "not grant system admin when the email is unverified, and skip invitations" in {
    val r = new Repos
    r.users.findByExternalId.expects("sub-7").returning(connPure(None)).once()
    r.users.upsertFromOidc.expects("sub-7", email, "New", "User").returning(connPure(uid)).once()
    (r.users.setEmailVerified).expects(*, *).never()
    r.systemAdmins.addSystemAdmin.expects(*).never()
    r.invitations.listPendingByEmail.expects(*).never()

    r.service(testOidcConfigFor(adminEmails = Set("new.user@example.com")))
      .provision(oidcIn.copy(emailVerified = false))
      .asserting(_ shouldBe uid)
  }

  it should "treat an unverified email as verified with trustEmail" in {
    val r = new Repos
    r.users.findByExternalId.expects("sub-7").returning(connPure(None)).once()
    r.users.upsertFromOidc.expects("sub-7", email, "New", "User").returning(connPure(uid)).once()
    (r.users.setEmailVerified).expects(uid, true).returning(connPure(true)).once()
    r.systemAdmins.addSystemAdmin.expects(uid).returning(connPure(())).once()
    r.invitations.listPendingByEmail.expects(email).returning(connPure(Nil)).once()

    r.service(testOidcConfigFor(adminEmails = Set("new.user@example.com"), trustEmail = true))
      .provision(oidcIn.copy(emailVerified = false))
      .asserting(_ shouldBe uid)
  }

  it should "not make everyone a system admin with trustEmail" in {
    val r = new Repos
    r.users.findByExternalId.expects("sub-7").returning(connPure(None)).once()
    r.users.upsertFromOidc.expects("sub-7", email, "New", "User").returning(connPure(uid)).once()
    (r.users.setEmailVerified).expects(uid, true).returning(connPure(true)).once()
    r.systemAdmins.addSystemAdmin.expects(*).never()
    r.invitations.listPendingByEmail.expects(email).returning(connPure(Nil)).once()

    r.service(testOidcConfigFor(adminEmails = Set("someone.else@example.com"), trustEmail = true))
      .provision(oidcIn.copy(emailVerified = false))
      .asserting(_ shouldBe uid)
  }

  it should "add a first-time user to the default org and group" in {
    val r     = new Repos
    val group = Group(groupId(3), orgId(1), "Members", None)
    r.users.findByExternalId.expects("sub-7").returning(connPure(None)).once()
    r.users.upsertFromOidc.expects("sub-7", email, "New", "User").returning(connPure(uid)).once()
    (r.users.setEmailVerified).expects(uid, true).returning(connPure(true)).once()
    (() => r.orgs.list).expects().returning(connPure(List(org))).once()
    r.orgMembers.addMember.expects(org.id, uid).returning(connPure(())).once()
    r.groups.getByName.expects(org.id, "Members").returning(connPure(Some(group))).once()
    r.groups.addMember.expects(org.id, group.id, uid).returning(connPure(())).once()
    r.invitations.listPendingByEmail.expects(email).returning(connPure(Nil)).once()

    r.service(testOidcConfigFor(defaultOrg = Some("Acme"), defaultGroup = Some("Members")))
      .provision(oidcIn)
      .asserting(_ shouldBe uid)
  }

  it should "not re-add an existing user to the default group on later logins" in {
    val r = new Repos
    r.users.findByExternalId.expects("sub-7").returning(connPure(Some(existingUser))).once()
    r.users.upsertFromOidc.expects("sub-7", email, "New", "User").returning(connPure(uid)).once()
    (r.users.setEmailVerified).expects(uid, true).returning(connPure(true)).once()
    (() => r.orgs.list).expects().never()
    r.invitations.listPendingByEmail.expects(email).returning(connPure(Nil)).once()

    r.service(testOidcConfigFor(defaultOrg = Some("Acme"), defaultGroup = Some("Members")))
      .provision(oidcIn)
      .asserting(_ shouldBe uid)
  }

  it should "accept pending invitations for a verified email" in {
    val r   = new Repos
    val inv = Invitation(
      id = invitationId(1),
      organizationId = orgId(1),
      email = email,
      groupIds = List(groupId(10)),
      token = "t",
      invitedBy = userId(99),
      createdAt = Instant.now(),
      expiresAt = Instant.now().plusSeconds(3600),
      acceptedAt = None,
      acceptedBy = None,
    )
    r.users.findByExternalId.expects("sub-7").returning(connPure(Some(existingUser))).once()
    r.users.upsertFromOidc.expects("sub-7", email, "New", "User").returning(connPure(uid)).once()
    (r.users.setEmailVerified).expects(uid, true).returning(connPure(true)).once()
    r.invitations.listPendingByEmail.expects(email).returning(connPure(List(inv))).once()
    r.orgMembers.addMember.expects(orgId(1), uid).returning(connPure(())).once()
    r.groups.addMember.expects(orgId(1), groupId(10), uid).returning(connPure(())).once()
    r.invitations.markAccepted.expects(inv.id, uid).returning(connPure(true)).once()

    r.service(baseConfig).provision(oidcIn).asserting(_ shouldBe uid)
  }
}
