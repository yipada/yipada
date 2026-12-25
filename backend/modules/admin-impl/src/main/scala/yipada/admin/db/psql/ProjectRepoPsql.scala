package yipada.admin.db.psql

import cats.effect.Clock
import org.typelevel.doobie.*
import org.typelevel.doobie.implicits.*
import yipada.admin.db.ProjectRepo
import yipada.admin.model.{Project, ProjectData}
import yipada.core.db.RepositoryError
import yipada.core.model.{OrgId, ProjectId}

class ProjectRepoPsql(clock: Clock[ConnectionIO] = Clock[ConnectionIO])
    extends ProjectRepo[ConnectionIO]
    with DoobieOps {
  override def insert(orgId: OrgId, data: ProjectData): ConnectionIO[Either[RepositoryError, ProjectId]] =
    clock.realTimeInstant.flatMap { ts =>
      sql"""INSERT INTO projects (organization_id, name, color, flag_key_style, created_at, updated_at)
           |VALUES ($orgId, ${data.name}, ${data.color}, ${data.flagKeyStyle}, $ts, $ts)""".stripMargin.update
        .withUniqueGeneratedKeys[ProjectId]("id")
        .attemptSql
        .map(_.left.map(RepositoryError.fromSqlException))
    }

  override def update(orgId: OrgId, id: ProjectId, data: ProjectData): ConnectionIO[Either[RepositoryError, Int]] =
    clock.realTimeInstant.flatMap { ts =>
      sql"""UPDATE projects
           |SET name = ${data.name}, color = ${data.color}, flag_key_style = ${data.flagKeyStyle}, updated_at = $ts
           |WHERE id = $id
           |  AND organization_id = $orgId""".stripMargin.update.run.attemptSql
        .map(_.left.map(RepositoryError.fromSqlException))
    }

  override def delete(orgId: OrgId, id: ProjectId): ConnectionIO[Boolean] =
    sql"""DELETE FROM projects
         |WHERE id = $id
         |  AND organization_id = $orgId""".stripMargin.update.run.map(_ > 0)

  override def getById(orgId: OrgId, id: ProjectId): ConnectionIO[Option[Project]] =
    sql"""SELECT id, name, color, flag_key_style FROM projects
         |WHERE id = $id
         |  AND organization_id = $orgId""".stripMargin
      .query[Project]
      .option

  override def existsInOrg(orgId: OrgId, projectId: ProjectId): ConnectionIO[Boolean] =
    sql"""SELECT 1 FROM projects
         |WHERE id = $projectId
         |  AND organization_id = $orgId""".stripMargin
      .query[Int]
      .option
      .map(_.isDefined)

  override def list(orgId: OrgId): ConnectionIO[List[Project]] =
    sql"""SELECT id, name, color, flag_key_style FROM projects
         |WHERE organization_id = $orgId
         |ORDER BY name""".stripMargin
      .query[Project]
      .to[List]

  override def countByOrg(orgId: OrgId): ConnectionIO[Int] =
    sql"""SELECT COUNT(*) FROM projects
         |WHERE organization_id = $orgId""".stripMargin
      .query[Int]
      .unique
}
