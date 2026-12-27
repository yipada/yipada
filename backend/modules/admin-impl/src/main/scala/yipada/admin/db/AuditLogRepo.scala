package yipada.admin.db

import yipada.admin.model.{AuditAction, AuditEntry, AuditEntryWithUser, EntityType}
import yipada.core.model.{AuditEntryId, OrgId, ProjectId, UserId}

trait AuditLogRepo[F[_]] {
  def insert(
      organizationId: Option[OrgId],
      projectId: Option[ProjectId],
      userId: UserId,
      action: AuditAction,
      entityType: EntityType,
      entityId: Int,
      beforeValue: Option[String],
      afterValue: Option[String],
  ): F[AuditEntryId]

  def listByProject(orgId: OrgId, projectId: ProjectId, limit: Int, offset: Int): F[List[AuditEntry]]
  def listByProjectWithUser(orgId: OrgId, projectId: ProjectId, limit: Int, offset: Int): F[List[AuditEntryWithUser]]
  def listByEntity(entityType: EntityType, entityId: Int, limit: Int): F[List[AuditEntry]]
}
