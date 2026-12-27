package yipada.admin.db.psql

import cats.data.NonEmptyList
import cats.effect.Clock
import cats.syntax.all.*
import org.typelevel.doobie.*
import org.typelevel.doobie.implicits.*
import yipada.admin.db.OrganizationRepo
import yipada.admin.db.psql.DoobieOps
import yipada.admin.model.*
import yipada.core.model.{GroupId, OrgId, UserId}

class OrganizationRepoPsql(clock: Clock[ConnectionIO] = Clock[ConnectionIO])
    extends OrganizationRepo[ConnectionIO]
    with DoobieOps {

  private case class OrgRow(id: OrgId, name: String)

  private def toOrganization(row: OrgRow): Organization =
    Organization(row.id, OrganizationData(row.name))

  override def insert(data: OrganizationData): ConnectionIO[Either[String, OrgId]] =
    clock.realTimeInstant.flatMap { ts =>
      sql"""INSERT INTO organizations (name, created_at, updated_at)
           |VALUES (${data.name}, $ts, $ts)""".stripMargin.update
        .withUniqueGeneratedKeys[OrgId]("id")
        .attemptSql
        .map(_.left.map(_.getMessage))
    }

  override def create(name: String): ConnectionIO[Either[String, OrgId]] =
    insert(OrganizationData(name))

  override def update(id: OrgId, data: OrganizationData): ConnectionIO[Either[String, Int]] =
    clock.realTimeInstant.flatMap { ts =>
      sql"""UPDATE organizations
           |SET name = ${data.name}, updated_at = $ts
           |WHERE id = $id""".stripMargin.update.run.attemptSql
        .map(_.left.map(_.getMessage))
    }

  override def getById(id: OrgId): ConnectionIO[Option[Organization]] =
    sql"""SELECT o.id, o.name FROM organizations o
         |WHERE o.id = $id""".stripMargin
      .query[OrgRow]
      .option
      .map(_.map(toOrganization))

  override def list: ConnectionIO[List[Organization]] =
    sql"""SELECT o.id, o.name FROM organizations o
         |ORDER BY o.name""".stripMargin
      .query[OrgRow]
      .to[List]
      .map(_.map(toOrganization))

  override def listByIds(ids: List[OrgId]): ConnectionIO[List[Organization]] =
    NonEmptyList.fromList(ids) match {
      case None      => List.empty[Organization].pure[ConnectionIO]
      case Some(nel) =>
        val idsFragment = Fragments.in(fr"o.id", nel)
        (fr"""SELECT o.id, o.name FROM organizations o
                 |WHERE """.stripMargin ++ idsFragment ++ fr" ORDER BY o.name")
          .query[OrgRow]
          .to[List]
          .map(_.map(toOrganization))
    }

  override def listByUserId(userId: UserId): ConnectionIO[List[Organization]] =
    sql"""SELECT o.id, o.name FROM organizations o
         |JOIN org_members om ON o.id = om.organization_id
         |WHERE om.user_id = $userId
         |ORDER BY o.name""".stripMargin
      .query[OrgRow]
      .to[List]
      .map(_.map(toOrganization))

  override def delete(id: OrgId): ConnectionIO[Boolean] =
    sql"DELETE FROM organizations WHERE id = $id".update.run.map(_ > 0)

  override def listMembersWithGroups(orgId: OrgId): ConnectionIO[List[OrgMemberInfo]] =
    // Get all users who are members of this org
    for {
      // Get all users in this org via org_members
      users <- sql"""SELECT u.id, u.email, u.first_name, u.last_name, u.auth_method
                    |FROM users u
                    |JOIN org_members om ON om.user_id = u.id
                    |WHERE om.organization_id = $orgId
                    |ORDER BY u.email""".stripMargin
        .query[(UserId, String, String, String, AuthMethod)]
        .to[List]
      // Get group memberships for all users in this org
      userGroups <- sql"""SELECT gm.user_id, g.id, g.name
                         |FROM group_members gm
                         |JOIN groups g ON gm.group_id = g.id
                         |WHERE g.organization_id = $orgId
                         |ORDER BY g.name""".stripMargin
        .query[(UserId, GroupId, String)]
        .to[List]
      // Build a map of user_id -> List[GroupSummary]
      groupsByUser = userGroups.groupBy(_._1).map { case (userId, groups) =>
        userId -> groups.map { case (_, gId, gName) => GroupSummary(gId, gName) }
      }
    } yield users.map { case (userId, email, firstName, lastName, authMethod) =>
      OrgMemberInfo(
        userId = userId,
        email = email,
        firstName = firstName,
        lastName = lastName,
        authMethod = authMethod,
        groups = groupsByUser.getOrElse(userId, List.empty),
      )
    }

  override def listMembersWithGroupsPaginated(
      orgId: OrgId,
      search: Option[String],
      limit: Int,
      offset: Int,
  ): ConnectionIO[(List[OrgMemberInfo], Int)] = {
    val baseWhere = fr"""FROM users u
                        |JOIN org_members om ON om.user_id = u.id
                        |WHERE om.organization_id = $orgId""".stripMargin

    val searchClause = search.fold(fr"") { s =>
      val pattern = s"%$s%"
      fr"AND (u.email ILIKE $pattern OR u.first_name ILIKE $pattern OR u.last_name ILIKE $pattern OR (u.first_name || ' ' || u.last_name) ILIKE $pattern)"
    }

    val whereClause = baseWhere ++ searchClause

    for {
      total <- (fr"SELECT COUNT(*)" ++ whereClause).query[Int].unique
      users <- (fr"SELECT u.id, u.email, u.first_name, u.last_name, u.auth_method" ++ whereClause ++
        fr"ORDER BY u.email LIMIT $limit OFFSET $offset")
        .query[(UserId, String, String, String, AuthMethod)]
        .to[List]
      userIds = users.map(_._1)
      userGroups <- NonEmptyList.fromList(userIds) match {
        case None      => List.empty[(UserId, GroupId, String)].pure[ConnectionIO]
        case Some(nel) =>
          val idsFragment = Fragments.in(fr"gm.user_id", nel)
          (fr"""SELECT gm.user_id, g.id, g.name
               |FROM group_members gm
               |JOIN groups g ON gm.group_id = g.id
               |WHERE g.organization_id = $orgId AND""".stripMargin ++ idsFragment ++ fr"ORDER BY g.name")
            .query[(UserId, GroupId, String)]
            .to[List]
      }
      groupsByUser = userGroups.groupBy(_._1).map { case (userId, groups) =>
        userId -> groups.map { case (_, gId, gName) => GroupSummary(gId, gName) }
      }
    } yield (
      users.map { case (userId, email, firstName, lastName, authMethod) =>
        OrgMemberInfo(
          userId = userId,
          email = email,
          firstName = firstName,
          lastName = lastName,
          authMethod = authMethod,
          groups = groupsByUser.getOrElse(userId, List.empty),
        )
      },
      total,
    )
  }
}
