package yipada.admin.db.psql

import cats.effect.Clock
import cats.syntax.all.*
import org.typelevel.doobie.*
import org.typelevel.doobie.implicits.*
import yipada.admin.db.EnvironmentRepo
import yipada.admin.db.psql.DoobieOps
import yipada.admin.model.{Environment, EnvironmentData}
import yipada.core.db.RepositoryError
import yipada.core.model.{EnvId, OrgId, ProjectId}

class EnvironmentRepoPsql(clock: Clock[ConnectionIO] = Clock[ConnectionIO])
    extends EnvironmentRepo[ConnectionIO]
    with DoobieOps {
  override def insert(
      orgId: OrgId,
      projectId: ProjectId,
      data: EnvironmentData,
  ): ConnectionIO[Either[RepositoryError, EnvId]] =
    for {
      ts       <- clock.realTimeInstant
      maxOrder <- getMaxSortOrder(orgId, projectId)
      result   <-
        sql"""INSERT INTO environments (project_id, name, description, color, sort_order, created_at, updated_at)
             |SELECT $projectId, ${data.name}, ${data.description}, ${data.color}, ${maxOrder + 1}, $ts, $ts
             |FROM projects p
             |WHERE p.id = $projectId
             |  AND p.organization_id = $orgId""".stripMargin.update
          .withUniqueGeneratedKeys[EnvId]("id")
          .attemptSql
          .map(_.left.map(RepositoryError.fromSqlException))
    } yield result

  override def update(
      orgId: OrgId,
      projectId: ProjectId,
      id: EnvId,
      data: EnvironmentData,
  ): ConnectionIO[Either[RepositoryError, Int]] =
    clock.realTimeInstant.flatMap { ts =>
      sql"""UPDATE environments e
           |SET name = ${data.name}, description = ${data.description}, color = ${data.color}, sort_order = ${data.sortOrder}, updated_at = $ts
           |FROM projects p
           |WHERE e.id = $id
           |  AND e.project_id = $projectId
           |  AND e.project_id = p.id
           |  AND p.organization_id = $orgId""".stripMargin.update.run.attemptSql
        .map(_.left.map(RepositoryError.fromSqlException))
    }

  override def delete(orgId: OrgId, projectId: ProjectId, id: EnvId): ConnectionIO[Boolean] =
    sql"""DELETE FROM environments e
         |USING projects p
         |WHERE e.id = $id
         |  AND e.project_id = $projectId
         |  AND e.project_id = p.id
         |  AND p.organization_id = $orgId""".stripMargin.update.run.map(_ > 0)

  override def getById(
      orgId: OrgId,
      projectId: ProjectId,
      id: EnvId,
  ): org.typelevel.doobie.ConnectionIO[Option[Environment]] =
    sql"""SELECT e.id, e.name, e.description, e.color, e.sort_order
         |FROM environments e
         |JOIN projects p ON e.project_id = p.id
         |WHERE e.id = $id
         |  AND e.project_id = $projectId
         |  AND p.organization_id = $orgId""".stripMargin.query[Environment].option

  override def existsInOrgAndProject(orgId: OrgId, projectId: ProjectId, envId: EnvId): ConnectionIO[Boolean] =
    sql"""SELECT 1 FROM environments e
         |JOIN projects p ON e.project_id = p.id
         |WHERE e.id = $envId
         |  AND e.project_id = $projectId
         |  AND p.organization_id = $orgId""".stripMargin
      .query[Int]
      .option
      .map(_.isDefined)

  override def listByProjectId(orgId: OrgId, projectId: ProjectId): ConnectionIO[List[Environment]] =
    sql"""SELECT e.id, e.name, e.description, e.color, e.sort_order
         |FROM environments e
         |JOIN projects p ON e.project_id = p.id
         |WHERE e.project_id = $projectId
         |  AND p.organization_id = $orgId
         |ORDER BY e.sort_order, e.id""".stripMargin.query[Environment].to[List]

  override def reorder(orgId: OrgId, projectId: ProjectId, envIds: List[EnvId]): ConnectionIO[Int] =
    envIds.zipWithIndex.traverse { case (envId, idx) =>
      sql"""UPDATE environments e
           |SET sort_order = $idx
           |FROM projects p
           |WHERE e.id = $envId
           |  AND e.project_id = $projectId
           |  AND e.project_id = p.id
           |  AND p.organization_id = $orgId""".stripMargin.update.run
    }.map(_.sum)

  override def countByProject(orgId: OrgId, projectId: ProjectId): ConnectionIO[Int] =
    sql"""SELECT COUNT(*) FROM environments e
         |JOIN projects p ON e.project_id = p.id
         |WHERE e.project_id = $projectId
         |  AND p.organization_id = $orgId""".stripMargin
      .query[Int]
      .unique

  private def getMaxSortOrder(orgId: OrgId, projectId: ProjectId): ConnectionIO[Int] =
    sql"""SELECT COALESCE(MAX(e.sort_order), -1)
         |FROM environments e
         |JOIN projects p ON e.project_id = p.id
         |WHERE e.project_id = $projectId
         |  AND p.organization_id = $orgId""".stripMargin
      .query[Int]
      .unique
}
