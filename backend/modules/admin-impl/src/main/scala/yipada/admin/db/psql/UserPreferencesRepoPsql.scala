package yipada.admin.db.psql

import cats.effect.Clock
import cats.syntax.all.*
import org.typelevel.doobie.*
import org.typelevel.doobie.implicits.*
import yipada.admin.db.UserPreferencesRepo
import yipada.admin.model.{Theme, UserPreferences}
import yipada.core.model.UserId

class UserPreferencesRepoPsql(clock: Clock[ConnectionIO] = Clock[ConnectionIO])
    extends UserPreferencesRepo[ConnectionIO]
    with DoobieOps {

  override def get(userId: UserId): ConnectionIO[Option[UserPreferences]] =
    sql"""SELECT user_id, theme FROM user_preferences WHERE user_id = $userId"""
      .query[UserPreferences]
      .option

  override def upsert(userId: UserId, theme: Theme): ConnectionIO[Unit] =
    clock.realTimeInstant.flatMap { ts =>
      sql"""INSERT INTO user_preferences (user_id, theme, created_at, updated_at)
           |VALUES ($userId, $theme, $ts, $ts)
           |ON CONFLICT (user_id) DO UPDATE SET
           |  theme = EXCLUDED.theme,
           |  updated_at = EXCLUDED.updated_at
           """.stripMargin.update.run.void
    }
}
