package yipada.admin.db

import yipada.core.model.{OrgId, ProjectId, Segment, SegmentData, SegmentId}

trait SegmentRepo[F[_]] {
  def insert(orgId: OrgId, projectId: ProjectId, data: SegmentData): F[Either[String, SegmentId]]
  def update(orgId: OrgId, projectId: ProjectId, id: SegmentId, data: SegmentData): F[Either[String, SegmentId]]
  def delete(orgId: OrgId, projectId: ProjectId, id: SegmentId): F[Int]
  def getById(orgId: OrgId, projectId: ProjectId, id: SegmentId): F[Option[Segment]]
  def listByProjectId(orgId: OrgId, projectId: ProjectId): F[List[Segment]]
}
