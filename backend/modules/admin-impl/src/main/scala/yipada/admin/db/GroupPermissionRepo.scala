package yipada.admin.db

import yipada.admin.auth.{Action, PermissionScope}
import yipada.core.model.{GroupId, OrgId, UserId}

/**
 * Repository for managing group permissions (direct action assignments).
 *
 * Groups can be assigned actions directly at specific scopes.
 * Users inherit these permissions through their group memberships.
 */
trait GroupPermissionRepo[F[_]] {

  /** Assign an action to a group at a specific scope */
  def assignAction(orgId: OrgId, groupId: GroupId, action: Action, scope: PermissionScope): F[Unit]

  /** Remove an action from a group at a specific scope */
  def removeAction(orgId: OrgId, groupId: GroupId, action: Action, scope: PermissionScope): F[Boolean]

  /** List all action assignments for a group (with their scopes) */
  def listGroupActions(orgId: OrgId, groupId: GroupId): F[List[(Action, PermissionScope)]]

  /** Get all actions a user has via group membership */
  def getUserActionsViaGroups(userId: UserId): F[List[(Action, PermissionScope)]]

  /** Assign multiple actions to a group at a specific scope (bulk operation) */
  def assignActions(orgId: OrgId, groupId: GroupId, actions: Set[Action], scope: PermissionScope): F[Unit]

  /** Remove all actions for a group at a specific scope */
  def removeAllActionsAtScope(orgId: OrgId, groupId: GroupId, scope: PermissionScope): F[Int]

  /** Set actions at a scope (replaces all existing actions at that scope) */
  def setActionsAtScope(orgId: OrgId, groupId: GroupId, actions: Set[Action], scope: PermissionScope): F[Unit]

  /** Clear all permissions for a group (across all scopes) */
  def clearAllPermissions(orgId: OrgId, groupId: GroupId): F[Int]
}
