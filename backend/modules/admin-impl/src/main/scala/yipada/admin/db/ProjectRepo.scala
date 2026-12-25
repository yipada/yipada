package yipada.admin.db

import yipada.admin.model.{Project, ProjectData}
import yipada.core.db.RepositoryError
import yipada.core.model.{OrgId, ProjectId}

trait ProjectRepo[F[_]] {
  def insert(orgId: OrgId, data: ProjectData): F[Either[RepositoryError, ProjectId]]
  def update(orgId: OrgId, id: ProjectId, data: ProjectData): F[Either[RepositoryError, Int]]
  def delete(orgId: OrgId, id: ProjectId): F[Boolean]
  def getById(orgId: OrgId, id: ProjectId): F[Option[Project]]
  def existsInOrg(orgId: OrgId, projectId: ProjectId): F[Boolean]
  def list(orgId: OrgId): F[List[Project]]
  def countByOrg(orgId: OrgId): F[Int]
}
