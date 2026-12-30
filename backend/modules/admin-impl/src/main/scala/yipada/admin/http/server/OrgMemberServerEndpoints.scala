package yipada.admin.http.server

import cats.effect.Async
import cats.syntax.all.*
import cats.~>
import org.typelevel.doobie.ConnectionIO
import sttp.tapir.server.ServerEndpoint
import yipada.admin.auth.{Action, AuthenticatedUser, PermissionService}
import yipada.admin.db.{GroupPermissionRepo, GroupRepo, OrgMemberRepo, OrganizationRepo}
import yipada.admin.http.endpoints.BaseEndpoints.ErrorResponse
import yipada.admin.http.endpoints.OrgMemberEndpoints
import yipada.core.model.{GroupId, OrgId, UserId}

class OrgMemberServerEndpoints[F[_]: Async](
    orgRepo: OrganizationRepo[ConnectionIO],
    groupRepo: GroupRepo[ConnectionIO],
    groupPermissionRepo: GroupPermissionRepo[ConnectionIO],
    orgMemberRepo: OrgMemberRepo[ConnectionIO],
    permissionChecks: PermissionChecks[F],
    permissionService: PermissionService[F],
    securityLogic: String => F[Either[ErrorResponse, AuthenticatedUser]],
    transact: ConnectionIO ~> F,
) {

  val listMembers: ServerEndpoint[Any, F] =
    OrgMemberEndpoints.listMembers
      .serverSecurityLogic(securityLogic)
      .serverLogic { user => (orgId, search, limit, offset) =>
        permissionChecks.requireOrgPermission(user, orgId)(Action.Org.MemberManage) {
          transact(
            orgRepo.listMembersWithGroupsPaginated(orgId, search, limit.getOrElse(50), offset.getOrElse(0))
          ).map { case (items, total) =>
            Right(OrgMemberEndpoints.PaginatedMembersResponse(items, total))
          }
        }
      }

  val removeMember: ServerEndpoint[Any, F] =
    OrgMemberEndpoints.removeMember
      .serverSecurityLogic(securityLogic)
      .serverLogic { user => (orgId, targetUserId) =>
        permissionChecks.requireOrgPermission(user, orgId)(Action.Org.MemberManage) {
          // Prevent self-removal
          if targetUserId == user.id then
            Async[F].pure(Left(ErrorResponse("You cannot remove yourself from the organization")))
          else
            // Check if user is a member of the org
            transact(orgMemberRepo.isMember(orgId, targetUserId)).flatMap { isMember =>
              if !isMember then Async[F].pure(Left(ErrorResponse("User is not a member of this organization")))
              else
                // Get user's groups for admin check and group removal
                transact(groupRepo.listUserGroups(orgId, targetUserId)).flatMap { userGroups =>
                  // Check if removing an Administrators group member
                  val isInOrgAdminGroup = userGroups.exists(_.name == "Administrators")
                  if isInOrgAdminGroup then
                    transact(groupRepo.countOrgAdminGroupMembers(orgId)).flatMap { count =>
                      if count <= 1 then Async[F].pure(Left(ErrorResponse("Cannot remove the last admin")))
                      else removeMemberFromOrg(orgId, targetUserId, userGroups.map(_.id))
                    }
                  else removeMemberFromOrg(orgId, targetUserId, userGroups.map(_.id))
                }
            }
        }
      }

  private def removeMemberFromOrg(
      orgId: OrgId,
      targetUserId: UserId,
      groupIds: List[GroupId],
  ): F[Either[ErrorResponse, Unit]] =
    // Remove user from all groups in this org and from org_members
    transact {
      for {
        _ <- groupIds.traverse_(gId => groupRepo.removeMember(orgId, gId, targetUserId))
        _ <- orgMemberRepo.removeMember(orgId, targetUserId)
      } yield ()
    }.flatTap(_ => permissionService.invalidateUser(targetUserId))
      .map(_ => Right(()))

  val updateMemberGroups: ServerEndpoint[Any, F] =
    OrgMemberEndpoints.updateMemberGroups
      .serverSecurityLogic(securityLogic)
      .serverLogic { user => (orgId, targetUserId, request) =>
        permissionChecks.requireOrgPermission(user, orgId)(Action.Org.MemberManage) {
          transact(orgMemberRepo.isMember(orgId, targetUserId)).flatMap { isMember =>
            if !isMember then Async[F].pure(Left(ErrorResponse("User is not a member of this organization")))
            else
              // Validate all requested group IDs belong to this org
              transact(request.groupIds.traverse(gid => groupRepo.getById(orgId, gid))).flatMap { resolvedGroups =>
                if resolvedGroups.exists(_.isEmpty) then
                  Async[F].pure(Left(ErrorResponse("One or more groups not found in this organization")))
                else
                  // Get current groups and determine what to add/remove
                  transact(groupRepo.listUserGroups(orgId, targetUserId)).flatMap { currentGroups =>
                    val currentGroupIds = currentGroups.map(_.id).toSet
                    val newGroupIds     = request.groupIds.toSet
                    val toRemove        = currentGroupIds -- newGroupIds

                    // Check if removing from "Administrators" group
                    val orgAdminGroup       = currentGroups.find(_.name == "Administrators")
                    val isRemovingFromAdmin = orgAdminGroup.exists(g => toRemove.contains(g.id))

                    if isRemovingFromAdmin then
                      // Check if they're the last admin
                      transact(groupRepo.countOrgAdminGroupMembers(orgId)).flatMap { adminCount =>
                        if adminCount <= 1 then
                          Async[F].pure(Left(ErrorResponse("Cannot remove the last admin from Administrators group")))
                        else performGroupUpdate(user, orgId, targetUserId, currentGroupIds, newGroupIds)
                      }
                    else performGroupUpdate(user, orgId, targetUserId, currentGroupIds, newGroupIds)
                  }
              }
          }
        }
      }

  private def performGroupUpdate(
      user: AuthenticatedUser,
      orgId: OrgId,
      targetUserId: UserId,
      currentGroupIds: Set[GroupId],
      newGroupIds: Set[GroupId],
  ): F[Either[ErrorResponse, Unit]] = {
    val toRemove = currentGroupIds -- newGroupIds
    val toAdd    = newGroupIds -- currentGroupIds
    transact(toAdd.toList.flatTraverse(groupPermissionRepo.listGroupActions(orgId, _))).flatMap { granted =>
      permissionChecks.requireGrantable(user, granted) {
        transact {
          for {
            _ <- toRemove.toList.traverse_(gId => groupRepo.removeMember(orgId, gId, targetUserId))
            _ <- toAdd.toList.traverse_(gId => groupRepo.addMember(orgId, gId, targetUserId))
          } yield ()
        }.flatTap(_ => permissionService.invalidateUser(targetUserId))
          .map(_ => Right(()))
      }
    }
  }

  val all: List[ServerEndpoint[Any, F]] = List(
    listMembers,
    removeMember,
    updateMemberGroups,
  )
}
