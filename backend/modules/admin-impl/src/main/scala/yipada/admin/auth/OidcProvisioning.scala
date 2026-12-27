package yipada.admin.auth

import cats.effect.Async
import cats.syntax.all.*
import cats.~>
import org.typelevel.doobie.ConnectionIO
import org.typelevel.log4cats.Logger
import yipada.admin.db.{GroupRepo, InvitationRepo, OrgMemberRepo, OrganizationRepo, SystemAdminRepo, UserRepo}
import yipada.core.model.UserId

/**
 * Creates or updates the user for a successful OIDC login and gives new users their initial access:
 *   - emails in `OIDC_ADMIN_EMAILS` become system admins (verified email required),
 *   - first-time users join the configured default organization and group,
 *   - pending invitations for a verified email are accepted.
 *
 * With `OIDC_TRUST_EMAIL`, every email counts as verified.
 */
class OidcProvisioning[F[_]: Async: Logger](
    config: OidcConfig,
    userRepo: UserRepo[ConnectionIO],
    systemAdminRepo: SystemAdminRepo[ConnectionIO],
    organizationRepo: OrganizationRepo[ConnectionIO],
    orgMemberRepo: OrgMemberRepo[ConnectionIO],
    groupRepo: GroupRepo[ConnectionIO],
    invitationRepo: InvitationRepo[ConnectionIO],
    transact: ConnectionIO ~> F,
) {

  def provision(oidcUser: OidcUser): F[UserId] = {
    val user = oidcUser.copy(emailVerified = oidcUser.emailVerified || config.trustEmail)
    for {
      existing <- transact(userRepo.findByExternalId(user.externalId))
      userId   <- transact(userRepo.upsertFromOidc(user.externalId, user.email, user.firstName, user.lastName))
      // Trust the IdP's verification, so features that need a verified email work for SSO users too
      _ <-
        if user.emailVerified then transact(userRepo.setEmailVerified(userId, verified = true)).void else Async[F].unit
      _ <- grantAdminIfListed(userId, user)
      _ <- if existing.isEmpty then addToDefaultGroup(userId) else Async[F].unit
      _ <- acceptInvitations(userId, user)
    } yield userId
  }

  private def grantAdminIfListed(userId: UserId, user: OidcUser): F[Unit] =
    if user.emailVerified && config.adminEmails.contains(user.email.value.toLowerCase) then
      transact(systemAdminRepo.addSystemAdmin(userId))
    else Async[F].unit

  private def addToDefaultGroup(userId: UserId): F[Unit] =
    (config.defaultOrg, config.defaultGroup) match {
      case (Some(orgName), groupName) =>
        transact(organizationRepo.list).flatMap { orgs =>
          orgs.find(_.data.name == orgName) match {
            case None =>
              Logger[F].warn(s"OIDC_DEFAULT_ORG '$orgName' does not exist; user $userId was not added to it")
            case Some(org) =>
              transact(orgMemberRepo.addMember(org.id, userId)) >>
                groupName.traverse_ { name =>
                  transact(groupRepo.getByName(org.id, name)).flatMap {
                    case Some(group) => transact(groupRepo.addMember(org.id, group.id, userId))
                    case None        =>
                      Logger[F].warn(s"OIDC_DEFAULT_GROUP '$name' does not exist in '$orgName'; user $userId not added")
                  }
                }
          }
        }
      case _ => Async[F].unit
    }

  /** Skipped without a verified email: an unverified address must not join organizations that invited it. */
  private def acceptInvitations(userId: UserId, user: OidcUser): F[Unit] =
    if !user.emailVerified then Async[F].unit
    else
      transact(invitationRepo.listPendingByEmail(user.email)).flatMap(_.traverse_ { inv =>
        transact(
          orgMemberRepo.addMember(inv.organizationId, userId) >>
            inv.groupIds.traverse_(gid => groupRepo.addMember(inv.organizationId, gid, userId)) >>
            invitationRepo.markAccepted(inv.id, userId).void
        )
      })
}
