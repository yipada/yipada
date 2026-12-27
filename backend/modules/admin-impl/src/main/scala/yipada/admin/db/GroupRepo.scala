package yipada.admin.db

import yipada.admin.model.{Group, GroupData, GroupMember}
import yipada.core.model.{GroupId, OrgId, UserId}

/**
 * Repository for managing groups and their memberships.
 *
 * Groups are collections of users within an organization.
 * Permissions are assigned to groups via GroupPermissionRepo, and users
 * inherit permissions from their group memberships.
 */
trait GroupRepo[F[_]] {
  // Group CRUD
  /** Insert a new group */
  def insert(orgId: OrgId, data: GroupData): F[Either[String, GroupId]]

  /** Insert a new group with protected flag (for system-created groups) */
  def insert(orgId: OrgId, data: GroupData, isProtected: Boolean): F[Either[String, GroupId]]

  /** Update a group */
  def update(orgId: OrgId, id: GroupId, data: GroupData): F[Either[String, Boolean]]

  /** Delete a group */
  def delete(orgId: OrgId, id: GroupId): F[Boolean]

  /** Get a group by ID */
  def getById(orgId: OrgId, id: GroupId): F[Option[Group]]

  /** Get a group by name within an organization */
  def getByName(orgId: OrgId, name: String): F[Option[Group]]

  /** List all groups for an organization */
  def listByOrg(orgId: OrgId): F[List[Group]]

  // Group membership
  /** Add a user to a group. Does nothing unless the user is a member of the organization. */
  def addMember(orgId: OrgId, groupId: GroupId, userId: UserId): F[Unit]

  /** Add multiple users to a group, skipping non-members of the organization. Returns count of newly added members. */
  def addMembers(orgId: OrgId, groupId: GroupId, userIds: List[UserId]): F[Int]

  /** Remove a user from a group */
  def removeMember(orgId: OrgId, groupId: GroupId, userId: UserId): F[Boolean]

  /** List all members of a group */
  def listMembers(orgId: OrgId, groupId: GroupId): F[List[GroupMember]]

  /** List members of a group with search and pagination */
  def listMembersPaginated(
      orgId: OrgId,
      groupId: GroupId,
      search: Option[String],
      limit: Int,
      offset: Int,
  ): F[(List[GroupMember], Int)]

  /** List all groups a user belongs to within an organization */
  def listUserGroups(orgId: OrgId, userId: UserId): F[List[Group]]

  /** Count members in the "Administrators" group for last-admin protection */
  def countOrgAdminGroupMembers(orgId: OrgId): F[Int]

  /** Count distinct members across all groups in an organization */
  def countOrgMembers(orgId: OrgId): F[Int]

  /** Count non-protected groups in an organization */
  def countNonProtectedByOrg(orgId: OrgId): F[Int]
}
