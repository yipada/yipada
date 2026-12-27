package yipada.admin.db

import yipada.admin.model.Invitation
import yipada.core.model.{Email, GroupId, InvitationId, OrgId, UserId}

import java.time.Instant

trait InvitationRepo[F[_]] {

  /**
   * Create an invitation. An accepted or expired invitation for the same email is replaced, so that a removed member
   * can be invited again. Fails if there already is a pending one.
   */
  def create(
      orgId: OrgId,
      email: Email,
      groupIds: List[GroupId],
      invitedBy: UserId,
      expiresAt: Instant,
  ): F[Either[String, (InvitationId, String)]]

  def getById(id: InvitationId): F[Option[Invitation]]
  def getByToken(token: String): F[Option[Invitation]]
  def getByEmailAndOrg(email: Email, orgId: OrgId): F[Option[Invitation]]
  def listByOrg(orgId: OrgId): F[List[Invitation]]
  def listPendingByEmail(email: Email): F[List[Invitation]]
  def markAccepted(id: InvitationId, userId: UserId): F[Boolean]
  def delete(id: InvitationId): F[Boolean]
}
