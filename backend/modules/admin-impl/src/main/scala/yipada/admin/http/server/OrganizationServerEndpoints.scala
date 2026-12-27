package yipada.admin.http.server

import cats.data.EitherT
import cats.effect.Async
import cats.syntax.all.*
import cats.~>
import io.circe.syntax.*
import org.typelevel.doobie.ConnectionIO
import sttp.tapir.server.ServerEndpoint
import yipada.admin.auth.{Action, AuthenticatedUser, PermissionScope, PermissionService}
import yipada.admin.db.{AuditLogRepo, GroupPermissionRepo, GroupRepo, OrgMemberRepo, OrganizationRepo}
import yipada.admin.http.Codecs.given
import yipada.admin.http.endpoints.BaseEndpoints.ErrorResponse
import yipada.admin.http.endpoints.OrganizationEndpoints
import yipada.admin.model.{AuditAction, EntityType, GroupData}

class OrganizationServerEndpoints[F[_]: Async](
    orgRepo: OrganizationRepo[ConnectionIO],
    groupRepo: GroupRepo[ConnectionIO],
    groupPermissionRepo: GroupPermissionRepo[ConnectionIO],
    orgMemberRepo: OrgMemberRepo[ConnectionIO],
    auditRepo: AuditLogRepo[ConnectionIO],
    permissionChecks: PermissionChecks[F],
    permissionService: PermissionService[F],
    securityLogic: String => F[Either[ErrorResponse, AuthenticatedUser]],
    transact: ConnectionIO ~> F,
) {

  val listOrganizations: ServerEndpoint[Any, F] =
    OrganizationEndpoints.listOrganizations
      .serverSecurityLogic(securityLogic)
      .serverLogic { user => _ =>
        // Return only orgs the user belongs to
        transact(orgRepo.listByUserId(user.id)).map(Right(_))
      }

  val getOrganization: ServerEndpoint[Any, F] =
    OrganizationEndpoints.getOrganization
      .serverSecurityLogic(securityLogic)
      .serverLogic { user => orgId =>
        // Any member of the org (at any scope) can view org details
        permissionChecks.requireOrgPermission(user, orgId)(Action.Org.Read) {
          transact(orgRepo.getById(orgId)).map {
            case Some(org) => Right(org)
            case None      => Left(ErrorResponse("Not found"))
          }
        }
      }

  val createOrganization: ServerEndpoint[Any, F] =
    OrganizationEndpoints.createOrganization
      .serverSecurityLogic(securityLogic)
      .serverLogic { user =>
        orgData =>
          val createOrgOp = for {
            orgId <- EitherT(orgRepo.insert(orgData))
            // Create the "Administrators" group with all permissions (protected = cannot be renamed/deleted)
            adminGroupId <- EitherT(
              groupRepo.insert(
                orgId,
                GroupData("Administrators", Some("Full organization administration access")),
                isProtected = true,
              )
            )
            // Grant all actions to the Administrators group at org scope
            scope = PermissionScope.Organization(orgId)
            _ <- EitherT.liftF(
              groupPermissionRepo.assignActions(orgId, adminGroupId, Action.all, scope)
            )
            // Add creator to org_members first, since only org members can be added to a group
            _ <- EitherT.liftF(orgMemberRepo.addMember(orgId, user.id))
            _ <- EitherT.liftF(groupRepo.addMember(orgId, adminGroupId, user.id))
            _ <- EitherT.liftF(
              auditRepo.insert(
                organizationId = Some(orgId),
                projectId = None,
                userId = user.id,
                action = AuditAction.Create,
                entityType = EntityType.Organization,
                entityId = orgId.value,
                beforeValue = None,
                afterValue = Some(orgData.asJson.noSpaces),
              )
            )
          } yield orgId

        transact(createOrgOp.value).flatMap {
          case Right(orgId) =>
            // Invalidate permission cache since we added group membership
            permissionService.invalidateUser(user.id).as(Right(orgId))
          case Left(_) =>
            Async[F].pure(Left(ErrorResponse(s"Organization with name '${orgData.name}' already exists")))
        }
      }

  val updateOrganization: ServerEndpoint[Any, F] =
    OrganizationEndpoints.updateOrganization
      .serverSecurityLogic(securityLogic)
      .serverLogic { user => (orgId, orgData) =>
        permissionChecks.requireOrgPermission(user, orgId)(Action.Org.Manage) {
          transact {
            for {
              before <- orgRepo.getById(orgId)
              result <- orgRepo.update(orgId, orgData)
              _      <- result match {
                case Right(_) =>
                  auditRepo.insert(
                    organizationId = Some(orgId),
                    projectId = None,
                    userId = user.id,
                    action = AuditAction.Update,
                    entityType = EntityType.Organization,
                    entityId = orgId.value,
                    beforeValue = before.map(_.data.asJson.noSpaces),
                    afterValue = Some(orgData.asJson.noSpaces),
                  )
                case Left(_) => ().pure[ConnectionIO]
              }
            } yield result
          }.map {
            case Right(_) => Right(())
            case Left(_)  => Left(ErrorResponse(s"Organization with name '${orgData.name}' already exists"))
          }
        }
      }

  val deleteOrganization: ServerEndpoint[Any, F] =
    OrganizationEndpoints.deleteOrganization
      .serverSecurityLogic(securityLogic)
      .serverLogic { user => orgId =>
        permissionChecks.requireOrgPermission(user, orgId)(Action.Org.Manage) {
          // No audit log for org deletion - the org and all its audit logs are deleted together
          transact(orgRepo.delete(orgId)).map {
            case true  => Right(())
            case false => Left(ErrorResponse("Not found"))
          }
        }
      }

  val all: List[ServerEndpoint[Any, F]] = List(
    listOrganizations,
    getOrganization,
    createOrganization,
    updateOrganization,
    deleteOrganization,
  )
}
