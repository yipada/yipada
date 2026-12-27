package yipada.admin.db

import yipada.admin.model.{OrgMemberInfo, Organization, OrganizationData}
import yipada.core.model.{OrgId, UserId}

trait OrganizationRepo[F[_]] {
  def insert(data: OrganizationData): F[Either[String, OrgId]]
  def create(name: String): F[Either[String, OrgId]]
  def update(id: OrgId, data: OrganizationData): F[Either[String, Int]]
  def getById(id: OrgId): F[Option[Organization]]
  def list: F[List[Organization]]
  def listByIds(ids: List[OrgId]): F[List[Organization]]
  def listByUserId(userId: UserId): F[List[Organization]]
  def delete(id: OrgId): F[Boolean]

  /** List all members with their group memberships */
  def listMembersWithGroups(orgId: OrgId): F[List[OrgMemberInfo]]

  /** List members with groups, paginated and searchable */
  def listMembersWithGroupsPaginated(
      orgId: OrgId,
      search: Option[String],
      limit: Int,
      offset: Int,
  ): F[(List[OrgMemberInfo], Int)]
}
