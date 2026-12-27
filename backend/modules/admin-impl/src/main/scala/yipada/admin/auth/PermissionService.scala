package yipada.admin.auth

import cats.effect.{Async, Ref}
import cats.syntax.all.*
import cats.~>
import org.typelevel.doobie.ConnectionIO
import yipada.admin.db.{GroupPermissionRepo, OrgMemberRepo}
import yipada.core.model.{OrgId, UserId}

import scala.concurrent.duration.*

/** Cached permission entry. */
private case class CachedPermissions(
    permissions: Set[ResolvedPermission],
    expiresAt: Long,
)

/**
 * Service for fetching and caching user permissions from the database.
 *
 * Permissions are cached in-memory with a short TTL to balance performance and consistency.
 * Permissions are resolved from group membership (group_members -> group_permissions).
 */
trait PermissionService[F[_]] {

  /** Get all resolved permissions for a user (cached). */
  def getPermissions(userId: UserId): F[Set[ResolvedPermission]]

  /** Check if user has specific action at given scope. */
  def hasPermission(userId: UserId, action: Action, scope: PermissionScope): F[Boolean]

  /** Check if user has any access to an organization. */
  def hasOrgAccess(userId: UserId, orgId: OrgId): F[Boolean]

  /** Invalidate the cache for a specific user. */
  def invalidateUser(userId: UserId): F[Unit]

  /** Invalidate the entire cache. */
  def invalidateAll: F[Unit]
}

object PermissionService {
  def apply[F[_]: Async](
      groupPermissionRepo: GroupPermissionRepo[ConnectionIO],
      orgMemberRepo: OrgMemberRepo[ConnectionIO],
      transact: ConnectionIO ~> F,
      cacheTtl: FiniteDuration = 30.seconds,
  ): F[PermissionService[F]] =
    Ref.of[F, Map[UserId, CachedPermissions]](Map.empty).map { cache =>
      new PermissionService[F] {
        private val ttlMillis = cacheTtl.toMillis

        override def getPermissions(userId: UserId): F[Set[ResolvedPermission]] =
          for {
            now         <- Async[F].realTime.map(_.toMillis)
            cached      <- cache.get
            permissions <- cached.get(userId) match {
              case Some(cp) if cp.expiresAt > now =>
                Async[F].pure(cp.permissions)
              case _ =>
                loadPermissions(userId).flatTap { perms =>
                  cache.update(_ + (userId -> CachedPermissions(perms, now + ttlMillis)))
                }
            }
          } yield permissions

        override def hasPermission(userId: UserId, action: Action, scope: PermissionScope): F[Boolean] =
          getPermissions(userId).map { perms =>
            perms.exists(p => p.action == action && scopeMatches(p.scope, scope))
          }

        override def hasOrgAccess(userId: UserId, orgId: OrgId): F[Boolean] =
          transact(orgMemberRepo.isMember(orgId, userId))

        override def invalidateUser(userId: UserId): F[Unit] =
          cache.update(_ - userId)

        override def invalidateAll: F[Unit] =
          cache.set(Map.empty)

        private def loadPermissions(userId: UserId): F[Set[ResolvedPermission]] =
          transact {
            groupPermissionRepo.getUserActionsViaGroups(userId).map { groupPermissions =>
              groupPermissions.flatMap {
                // Org actions - only at org scope
                case (action: Action.Org, scope: PermissionScope.Organization) =>
                  Some(ResolvedPermission(action, scope))

                // Project actions - at org or project scope
                case (action: Action.Project, scope: PermissionScope.Organization) =>
                  Some(ResolvedPermission(action, scope))
                case (action: Action.Project, scope: PermissionScope.Project) =>
                  Some(ResolvedPermission(action, scope))

                // Env actions - at org, project, or env scope
                case (action: Action.Env, scope: PermissionScope.Organization) =>
                  Some(ResolvedPermission(action, scope))
                case (action: Action.Env, scope: PermissionScope.Project) =>
                  Some(ResolvedPermission(action, scope))
                case (action: Action.Env, scope: PermissionScope.Environment) =>
                  Some(ResolvedPermission(action, scope))

                case _ => None // Illegal combination (e.g., Org action at Project scope)
              }.toSet
            }
          }

        /**
         * Check if granted scope covers the required scope.
         * Org-level permission covers all projects and environments within.
         * Project-level permission covers all environments within.
         */
        private def scopeMatches(granted: PermissionScope, required: PermissionScope): Boolean =
          (granted, required) match {
            // Exact match
            case (PermissionScope.Organization(gOrg), PermissionScope.Organization(rOrg)) =>
              gOrg == rOrg
            case (PermissionScope.Project(gOrg, gProj), PermissionScope.Project(rOrg, rProj)) =>
              gOrg == rOrg && gProj == rProj
            case (PermissionScope.Environment(gOrg, gProj, gEnv), PermissionScope.Environment(rOrg, rProj, rEnv)) =>
              gOrg == rOrg && gProj == rProj && gEnv == rEnv
            // Org covers projects and environments
            case (PermissionScope.Organization(gOrg), PermissionScope.Project(rOrg, _)) =>
              gOrg == rOrg
            case (PermissionScope.Organization(gOrg), PermissionScope.Environment(rOrg, _, _)) =>
              gOrg == rOrg
            // Project covers environments
            case (PermissionScope.Project(gOrg, gProj), PermissionScope.Environment(rOrg, rProj, _)) =>
              gOrg == rOrg && gProj == rProj
            // No other matches
            case _ => false
          }
      }
    }
}
