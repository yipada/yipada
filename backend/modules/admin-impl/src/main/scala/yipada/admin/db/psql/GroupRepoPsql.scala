package yipada.admin.db.psql

import cats.effect.Clock
import cats.syntax.all.*
import org.typelevel.doobie.*
import org.typelevel.doobie.implicits.*
import yipada.admin.db.GroupRepo
import yipada.admin.model.{Group, GroupData, GroupMember}
import yipada.core.model.{GroupId, OrgId, UserId}

class GroupRepoPsql(clock: Clock[ConnectionIO] = Clock[ConnectionIO]) extends GroupRepo[ConnectionIO] with DoobieOps {

  // Group CRUD

  override def insert(orgId: OrgId, data: GroupData): ConnectionIO[Either[String, GroupId]] =
    insert(orgId, data, isProtected = false)

  override def insert(
      orgId: OrgId,
      data: GroupData,
      isProtected: Boolean,
  ): ConnectionIO[Either[String, GroupId]] =
    clock.realTimeInstant.flatMap { ts =>
      sql"""INSERT INTO groups (organization_id, name, description, is_protected, created_at, updated_at)
            VALUES ($orgId, ${data.name}, ${data.description}, $isProtected, $ts, $ts)""".update
        .withUniqueGeneratedKeys[GroupId]("id")
        .attemptSql
        .map {
          case Right(id)                                                           => Right(id)
          case Left(e) if e.getMessage.contains("groups_organization_id_name_key") =>
            Left("Group name already exists")
          case Left(e) => Left(e.getMessage)
        }
    }

  override def update(orgId: OrgId, id: GroupId, data: GroupData): ConnectionIO[Either[String, Boolean]] =
    clock.realTimeInstant.flatMap { ts =>
      sql"""UPDATE groups SET name = ${data.name}, description = ${data.description}, updated_at = $ts
            WHERE id = $id AND organization_id = $orgId""".update.run.attemptSql.map {
        case Right(n)                                                            => Right(n > 0)
        case Left(e) if e.getMessage.contains("groups_organization_id_name_key") =>
          Left("Group name already exists")
        case Left(e) => Left(e.getMessage)
      }
    }

  override def delete(orgId: OrgId, id: GroupId): ConnectionIO[Boolean] =
    sql"""DELETE FROM groups WHERE id = $id AND organization_id = $orgId""".update.run
      .map(_ > 0)

  override def getById(orgId: OrgId, id: GroupId): ConnectionIO[Option[Group]] =
    sql"""SELECT id, organization_id, name, description, is_protected
          FROM groups WHERE id = $id AND organization_id = $orgId"""
      .query[Group]
      .option

  override def getByName(orgId: OrgId, name: String): ConnectionIO[Option[Group]] =
    sql"""SELECT id, organization_id, name, description, is_protected
          FROM groups WHERE organization_id = $orgId AND name = $name"""
      .query[Group]
      .option

  override def listByOrg(orgId: OrgId): ConnectionIO[List[Group]] =
    sql"""SELECT id, organization_id, name, description, is_protected
          FROM groups WHERE organization_id = $orgId
          ORDER BY name"""
      .query[Group]
      .to[List]

  // Group membership

  override def addMember(orgId: OrgId, groupId: GroupId, userId: UserId): ConnectionIO[Unit] =
    clock.realTimeInstant.flatMap { ts =>
      sql"""INSERT INTO group_members (group_id, user_id, created_at)
            SELECT $groupId, $userId, $ts
            FROM groups g
            JOIN org_members om ON om.organization_id = g.organization_id AND om.user_id = $userId
            WHERE g.id = $groupId AND g.organization_id = $orgId
            ON CONFLICT (group_id, user_id) DO NOTHING""".update.run.void
    }

  override def addMembers(orgId: OrgId, groupId: GroupId, userIds: List[UserId]): ConnectionIO[Int] =
    userIds match {
      case Nil          => 0.pure[ConnectionIO]
      case head :: tail =>
        clock.realTimeInstant.flatMap { ts =>
          val first    = fr"($groupId, $head, $ts)"
          val valuesFr = tail.foldLeft(first)((acc, uid) => acc ++ fr"," ++ fr"($groupId, $uid, $ts)")
          (fr"""INSERT INTO group_members (group_id, user_id, created_at)
                SELECT v.group_id, v.user_id, v.created_at
                FROM (VALUES """ ++ valuesFr ++ fr""") AS v(group_id, user_id, created_at)
                JOIN groups g ON g.id = v.group_id AND g.organization_id = $orgId
                JOIN org_members om ON om.organization_id = g.organization_id AND om.user_id = v.user_id
                ON CONFLICT (group_id, user_id) DO NOTHING""").update.run
        }
    }

