package yipada.admin.db.psql

import cats.effect.Clock
import cats.syntax.all.*
import org.typelevel.doobie.*
import org.typelevel.doobie.implicits.*
import yipada.admin.db.OrgMemberRepo
import yipada.core.model.{OrgId, UserId}

class OrgMemberRepoPsql(clock: Clock[ConnectionIO] = Clock[ConnectionIO])
    extends OrgMemberRepo[ConnectionIO]
    with DoobieOps {

  override def addMember(orgId: OrgId, userId: UserId): ConnectionIO[Unit] =
    clock.realTimeInstant.flatMap { ts =>
      sql"""INSERT INTO org_members (organization_id, user_id, created_at)
            VALUES ($orgId, $userId, $ts)
            ON CONFLICT (organization_id, user_id) DO NOTHING""".update.run.void
    }

  override def removeMember(orgId: OrgId, userId: UserId): ConnectionIO[Boolean] =
    sql"""DELETE FROM org_members
          WHERE organization_id = $orgId AND user_id = $userId""".update.run
      .map(_ > 0)

  override def isMember(orgId: OrgId, userId: UserId): ConnectionIO[Boolean] =
    sql"""SELECT EXISTS(SELECT 1 FROM org_members WHERE organization_id = $orgId AND user_id = $userId)"""
      .query[Boolean]
      .unique

  override def listByUserId(userId: UserId): ConnectionIO[List[OrgId]] =
    sql"""SELECT organization_id FROM org_members WHERE user_id = $userId"""
      .query[OrgId]
      .to[List]

  override def countMembers(orgId: OrgId): ConnectionIO[Int] =
    sql"""SELECT COUNT(*) FROM org_members WHERE organization_id = $orgId"""
      .query[Int]
      .unique
}
