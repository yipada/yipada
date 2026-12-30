package yipada.admin.http.server

import cats.effect.Async
import cats.syntax.all.*
import cats.~>
import org.typelevel.doobie.ConnectionIO
import sttp.tapir.server.ServerEndpoint
import yipada.admin.auth.{Action, AuthenticatedUser, PermissionScope, PermissionService}
import yipada.admin.db.{GroupPermissionRepo, GroupRepo, OrgMemberRepo}
import yipada.admin.http.endpoints.*
import yipada.admin.http.endpoints.BaseEndpoints.ErrorResponse
import yipada.admin.model.GroupData
import yipada.core.model.{EnvId, OrgId, ProjectId}

import java.time.Instant

class GroupServerEndpoints[F[_]: Async](
    groupRepo: GroupRepo[ConnectionIO],
    groupPermissionRepo: GroupPermissionRepo[ConnectionIO],
    orgMemberRepo: OrgMemberRepo[ConnectionIO],
    permissionChecks: PermissionChecks[F],
    permissionService: PermissionService[F],
    scopeVerifier: ScopeVerifier[F],
    securityLogic: String => F[Either[ErrorResponse, AuthenticatedUser]],
    transact: ConnectionIO ~> F,
) {

  // Group CRUD

  val listGroups: ServerEndpoint[Any, F] =
    GroupEndpoints.listGroups
      .serverSecurityLogic(securityLogic)
      .serverLogic { user => orgId =>
        permissionChecks.requireOrgPermission(user, orgId)(Action.Org.Read) {
          transact(groupRepo.listByOrg(orgId)).flatMap { groups =>
            groups.traverse { group =>
              transact(groupRepo.listMembers(orgId, group.id)).map { members =>
                GroupResponse(
                  id = group.id,
                  name = group.name,
                  description = group.description,
                  memberCount = members.size,
                  isProtected = group.isProtected,
                  createdAt = Instant.now(),
                  updatedAt = Instant.now(),
                )
              }
            }.map(Right(_))
          }
        }
      }

  val createGroup: ServerEndpoint[Any, F] =
    GroupEndpoints.createGroup
      .serverSecurityLogic(securityLogic)
      .serverLogic { user => (orgId, request) =>
        permissionChecks.requireOrgPermission(user, orgId)(Action.Org.MemberManage) {
          val groupData = GroupData(request.name, request.description)
          transact(groupRepo.insert(orgId, groupData)).map {
            case Right(id) => Right(id)
            case Left(err) => Left(ErrorResponse(err))
          }
        }
      }

  val getGroup: ServerEndpoint[Any, F] =
    GroupEndpoints.getGroup
      .serverSecurityLogic(securityLogic)
      .serverLogic { user => (orgId, groupId) =>
        permissionChecks.requireOrgPermission(user, orgId)(Action.Org.MemberManage) {
          transact(groupRepo.getById(orgId, groupId)).flatMap {
            case None        => Async[F].pure(Left(ErrorResponse("Group not found")))
            case Some(group) =>
              transact(groupRepo.listMembers(orgId, group.id)).map { members =>
                Right(
                  GroupResponse(
                    id = group.id,
                    name = group.name,
                    description = group.description,
                    memberCount = members.size,
                    isProtected = group.isProtected,
                    createdAt = Instant.now(),
                    updatedAt = Instant.now(),
                  )
                )
              }
          }
        }
      }

  val updateGroup: ServerEndpoint[Any, F] =
    GroupEndpoints.updateGroup
      .serverSecurityLogic(securityLogic)
      .serverLogic { user => (orgId, groupId, request) =>
        permissionChecks.requireOrgPermission(user, orgId)(Action.Org.MemberManage) {
          transact(groupRepo.getById(orgId, groupId)).flatMap {
            case None => Async[F].pure(Left(ErrorResponse("Group not found")))
            case Some(group) if group.isProtected && request.name != group.name =>
              Async[F].pure(Left(ErrorResponse("Cannot rename a protected group")))
            case Some(_) =>
              val groupData = GroupData(request.name, request.description)
              transact(groupRepo.update(orgId, groupId, groupData)).map {
                case Right(true)  => Right(())
                case Right(false) => Left(ErrorResponse("Group not found"))
                case Left(err)    => Left(ErrorResponse(err))
              }
          }
        }
      }

  val deleteGroup: ServerEndpoint[Any, F] =
    GroupEndpoints.deleteGroup
      .serverSecurityLogic(securityLogic)
      .serverLogic { user => (orgId, groupId) =>
        permissionChecks.requireOrgPermission(user, orgId)(Action.Org.MemberManage) {
          transact(groupRepo.getById(orgId, groupId)).flatMap {
            case None                             => Async[F].pure(Left(ErrorResponse("Group not found")))
            case Some(group) if group.isProtected =>
              Async[F].pure(Left(ErrorResponse("Cannot delete a protected group")))
            case Some(group) =>
              // Get all members to invalidate their permissions
              transact(groupRepo.listMembers(orgId, group.id)).flatMap { members =>
                transact(groupRepo.delete(orgId, groupId)).flatMap {
                  case true =>
                    // Invalidate permissions for all former members
                    members
                      .traverse_(m => permissionService.invalidateUser(m.userId))
                      .map(_ => Right(()))
                  case false =>
                    Async[F].pure(Left(ErrorResponse("Failed to delete group")))
                }
              }
          }
        }
      }

  // Group membership

  val listGroupMembers: ServerEndpoint[Any, F] =
    GroupEndpoints.listGroupMembers
      .serverSecurityLogic(securityLogic)
      .serverLogic { user => (orgId, groupId, search, limitOpt, offsetOpt) =>
        permissionChecks.requireOrgPermission(user, orgId)(Action.Org.MemberManage) {
          val limit  = limitOpt.getOrElse(50)
          val offset = offsetOpt.getOrElse(0)
          transact(groupRepo.getById(orgId, groupId)).flatMap {
            case None    => Async[F].pure(Left(ErrorResponse("Group not found")))
            case Some(_) =>
              transact(groupRepo.listMembersPaginated(orgId, groupId, search, limit, offset)).map {
                case (members, total) =>
                  Right(
                    PaginatedGroupMembersResponse(
                      items = members.map(m =>
                        GroupMemberResponse(
                          userId = m.userId,
                          email = m.email,
                          firstName = m.firstName,
                          lastName = m.lastName,
                          addedAt = Instant.now(),
                        )
                      ),
                      total = total,
                    )
                  )
              }
          }
        }
      }

  val addGroupMember: ServerEndpoint[Any, F] =
    GroupEndpoints.addGroupMember
      .serverSecurityLogic(securityLogic)
      .serverLogic { user => (orgId, groupId, request) =>
        permissionChecks.requireOrgPermission(user, orgId)(Action.Org.MemberManage) {
          transact(groupRepo.getById(orgId, groupId)).flatMap {
            case None    => Async[F].pure(Left(ErrorResponse("Group not found")))
            case Some(_) =>
              transact(orgMemberRepo.isMember(orgId, request.userId)).flatMap {
                case false => Async[F].pure(Left(ErrorResponse("User is not a member of this organization")))
                case true  =>
                  transact(groupPermissionRepo.listGroupActions(orgId, groupId)).flatMap { granted =>
                    permissionChecks.requireGrantable(user, granted) {
                      transact(groupRepo.addMember(orgId, groupId, request.userId))
                        .flatTap(_ => permissionService.invalidateUser(request.userId))
                        .map(_ => Right(()))
                    }
                  }
              }
          }
        }
      }

  val addGroupMembers: ServerEndpoint[Any, F] =
    GroupEndpoints.addGroupMembers
      .serverSecurityLogic(securityLogic)
      .serverLogic { user => (orgId, groupId, request) =>
        permissionChecks.requireOrgPermission(user, orgId)(Action.Org.MemberManage) {
          if (request.userIds.isEmpty)
            Async[F].pure(Left(ErrorResponse("No user IDs provided")))
          else
            transact(groupRepo.getById(orgId, groupId)).flatMap {
              case None    => Async[F].pure(Left(ErrorResponse("Group not found")))
              case Some(_) =>
                transact(groupPermissionRepo.listGroupActions(orgId, groupId)).flatMap { granted =>
                  permissionChecks.requireGrantable(user, granted) {
                    transact(groupRepo.addMembers(orgId, groupId, request.userIds)).flatMap { count =>
                      request.userIds
                        .traverse_(uid => permissionService.invalidateUser(uid))
                        .map(_ => Right(AddGroupMembersResponse(count)))
                    }
                  }
                }
            }
        }
      }

  val removeGroupMember: ServerEndpoint[Any, F] =
    GroupEndpoints.removeGroupMember
      .serverSecurityLogic(securityLogic)
      .serverLogic { user => (orgId, groupId, userId) =>
        permissionChecks.requireOrgPermission(user, orgId)(Action.Org.MemberManage) {
          transact(groupRepo.getById(orgId, groupId)).flatMap {
            case None                             => Async[F].pure(Left(ErrorResponse("Group not found")))
            case Some(group) if group.isProtected =>
              // Protected groups must have at least one member
              transact(groupRepo.listMembers(orgId, groupId)).flatMap { members =>
                if members.size <= 1 then
                  Async[F].pure(Left(ErrorResponse("Cannot remove the last member from a protected group")))
                else
                  transact(groupRepo.removeMember(orgId, groupId, userId))
                    .flatTap(_ => permissionService.invalidateUser(userId))
                    .map {
                      case true  => Right(())
                      case false => Left(ErrorResponse("Member not found"))
                    }
              }
            case Some(_) =>
              transact(groupRepo.removeMember(orgId, groupId, userId))
                .flatTap(_ => permissionService.invalidateUser(userId))
                .map {
                  case true  => Right(())
                  case false => Left(ErrorResponse("Member not found"))
                }
          }
        }
      }

  // Group permissions

  val listGroupPermissions: ServerEndpoint[Any, F] =
    GroupEndpoints.listGroupPermissions
      .serverSecurityLogic(securityLogic)
      .serverLogic { user => (orgId, groupId) =>
        permissionChecks.requireOrgPermission(user, orgId)(Action.Org.MemberManage) {
          transact(groupRepo.getById(orgId, groupId)).flatMap {
            case None    => Async[F].pure(Left(ErrorResponse("Group not found")))
            case Some(_) =>
              transact(groupPermissionRepo.listGroupActions(orgId, groupId)).map { permissions =>
                Right(permissions.map { case (action, scope) =>
                  val (projectId, envId) = scopeToIds(scope)
                  GroupPermissionResponse(
                    action = Action.toDbKey(action),
                    scope = scopeToString(scope),
                    projectId = projectId,
                    projectName = None,
                    environmentId = envId,
                    environmentName = None,
                  )
                })
              }
          }
        }
      }

  val updateGroupPermissions: ServerEndpoint[Any, F] =
    GroupEndpoints.updateGroupPermissions
      .serverSecurityLogic(securityLogic)
      .serverLogic { user => (orgId, groupId, request) =>
        permissionChecks.requireOrgPermission(user, orgId)(Action.Org.MemberManage) {
          transact(groupRepo.getById(orgId, groupId)).flatMap {
            case None                             => Async[F].pure(Left(ErrorResponse("Group not found")))
            case Some(group) if group.isProtected =>
              Async[F].pure(Left(ErrorResponse("Cannot modify permissions of a protected group")))
            case Some(_) =>
              // Validate that all referenced project/environment IDs belong to this org
              val validationResult: F[Option[String]] = request.permissions.collect {
                case entry if entry.projectId.isDefined || entry.environmentId.isDefined =>
                  (entry.projectId, entry.environmentId)
              }
                .distinctBy(identity)
                .foldLeft(Async[F].pure(Option.empty[String])) { case (accF, (projectIdOpt, envIdOpt)) =>
                  accF.flatMap {
                    case Some(err) => Async[F].pure(Some(err)) // Short-circuit on first error
                    case None      =>
                      (projectIdOpt, envIdOpt) match {
                        case (Some(pid), Some(eid)) =>
                          scopeVerifier.verifyEnvInOrgAndProject(orgId, pid, eid).map {
                            case true  => None
                            case false => Some("Not found")
                          }
                        case (Some(pid), None) =>
                          scopeVerifier.verifyProjectInOrg(orgId, pid).map {
                            case true  => None
                            case false => Some("Not found")
                          }
                        case (None, Some(_)) =>
                          // Must not fall back to org-level, that would grant far more than requested
                          Async[F].pure(Some("projectId is required when environmentId is set"))
                        case (None, None) =>
                          // Org-level permission - always valid
                          Async[F].pure(None)
                      }
                  }
                }

              validationResult.flatMap {
                case Some(err) => Async[F].pure(Left(ErrorResponse(err)))
                case None      =>
                  val requested = request.permissions.flatMap { entry =>
                    for {
                      action <- Action.fromDbKey(entry.action)
                      scope  <- idsToScope(orgId, entry.projectId, entry.environmentId)
                    } yield (action, scope)
                  }
                  val actionsByScope = requested.groupMap(_._2)(_._1).view.mapValues(_.toSet).toMap

                  // Clear existing permissions and set new ones
                  val clearExisting = groupPermissionRepo.clearAllPermissions(orgId, groupId)
                  val setNew        = actionsByScope.toList.traverse_ { case (scope, actions) =>
                    groupPermissionRepo.setActionsAtScope(orgId, groupId, actions, scope)
                  }

                  transact(groupPermissionRepo.listGroupActions(orgId, groupId)).flatMap { existing =>
                    // The request replaces everything, so only what the group doesn't already have is a new grant
                    val added = requested.filterNot { case (action, scope) =>
                      existing.exists { case (a, s) => a == action && s.covers(scope) }
                    }
                    permissionChecks.requireGrantable(user, added) {
                      transact(clearExisting >> setNew).flatMap { _ =>
                        // Invalidate all group members
                        transact(groupRepo.listMembers(orgId, groupId)).flatMap { members =>
                          members
                            .traverse_(m => permissionService.invalidateUser(m.userId))
                            .map(_ => Right(()))
                        }
                      }
                    }
                  }
              }
          }
        }
      }

  private def scopeToIds(scope: PermissionScope): (Option[ProjectId], Option[EnvId]) = scope match {
    case PermissionScope.Organization(_)          => (None, None)
    case PermissionScope.Project(_, pid)          => (Some(pid), None)
    case PermissionScope.Environment(_, pid, eid) => (Some(pid), Some(eid))
  }

  private def scopeToString(scope: PermissionScope): String = scope match {
    case _: PermissionScope.Organization => "organization"
    case _: PermissionScope.Project      => "project"
    case _: PermissionScope.Environment  => "environment"
  }

  /** None when an environment is given without its project, which is not a valid scope. */
  private def idsToScope(
      orgId: OrgId,
      projectId: Option[ProjectId],
      envId: Option[EnvId],
  ): Option[PermissionScope] =
    (projectId, envId) match {
      case (None, None)           => Some(PermissionScope.Organization(orgId))
      case (Some(pid), None)      => Some(PermissionScope.Project(orgId, pid))
      case (Some(pid), Some(eid)) => Some(PermissionScope.Environment(orgId, pid, eid))
      case (None, Some(_))        => None
    }

  val all: List[ServerEndpoint[Any, F]] = List(
    listGroups,
    createGroup,
    getGroup,
    updateGroup,
    deleteGroup,
    listGroupMembers,
    addGroupMember,
    addGroupMembers,
    removeGroupMember,
    listGroupPermissions,
    updateGroupPermissions,
  )
}
