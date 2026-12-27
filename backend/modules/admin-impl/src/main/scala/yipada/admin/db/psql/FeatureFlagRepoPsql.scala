package yipada.admin.db.psql

import cats.effect.Clock
import org.typelevel.doobie.*
import org.typelevel.doobie.implicits.*
import yipada.admin.db.FeatureFlagRepo
import yipada.admin.db.psql.DoobieOps
import yipada.admin.model.{AuditUser, DeletedFeatureFlag}
import yipada.core.db.RepositoryError
import yipada.core.model.{FeatureFlag, FeatureFlagData, FeatureFlagId, OrgId, ProjectId, UserId}

import java.time.Instant

class FeatureFlagRepoPsql(clock: Clock[ConnectionIO] = Clock[ConnectionIO])
    extends FeatureFlagRepo[ConnectionIO]
    with DoobieOps {
  override def insert(
      orgId: OrgId,
      projectId: ProjectId,
      data: FeatureFlagData,
  ): ConnectionIO[Either[RepositoryError, FeatureFlagId]] =
    clock.realTimeInstant.flatMap { ts =>
      sql"""INSERT INTO feature_flags (project_id, key, name, description, flag_value_type, created_at, updated_at)
           |SELECT $projectId, ${data.key}, ${data.name}, ${data.description}, ${data.flagValueType}, $ts, $ts
           |FROM projects p
           |WHERE p.id = $projectId
           |  AND p.organization_id = $orgId""".stripMargin.update
        .withUniqueGeneratedKeys[FeatureFlagId]("id")
        .attemptSql
        .map(_.left.map(RepositoryError.fromSqlException))
    }

  override def update(
      orgId: OrgId,
      projectId: ProjectId,
      id: FeatureFlagId,
      data: FeatureFlagData,
  ): ConnectionIO[Either[RepositoryError, Int]] =
    clock.realTimeInstant.flatMap { ts =>
      sql"""UPDATE feature_flags ff
           |SET key = ${data.key}, name = ${data.name}, description = ${data.description},
           |    flag_value_type = ${data.flagValueType}, updated_at = $ts
           |FROM projects p
           |WHERE ff.id = $id
           |  AND ff.project_id = $projectId
           |  AND ff.project_id = p.id
           |  AND p.organization_id = $orgId
           |  AND ff.deleted_at IS NULL""".stripMargin.update.run.attemptSql
        .map(_.left.map(RepositoryError.fromSqlException))
    }

  override def delete(orgId: OrgId, projectId: ProjectId, id: FeatureFlagId, userId: UserId): ConnectionIO[Boolean] =
    clock.realTimeInstant.flatMap { ts =>
      sql"""UPDATE feature_flags ff
           |SET deleted_at = $ts, deleted_by = $userId
           |FROM projects p
           |WHERE ff.id = $id
           |  AND ff.project_id = $projectId
           |  AND ff.project_id = p.id
           |  AND p.organization_id = $orgId
           |  AND ff.deleted_at IS NULL""".stripMargin.update.run.map(_ > 0)
    }

  override def restore(
      orgId: OrgId,
      projectId: ProjectId,
      id: FeatureFlagId,
  ): ConnectionIO[Either[RepositoryError, Boolean]] =
    sql"""UPDATE feature_flags ff
         |SET deleted_at = NULL, deleted_by = NULL
         |FROM projects p
         |WHERE ff.id = $id
         |  AND ff.project_id = $projectId
         |  AND ff.project_id = p.id
         |  AND p.organization_id = $orgId
         |  AND ff.deleted_at IS NOT NULL""".stripMargin.update.run.attemptSql
      .map(_.left.map(RepositoryError.fromSqlException).map(_ > 0))

  override def getById(
      orgId: OrgId,
      projectId: ProjectId,
      id: FeatureFlagId,
  ): org.typelevel.doobie.ConnectionIO[Option[FeatureFlag]] =
    sql"""SELECT ff.id, ff.key, ff.name, ff.description, ff.flag_value_type
         |FROM feature_flags ff
         |JOIN projects p ON ff.project_id = p.id
         |WHERE ff.id = $id
         |  AND ff.project_id = $projectId
         |  AND p.organization_id = $orgId
         |  AND ff.deleted_at IS NULL""".stripMargin.query[FeatureFlag].option

  override def listByProjectId(orgId: OrgId, projectId: ProjectId): ConnectionIO[List[FeatureFlag]] =
    sql"""SELECT ff.id, ff.key, ff.name, ff.description, ff.flag_value_type
         |FROM feature_flags ff
         |JOIN projects p ON ff.project_id = p.id
         |WHERE ff.project_id = $projectId
         |  AND p.organization_id = $orgId
         |  AND ff.deleted_at IS NULL
         |ORDER BY ff.name""".stripMargin.query[FeatureFlag].to[List]

  override def listByProjectIdPaginated(
      orgId: OrgId,
      projectId: ProjectId,
      search: Option[String],
      limit: Int,
      offset: Int,
  ): ConnectionIO[(List[FeatureFlag], Int)] = {
    val baseWhere = fr"""FROM feature_flags ff
                        |JOIN projects p ON ff.project_id = p.id
                        |WHERE ff.project_id = $projectId
                        |  AND p.organization_id = $orgId
                        |  AND ff.deleted_at IS NULL""".stripMargin

    val searchClause = search.fold(fr"") { s =>
      val pattern = s"%$s%"
      fr"AND (ff.name ILIKE $pattern OR ff.key ILIKE $pattern OR ff.description ILIKE $pattern)"
    }

    val whereClause = baseWhere ++ searchClause

    val countQuery = fr"SELECT COUNT(*)" ++ whereClause
    val dataQuery  =
      fr"SELECT ff.id, ff.key, ff.name, ff.description, ff.flag_value_type" ++ whereClause ++ fr"ORDER BY ff.name LIMIT $limit OFFSET $offset"

    for {
      total <- countQuery.query[Int].unique
      items <- dataQuery.query[FeatureFlag].to[List]
    } yield (items, total)
  }

  override def listDeletedByProjectId(orgId: OrgId, projectId: ProjectId): ConnectionIO[List[DeletedFeatureFlag]] =
    sql"""SELECT ff.id, ff.key, ff.name, ff.description, ff.flag_value_type,
         |       ff.deleted_at, u.first_name, u.last_name, u.email
         |FROM feature_flags ff
         |JOIN projects p ON ff.project_id = p.id
         |LEFT JOIN users u ON ff.deleted_by = u.id
         |WHERE ff.project_id = $projectId
         |  AND p.organization_id = $orgId
         |  AND ff.deleted_at IS NOT NULL
         |ORDER BY ff.deleted_at DESC""".stripMargin
      .query[
        (FeatureFlagId, String, String, Option[String], String, Instant, Option[String], Option[String], Option[String])
      ]
      .to[List]
      .map(_.map(toDeletedFeatureFlag))

  override def listDeletedByProjectIdPaginated(
      orgId: OrgId,
      projectId: ProjectId,
      search: Option[String],
      limit: Int,
      offset: Int,
  ): ConnectionIO[(List[DeletedFeatureFlag], Int)] = {
    val baseWhere = fr"""FROM feature_flags ff
                        |JOIN projects p ON ff.project_id = p.id
                        |LEFT JOIN users u ON ff.deleted_by = u.id
                        |WHERE ff.project_id = $projectId
                        |  AND p.organization_id = $orgId
                        |  AND ff.deleted_at IS NOT NULL""".stripMargin

    val searchClause = search.fold(fr"") { s =>
      val pattern = s"%$s%"
      fr"AND (ff.name ILIKE $pattern OR ff.key ILIKE $pattern OR ff.description ILIKE $pattern)"
    }

    val whereClause = baseWhere ++ searchClause

    val countQuery = fr"SELECT COUNT(*)" ++ whereClause
    val dataQuery  =
      fr"""SELECT ff.id, ff.key, ff.name, ff.description, ff.flag_value_type,
          |       ff.deleted_at, u.first_name, u.last_name, u.email""".stripMargin ++ whereClause ++
        fr"ORDER BY ff.deleted_at DESC LIMIT $limit OFFSET $offset"

    for {
      total <- countQuery.query[Int].unique
      items <- dataQuery
        .query[
          (
              FeatureFlagId,
              String,
              String,
              Option[String],
              String,
              Instant,
              Option[String],
              Option[String],
              Option[String],
          )
        ]
        .to[List]
        .map(_.map(toDeletedFeatureFlag))
    } yield (items, total)
  }

  private def toDeletedFeatureFlag(
      row: (
          FeatureFlagId,
          String,
          String,
          Option[String],
          String,
          Instant,
          Option[String],
          Option[String],
          Option[String],
      )
  ): DeletedFeatureFlag = {
    val (id, key, name, description, flagValueType, deletedAt, firstName, lastName, email) = row
    DeletedFeatureFlag(
      id = id,
      data = FeatureFlagData(
        key = yipada.core.model.Key.applyUnsafe(key),
        name = name,
        description = description,
        flagValueType = yipada.core.model.FlagValueType.valueOf(flagValueType),
      ),
      deletedAt = deletedAt,
      deletedBy = (firstName, lastName, email) match {
        case (Some(fn), Some(ln), Some(e)) => Some(AuditUser(fn, ln, e))
        case _                             => None
      },
    )
  }

  override def countByOrg(orgId: OrgId): ConnectionIO[Int] =
    sql"""SELECT COUNT(*) FROM feature_flags ff
         |JOIN projects p ON ff.project_id = p.id
         |WHERE p.organization_id = $orgId
         |  AND ff.deleted_at IS NULL""".stripMargin
      .query[Int]
      .unique
}