  override def removeMember(orgId: OrgId, groupId: GroupId, userId: UserId): ConnectionIO[Boolean] =
    sql"""DELETE FROM group_members gm
          USING groups g
          WHERE gm.group_id = $groupId
            AND gm.user_id = $userId
            AND gm.group_id = g.id
            AND g.organization_id = $orgId""".update.run
      .map(_ > 0)

  override def listMembers(orgId: OrgId, groupId: GroupId): ConnectionIO[List[GroupMember]] =
    sql"""SELECT u.id, u.email, u.first_name, u.last_name
          FROM group_members gm
          JOIN users u ON u.id = gm.user_id
          JOIN groups g ON gm.group_id = g.id
          JOIN org_members om ON om.organization_id = g.organization_id AND om.user_id = gm.user_id
          WHERE gm.group_id = $groupId
            AND g.organization_id = $orgId
          ORDER BY u.email"""
      .query[GroupMember]
      .to[List]

  override def listMembersPaginated(
      orgId: OrgId,
      groupId: GroupId,
      search: Option[String],
      limit: Int,
      offset: Int,
  ): ConnectionIO[(List[GroupMember], Int)] = {
    val baseWhere = fr"""FROM group_members gm
                        JOIN users u ON u.id = gm.user_id
                        JOIN groups g ON gm.group_id = g.id
                        JOIN org_members om ON om.organization_id = g.organization_id AND om.user_id = gm.user_id
                        WHERE gm.group_id = $groupId
                          AND g.organization_id = $orgId"""

    val searchClause = search.fold(fr"") { s =>
      val pattern = s"%$s%"
      fr"AND (u.email ILIKE $pattern OR u.first_name ILIKE $pattern OR u.last_name ILIKE $pattern OR (u.first_name || ' ' || u.last_name) ILIKE $pattern)"
    }

    val whereClause = baseWhere ++ searchClause

    for {
      total   <- (fr"SELECT COUNT(*)" ++ whereClause).query[Int].unique
      members <- (fr"SELECT u.id, u.email, u.first_name, u.last_name" ++ whereClause ++
        fr"ORDER BY u.email LIMIT $limit OFFSET $offset")
        .query[GroupMember]
        .to[List]
    } yield (members, total)
  }

  override def listUserGroups(orgId: OrgId, userId: UserId): ConnectionIO[List[Group]] =
    sql"""SELECT g.id, g.organization_id, g.name, g.description, g.is_protected
          FROM groups g
          JOIN group_members gm ON gm.group_id = g.id
          WHERE gm.user_id = $userId AND g.organization_id = $orgId
          ORDER BY g.name"""
      .query[Group]
      .to[List]

  override def countOrgAdminGroupMembers(orgId: OrgId): ConnectionIO[Int] =
    sql"""SELECT COUNT(DISTINCT gm.user_id)
          FROM group_members gm
          JOIN groups g ON gm.group_id = g.id
          JOIN org_members om ON om.organization_id = g.organization_id AND om.user_id = gm.user_id
          WHERE g.organization_id = $orgId AND g.name = 'Administrators'"""
      .query[Int]
      .unique

  override def countOrgMembers(orgId: OrgId): ConnectionIO[Int] =
    sql"""SELECT COUNT(DISTINCT gm.user_id)
          FROM group_members gm
          JOIN groups g ON gm.group_id = g.id
          JOIN org_members om ON om.organization_id = g.organization_id AND om.user_id = gm.user_id
          WHERE g.organization_id = $orgId"""
      .query[Int]
      .unique

  override def countNonProtectedByOrg(orgId: OrgId): ConnectionIO[Int] =
    sql"""SELECT COUNT(*) FROM groups
         |WHERE organization_id = $orgId
         |  AND is_protected = false""".stripMargin
      .query[Int]
      .unique
}
