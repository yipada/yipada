package yipada.admin.auth

import cats.effect.Async
import cats.syntax.all.*
import cats.~>
import org.typelevel.doobie.ConnectionIO
import yipada.admin.db.{AuditLogRepo, GroupRepo, OrgMemberRepo, OrganizationRepo, UserRepo}
import yipada.admin.http.endpoints.{DeletionPreviewResponse, OrgSummary}
import yipada.admin.model.{AuditAction, EntityType, Organization}
import yipada.core.model.{OrgId, UserId}

trait UserDeletionService[F[_]] {

  /** Compute the same self-delete preview the user sees, but for an arbitrary target. */
  def previewDeletion(targetUserId: UserId): F[DeletionPreviewResponse]

  /**
   * Performs the post-confirmation deletion flow shared by self-delete and admin-delete:
   * sole-admin check, sole-member org cascade, refresh-token revoke,
   * permission-cache invalidate, audit log + hard delete in one transaction.
   *
   * The caller is responsible for authorization (password/email confirmation for self-delete,
   * or system-admin gate for admin-delete).
   */
  def deleteUser(
      actorUserId: UserId,
      targetUserId: UserId,
      beforeJson: String,
  ): F[Either[String, Unit]]
}

class UserDeletionServiceImpl[F[_]: Async](
    userRepo: UserRepo[ConnectionIO],
    orgMemberRepo: OrgMemberRepo[ConnectionIO],
    groupRepo: GroupRepo[ConnectionIO],
    organizationRepo: OrganizationRepo[ConnectionIO],
    auditLogRepo: AuditLogRepo[ConnectionIO],
    refreshTokenService: RefreshTokenService[F],
    permissionService: PermissionService[F],
    transact: ConnectionIO ~> F,
) extends UserDeletionService[F] {

  /** Per-org analysis used by both preview and the deletion flow. */
  private case class OrgState(
      org: Organization,
      memberCount: Int,
      isLastAdmin: Boolean,
      userGroupCount: Int,
  )

  private def analyse(targetUserId: UserId, org: Organization): F[OrgState] =
    for {
      memberCount <- transact(orgMemberRepo.countMembers(org.id))
      adminCount  <- transact(groupRepo.countOrgAdminGroupMembers(org.id))
      userGroups  <- transact(groupRepo.listUserGroups(org.id, targetUserId))
      isUserAdmin = userGroups.exists(_.name == "Administrators")
      isLastAdmin = isUserAdmin && adminCount == 1
    } yield OrgState(org, memberCount, isLastAdmin, userGroups.length)

  private def analyseAll(targetUserId: UserId): F[List[OrgState]] =
    transact(organizationRepo.listByUserId(targetUserId)).flatMap(_.traverse(analyse(targetUserId, _)))

  override def previewDeletion(targetUserId: UserId): F[DeletionPreviewResponse] =
    analyseAll(targetUserId).map { states =>
      val orgsToDelete = states.collect {
        case s if s.memberCount == 1 => OrgSummary(s.org.id, s.org.data.name)
      }
      val orgsRequiringNewAdmin = states.collect {
        case s if s.isLastAdmin && s.memberCount > 1 => OrgSummary(s.org.id, s.org.data.name)
      }
      DeletionPreviewResponse(
        organizationsToDelete = orgsToDelete,
        organizationsRequiringNewAdmin = orgsRequiringNewAdmin,
        groupMemberships = states.map(_.userGroupCount).sum,
        canDelete = orgsRequiringNewAdmin.isEmpty,
      )
    }

  override def deleteUser(
      actorUserId: UserId,
      targetUserId: UserId,
      beforeJson: String,
  ): F[Either[String, Unit]] =
    analyseAll(targetUserId).flatMap { states =>
      val blockingAdmins = states.collect {
        case s if s.isLastAdmin && s.memberCount > 1 => s.org.data.name
      }

      if blockingAdmins.nonEmpty then
        Async[F].pure(
          Left(
            s"User is the last admin of: ${blockingAdmins.mkString(", ")}. Promote another admin before deletion."
          )
        )
      else {
        val orgsToDelete: List[OrgId] = states.collect { case s if s.memberCount == 1 => s.org.id }
        for {
          _ <- orgsToDelete.traverse(orgId => transact(organizationRepo.delete(orgId)))
          _ <- refreshTokenService.revokeAllForUser(targetUserId)
          _ <- permissionService.invalidateUser(targetUserId)
          _ <- transact(
            for {
              _ <- auditLogRepo.insert(
                organizationId = None,
                projectId = None,
                userId = actorUserId,
                action = AuditAction.Delete,
                entityType = EntityType.User,
                entityId = targetUserId.value,
                beforeValue = Some(beforeJson),
                afterValue = None,
              )
              _ <- userRepo.delete(targetUserId)
            } yield ()
          )
        } yield Right(())
      }
    }
}
