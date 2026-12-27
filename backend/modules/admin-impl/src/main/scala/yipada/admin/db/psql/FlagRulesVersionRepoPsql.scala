package yipada.admin.db.psql

import cats.effect.Clock
import io.circe.syntax.*
import org.typelevel.doobie.*
import org.typelevel.doobie.implicits.*
import yipada.admin.db.FlagRulesVersionRepo
import yipada.admin.http.Codecs.given
import yipada.admin.model.{AuditUser, FlagRulesVersion}
import yipada.core.model.{EnvId, FeatureFlagId, FlagRules, OrgId, ProjectId, UserId}

import java.time.Instant

class FlagRulesVersionRepoPsql(clock: Clock[ConnectionIO] = Clock[ConnectionIO])
    extends FlagRulesVersionRepo[ConnectionIO]
    with DoobieOps {

  private case class VersionRow(
      version: Int,
      snapshotJson: String,
      firstName: Option[String],
      lastName: Option[String],
      email: Option[String],
      createdAt: Instant,
  )

  private def toFlagRulesVersion(row: VersionRow): FlagRulesVersion = {
    val snapshot = io.circe.parser
      .decode[FlagRules](row.snapshotJson)
      .fold(
        err => sys.error(s"Failed to decode FlagRules snapshot for version ${row.version}: ${err.getMessage}"),
        identity,
      )
    val user = (row.firstName, row.lastName, row.email) match {
      case (Some(fn), Some(ln), Some(e)) => Some(AuditUser(fn, ln, e))
      case _                             => None
    }
    FlagRulesVersion(row.version, snapshot, user, row.createdAt)
  }

  override def insert(
      flagId: FeatureFlagId,
      envId: EnvId,
      snapshot: FlagRules,
      userId: UserId,
  ): ConnectionIO[Int] =
    clock.realTimeInstant.flatMap { ts =>
      val snapshotJson = snapshot.asJson.noSpaces
      for {
        nextVersion <-
          sql"""SELECT COALESCE(MAX(version), 0) + 1
               |FROM flag_rules_versions
               |WHERE feature_flag_id = $flagId AND environment_id = $envId""".stripMargin
            .query[Int]
            .unique
        _ <-
          sql"""INSERT INTO flag_rules_versions (feature_flag_id, environment_id, version, snapshot, user_id, created_at)
               |VALUES ($flagId, $envId, $nextVersion, $snapshotJson::jsonb, $userId, $ts)""".stripMargin.update.run
      } yield nextVersion
    }

  /** Versions of the flag in the environment, only if both belong to the given project and organization */
  private def scopedVersions(orgId: OrgId, projectId: ProjectId, envId: EnvId, flagId: FeatureFlagId): Fragment =
    fr"""FROM flag_rules_versions v
         JOIN feature_flags ff ON ff.id = v.feature_flag_id
         JOIN environments e ON e.id = v.environment_id AND e.project_id = ff.project_id
         JOIN projects p ON p.id = ff.project_id
         LEFT JOIN users u ON u.id = v.user_id
         WHERE v.feature_flag_id = $flagId
           AND v.environment_id = $envId
           AND p.id = $projectId
           AND p.organization_id = $orgId"""

  private val versionColumns: Fragment =
    fr"SELECT v.version, v.snapshot::text, u.first_name, u.last_name, u.email, v.created_at"

  override def list(
      orgId: OrgId,
      projectId: ProjectId,
      envId: EnvId,
      flagId: FeatureFlagId,
      limit: Int,
      offset: Int,
  ): ConnectionIO[(List[FlagRulesVersion], Int)] = {
    val versions = scopedVersions(orgId, projectId, envId, flagId)
    for {
      total <- (fr"SELECT COUNT(*)" ++ versions).query[Int].unique
      rows  <- (versionColumns ++ versions ++ fr"ORDER BY v.version DESC LIMIT $limit OFFSET $offset")
        .query[VersionRow]
        .to[List]
    } yield (rows.map(toFlagRulesVersion), total)
  }

  override def get(
      orgId: OrgId,
      projectId: ProjectId,
      envId: EnvId,
      flagId: FeatureFlagId,
      version: Int,
  ): ConnectionIO[Option[FlagRulesVersion]] =
    (versionColumns ++ scopedVersions(orgId, projectId, envId, flagId) ++ fr"AND v.version = $version")
      .query[VersionRow]
      .option
      .map(_.map(toFlagRulesVersion))
}
