package yipada.admin.db.psql

import cats.effect.Clock
import io.circe.syntax.*
import org.typelevel.doobie.*
import org.typelevel.doobie.implicits.*
import yipada.admin.db.FlagRulesVersionRepo
import yipada.admin.http.Codecs.given
import yipada.admin.model.{AuditUser, FlagRulesVersion}
import yipada.core.model.{EnvId, FeatureFlagId, FlagRules, UserId}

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

  override def list(
      flagId: FeatureFlagId,
      envId: EnvId,
      limit: Int,
      offset: Int,
  ): ConnectionIO[(List[FlagRulesVersion], Int)] =
    for {
      total <-
        sql"""SELECT COUNT(*)
             |FROM flag_rules_versions
             |WHERE feature_flag_id = $flagId AND environment_id = $envId""".stripMargin
          .query[Int]
          .unique
      rows <-
        sql"""SELECT v.version, v.snapshot::text, u.first_name, u.last_name, u.email, v.created_at
             |FROM flag_rules_versions v
             |LEFT JOIN users u ON v.user_id = u.id
             |WHERE v.feature_flag_id = $flagId AND v.environment_id = $envId
             |ORDER BY v.version DESC
             |LIMIT $limit OFFSET $offset""".stripMargin
          .query[VersionRow]
          .to[List]
    } yield (rows.map(toFlagRulesVersion), total)

  override def get(
      flagId: FeatureFlagId,
      envId: EnvId,
      version: Int,
  ): ConnectionIO[Option[FlagRulesVersion]] =
    sql"""SELECT v.version, v.snapshot::text, u.first_name, u.last_name, u.email, v.created_at
         |FROM flag_rules_versions v
         |LEFT JOIN users u ON v.user_id = u.id
         |WHERE v.feature_flag_id = $flagId AND v.environment_id = $envId AND v.version = $version""".stripMargin
      .query[VersionRow]
      .option
      .map(_.map(toFlagRulesVersion))
}
