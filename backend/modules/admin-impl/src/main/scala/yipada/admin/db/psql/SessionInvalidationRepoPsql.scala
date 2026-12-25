package yipada.admin.db.psql

import org.typelevel.doobie.ConnectionIO
import org.typelevel.doobie.implicits.*
import yipada.admin.db.SessionInvalidationRepo
import yipada.core.model.UserId

import java.time.Instant

class SessionInvalidationRepoPsql extends SessionInvalidationRepo[ConnectionIO] with DoobieOps {

  override def getInvalidBefore(userId: UserId): ConnectionIO[Option[Instant]] =
    sql"""
      SELECT invalid_before
      FROM session_invalidations
      WHERE user_id = $userId
    """.query[Instant].option

  override def invalidateAllForUser(userId: UserId, invalidBefore: Instant): ConnectionIO[Unit] =
    sql"""
      INSERT INTO session_invalidations (user_id, invalid_before)
      VALUES ($userId, $invalidBefore)
      ON CONFLICT (user_id) DO UPDATE
      SET invalid_before = EXCLUDED.invalid_before
    """.update.run.map(_ => ())
}
