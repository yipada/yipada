package yipada.admin.db.psql

import cats.syntax.all.*
import org.typelevel.doobie.*
import org.typelevel.doobie.implicits.*
import yipada.admin.db.SystemAdminRepo
import yipada.core.model.UserId

class SystemAdminRepoPsql extends SystemAdminRepo[ConnectionIO] with DoobieOps {
  override def isSystemAdmin(userId: UserId): ConnectionIO[Boolean] =
    sql"SELECT EXISTS(SELECT 1 FROM system_admins WHERE user_id = $userId)"
      .query[Boolean]
      .unique

  override def addSystemAdmin(userId: UserId): ConnectionIO[Unit] =
    sql"INSERT INTO system_admins (user_id) VALUES ($userId) ON CONFLICT DO NOTHING".update.run.void
}
