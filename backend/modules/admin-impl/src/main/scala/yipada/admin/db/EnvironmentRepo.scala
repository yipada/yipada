package yipada.admin.db

import yipada.admin.model.{Environment, EnvironmentData}
import yipada.core.db.RepositoryError
import yipada.core.model.{EnvId, OrgId, ProjectId}

trait EnvironmentRepo[F[_]] {
  def insert(orgId: OrgId, projectId: ProjectId, data: EnvironmentData): F[Either[RepositoryError, EnvId]]
  def update(orgId: OrgId, projectId: ProjectId, id: EnvId, data: EnvironmentData): F[Either[RepositoryError, Int]]
  def delete(orgId: OrgId, projectId: ProjectId, id: EnvId): F[Boolean]
  def getById(orgId: OrgId, projectId: ProjectId, id: EnvId): F[Option[Environment]]
  def existsInOrgAndProject(orgId: OrgId, projectId: ProjectId, envId: EnvId): F[Boolean]
  def listByProjectId(orgId: OrgId, projectId: ProjectId): F[List[Environment]]
  def reorder(orgId: OrgId, projectId: ProjectId, envIds: List[EnvId]): F[Int]
  def countByProject(orgId: OrgId, projectId: ProjectId): F[Int]
}
