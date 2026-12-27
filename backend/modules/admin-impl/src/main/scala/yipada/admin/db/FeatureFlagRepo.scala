package yipada.admin.db

import yipada.admin.model.DeletedFeatureFlag
import yipada.core.db.RepositoryError
import yipada.core.model.{FeatureFlag, FeatureFlagData, FeatureFlagId, OrgId, ProjectId, UserId}

trait FeatureFlagRepo[F[_]] {
  def insert(orgId: OrgId, projectId: ProjectId, data: FeatureFlagData): F[Either[RepositoryError, FeatureFlagId]]
  def update(
      orgId: OrgId,
      projectId: ProjectId,
      id: FeatureFlagId,
      data: FeatureFlagData,
  ): F[Either[RepositoryError, Int]]
  def delete(orgId: OrgId, projectId: ProjectId, id: FeatureFlagId, userId: UserId): F[Boolean]
  def restore(orgId: OrgId, projectId: ProjectId, id: FeatureFlagId): F[Either[RepositoryError, Boolean]]
  def getById(orgId: OrgId, projectId: ProjectId, id: FeatureFlagId): F[Option[FeatureFlag]]
  def listByProjectId(orgId: OrgId, projectId: ProjectId): F[List[FeatureFlag]]
  def listByProjectIdPaginated(
      orgId: OrgId,
      projectId: ProjectId,
      search: Option[String],
      limit: Int,
      offset: Int,
  ): F[(List[FeatureFlag], Int)]
  def listDeletedByProjectId(orgId: OrgId, projectId: ProjectId): F[List[DeletedFeatureFlag]]
  def listDeletedByProjectIdPaginated(
      orgId: OrgId,
      projectId: ProjectId,
      search: Option[String],
      limit: Int,
      offset: Int,
  ): F[(List[DeletedFeatureFlag], Int)]
  def countByOrg(orgId: OrgId): F[Int]
}
