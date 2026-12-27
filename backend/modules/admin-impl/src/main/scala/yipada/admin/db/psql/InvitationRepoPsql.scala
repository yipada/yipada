package yipada.admin.db.psql

import cats.effect.Clock
import cats.implicits.*
import org.typelevel.doobie.*
import org.typelevel.doobie.implicits.*
import yipada.admin.db.InvitationRepo
import yipada.admin.model.Invitation
import yipada.core.model.{Email, GroupId, InvitationId, OrgId, UserId}

import java.security.SecureRandom
import java.time.Instant
import java.util.Base64

class InvitationRepoPsql(clock: Clock[ConnectionIO] = Clock[ConnectionIO])
    extends InvitationRepo[ConnectionIO]
    with DoobieOps {

  private def generateToken(): String = {
    val bytes = new Array[Byte](48) // 48 bytes = 64 base64 chars
    SecureRandom.getInstanceStrong.nextBytes(bytes)
    Base64.getUrlEncoder.withoutPadding.encodeToString(bytes)
  }

  override def create(
      orgId: OrgId,
      email: Email,
      groupIds: List[GroupId],
      invitedBy: UserId,
      expiresAt: Instant,
  ): ConnectionIO[Either[String, (InvitationId, String)]] =
    clock.realTimeInstant.flatMap { ts =>
      val token = generateToken()

      val deleteFinished =
        sql"""DELETE FROM organization_invitations
             |WHERE organization_id = $orgId AND email = $email
             |AND (accepted_at IS NOT NULL OR expires_at <= $ts)""".stripMargin.update.run

      val insertInvitation =
        sql"""INSERT INTO organization_invitations
             |(organization_id, email, token, invited_by, created_at, expires_at)
             |VALUES ($orgId, $email, $token, $invitedBy, $ts, $expiresAt)""".stripMargin.update
          .withUniqueGeneratedKeys[InvitationId]("id")

      deleteFinished >> insertInvitation.attemptSql.flatMap {
        case Right(invitationId) =>
          // Insert group assignments
          val insertGroups = groupIds.traverse_ { groupId =>
            sql"""INSERT INTO invitation_groups (invitation_id, group_id)
                 |VALUES ($invitationId, $groupId)""".stripMargin.update.run
          }
          insertGroups.as(Right((invitationId, token)))
        case Left(e) =>
          val msg =
            if e.getMessage.contains("organization_invitations_organization_id_email_key") then
              "An invitation for this email already exists in this organization"
            else e.getMessage
          Left(msg).pure[ConnectionIO]
      }
    }

  // Base row without groupIds (we'll load those separately)
  private case class InvitationRow(
      id: InvitationId,
      organizationId: OrgId,
      email: Email,
      token: String,
      invitedBy: UserId,
      createdAt: Instant,
      expiresAt: Instant,
      acceptedAt: Option[Instant],
      acceptedBy: Option[UserId],
  )

  private val invitationQuery =
    fr"""SELECT i.id, i.organization_id, i.email, i.token, i.invited_by,
        |i.created_at, i.expires_at, i.accepted_at, i.accepted_by
        |FROM organization_invitations i""".stripMargin

  private def loadGroupIds(invitationId: InvitationId): ConnectionIO[List[GroupId]] =
    sql"""SELECT group_id FROM invitation_groups WHERE invitation_id = $invitationId"""
      .query[GroupId]
      .to[List]

  private def toInvitation(row: InvitationRow, groupIds: List[GroupId]): Invitation =
    Invitation(
      id = row.id,
      organizationId = row.organizationId,
      email = row.email,
      groupIds = groupIds,
      token = row.token,
      invitedBy = row.invitedBy,
      createdAt = row.createdAt,
      expiresAt = row.expiresAt,
      acceptedAt = row.acceptedAt,
      acceptedBy = row.acceptedBy,
    )

  private def loadInvitation(row: InvitationRow): ConnectionIO[Invitation] =
    loadGroupIds(row.id).map(gids => toInvitation(row, gids))

  override def getById(id: InvitationId): ConnectionIO[Option[Invitation]] =
    (invitationQuery ++ fr"WHERE i.id = $id")
      .query[InvitationRow]
      .option
      .flatMap(_.traverse(loadInvitation))

  override def getByToken(token: String): ConnectionIO[Option[Invitation]] =
    (invitationQuery ++ fr"WHERE i.token = $token")
      .query[InvitationRow]
      .option
      .flatMap(_.traverse(loadInvitation))

  override def getByEmailAndOrg(email: Email, orgId: OrgId): ConnectionIO[Option[Invitation]] =
    // Email is normalized, so a plain equality match is case-consistent.
    (invitationQuery ++ fr"WHERE i.email = $email AND i.organization_id = $orgId")
      .query[InvitationRow]
      .option
      .flatMap(_.traverse(loadInvitation))

  override def listByOrg(orgId: OrgId): ConnectionIO[List[Invitation]] =
    (invitationQuery ++ fr"WHERE i.organization_id = $orgId ORDER BY i.created_at DESC")
      .query[InvitationRow]
      .to[List]
      .flatMap(_.traverse(loadInvitation))

  override def listPendingByEmail(email: Email): ConnectionIO[List[Invitation]] =
    clock.realTimeInstant.flatMap { now =>
      (invitationQuery ++
        fr"""WHERE i.email = $email
            |AND i.accepted_at IS NULL
            |AND i.expires_at > $now
            |ORDER BY i.created_at DESC""".stripMargin)
        .query[InvitationRow]
        .to[List]
        .flatMap(_.traverse(loadInvitation))
    }

  override def markAccepted(id: InvitationId, userId: UserId): ConnectionIO[Boolean] =
    clock.realTimeInstant.flatMap { ts =>
      sql"""UPDATE organization_invitations
           |SET accepted_at = $ts, accepted_by = $userId
           |WHERE id = $id AND accepted_at IS NULL""".stripMargin.update.run
        .map(_ > 0)
    }

  override def delete(id: InvitationId): ConnectionIO[Boolean] =
    sql"""DELETE FROM organization_invitations
         |WHERE id = $id""".stripMargin.update.run
      .map(_ > 0)
}
