package yipada.admin.db.psql

import cats.effect.Clock
import org.typelevel.doobie.*
import org.typelevel.doobie.implicits.*
import yipada.admin.db.AuditLogRepo
import yipada.admin.db.psql.DoobieOps
import yipada.admin.model.*
import yipada.core.model.{AuditEntryId, OrgId, ProjectId, UserId}

class AuditLogRepoPsql(clock: Clock[ConnectionIO] = Clock[ConnectionIO])
    extends AuditLogRepo[ConnectionIO]
    with DoobieOps {

  given auditActionMeta: Meta[AuditAction] = Meta[String].imap(AuditAction.valueOf)(_.toString)
  given entityTypeMeta: Meta[EntityType]   = Meta[String].imap(EntityType.valueOf)(_.toString)

  override def insert(
      organizationId: Option[OrgId],
      projectId: Option[ProjectId],
      userId: UserId,
      action: AuditAction,
      entityType: EntityType,
      entityId: Int,
      beforeValue: Option[String],
      afterValue: Option[String],
  ): ConnectionIO[AuditEntryId] =
    clock.realTimeInstant.flatMap { ts =>
      sql"""
      |insert into audit_log (timestamp, user_id, action, entity_type, entity_id, organization_id, project_id, before_value, after_value)
      |values ($ts, $userId, $action, $entityType, $entityId, $organizationId, $projectId, $beforeValue::jsonb, $afterValue::jsonb)
      """.stripMargin.update.withUniqueGeneratedKeys[AuditEntryId]("id")
    }

  override def listByProject(
      orgId: OrgId,
      projectId: ProjectId,
      limit: Int,
      offset: Int,
  ): ConnectionIO[List[AuditEntry]] =
    sql"""SELECT a.id, a.timestamp, a.user_id, a.action, a.entity_type, a.entity_id, a.organization_id, a.project_id, a.before_value::text, a.after_value::text
         |FROM audit_log a
         |JOIN projects p ON a.project_id = p.id
         |WHERE a.project_id = $projectId
         |  AND p.organization_id = $orgId
         |ORDER BY a.timestamp DESC
         |LIMIT $limit OFFSET $offset
    """.stripMargin.query[AuditEntry].to[List]

  override def listByProjectWithUser(
      orgId: OrgId,
      projectId: ProjectId,
      limit: Int,
      offset: Int,
  ): ConnectionIO[List[AuditEntryWithUser]] =
    sql"""SELECT a.id, a.timestamp, u.first_name, u.last_name, u.email, a.action, a.entity_type, a.entity_id, a.before_value::text, a.after_value::text
         |FROM audit_log a
         |JOIN projects p ON a.project_id = p.id
         |LEFT JOIN users u ON a.user_id = u.id
         |WHERE a.project_id = $projectId
         |  AND p.organization_id = $orgId
         |ORDER BY a.timestamp DESC
         |LIMIT $limit OFFSET $offset
    """.stripMargin
      .query[
        (
            AuditEntryId,
            java.time.Instant,
            Option[String],
            Option[String],
            Option[String],
            AuditAction,
            EntityType,
            Int,
            Option[String],
            Option[String],
        )
      ]
      .to[List]
      .map(_.map { case (id, ts, firstName, lastName, email, action, entityType, entityId, before, after) =>
        val user = for {
          fn <- firstName
          ln <- lastName
          e  <- email
        } yield AuditUser(fn, ln, e)
        AuditEntryWithUser(id, ts, user, action, entityType, entityId, before, after)
      })

  override def listByEntity(entityType: EntityType, entityId: Int, limit: Int): ConnectionIO[List[AuditEntry]] =
    sql"""
    |select id, timestamp, user_id, action, entity_type, entity_id, organization_id, project_id, before_value::text, after_value::text
    |from audit_log
    |where entity_type = $entityType and entity_id = $entityId
    |order by timestamp desc
    |limit $limit
    """.stripMargin.query[AuditEntry].to[List]
}
