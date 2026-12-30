package yipada.admin.http.server

import cats.effect.Async
import cats.syntax.all.*
import yipada.admin.auth.{Action, AuthenticatedUser, PermissionScope, PermissionService}
import yipada.admin.http.endpoints.BaseEndpoints.ErrorResponse
import yipada.core.model.{EnvId, OrgId, ProjectId}

/** Permission check results for Tapir server endpoints */
sealed trait PermissionResult
object PermissionResult {
  case object Allowed   extends PermissionResult
  case object Forbidden extends PermissionResult
  case object NotFound  extends PermissionResult
}

/**
 * Permission checking service using fine-grained action-based permissions.
 *
 * All methods are effectful since they may need to load permissions from DB.
 * Includes scope verification to prevent cross-organization access attacks.
 */
class PermissionChecks[F[_]: Async](
    permissionService: PermissionService[F],
    scopeVerifier: ScopeVerifier[F],
) {

  // ==================== Generic action check ====================

  /** Require a specific action at a given scope. */
  private def requireAction[A](
      user: AuthenticatedUser,
      action: Action,
      scope: PermissionScope,
  )(onAllowed: => F[Either[ErrorResponse, A]]): F[Either[ErrorResponse, A]] =
    checkAction(user, action, scope).flatMap {
      case PermissionResult.Allowed   => onAllowed
      case PermissionResult.Forbidden => Async[F].pure(Left(ErrorResponse("Forbidden")))
      case PermissionResult.NotFound  => Async[F].pure(Left(ErrorResponse("Not found")))
    }

  /** Check if user has action at scope. */
  private def checkAction(user: AuthenticatedUser, action: Action, scope: PermissionScope): F[PermissionResult] =
    for {
      hasAccess <- permissionService.hasOrgAccess(user.id, scope.orgId)
      result    <-
        if !hasAccess then Async[F].pure(PermissionResult.NotFound)
        else
          permissionService.hasPermission(user.id, action, scope).map {
            case true  => PermissionResult.Allowed
            case false => PermissionResult.Forbidden
          }
    } yield result

  /** Whether the user has every one of these permissions, at the same or a wider scope. */
  def holdsAll(user: AuthenticatedUser, permissions: List[(Action, PermissionScope)]): F[Boolean] =
    permissions.forallM { case (action, scope) => permissionService.hasPermission(user.id, action, scope) }

  /**
   * Require that the user has every permission they are about to give away, to themselves or someone else.
   * Otherwise managing members would be enough to become an administrator.
   */
  def requireGrantable[A](user: AuthenticatedUser, permissions: List[(Action, PermissionScope)])(
      onAllowed: => F[Either[ErrorResponse, A]]
  ): F[Either[ErrorResponse, A]] =
    holdsAll(user, permissions).flatMap {
      case true  => onAllowed
      case false => Async[F].pure(Left(ErrorResponse("You can only grant permissions that you have yourself")))
    }

  def requireOrgPermission[A](user: AuthenticatedUser, orgId: OrgId)(action: Action.Org)(
      onAllowed: => F[Either[ErrorResponse, A]]
  ): F[Either[ErrorResponse, A]] =
    requireAction(user, action, PermissionScope.Organization(orgId))(onAllowed)

  def requireProjectPermission[A](user: AuthenticatedUser, orgId: OrgId, projectId: ProjectId)(
      action: Action.Project
  )(
      onAllowed: => F[Either[ErrorResponse, A]]
  ): F[Either[ErrorResponse, A]] =
    // Verify that the project belongs to the claimed organization
    scopeVerifier.verifyProjectInOrg(orgId, projectId).flatMap {
      case false => Async[F].pure(Left(ErrorResponse("Not found")))
      case true  => requireAction(user, action, PermissionScope.Project(orgId, projectId))(onAllowed)
    }

  def requireEnvPermission[A](
      user: AuthenticatedUser,
      orgId: OrgId,
      projectId: ProjectId,
      envId: EnvId,
  )(action: Action.Env)(
      onAllowed: => F[Either[ErrorResponse, A]]
  ): F[Either[ErrorResponse, A]] =
    // Verify full hierarchy: env belongs to project which belongs to org (single query)
    scopeVerifier.verifyEnvInOrgAndProject(orgId, projectId, envId).flatMap {
      case false => Async[F].pure(Left(ErrorResponse("Not found")))
      case true  => requireAction(user, action, PermissionScope.Environment(orgId, projectId, envId))(onAllowed)
    }
}
