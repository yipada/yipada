package yipada.admin.db.psql

import cats.effect.Clock
import cats.syntax.all.*
import org.typelevel.doobie.*
import org.typelevel.doobie.free.connection.pure as connPure
import org.typelevel.doobie.implicits.*
import yipada.admin.auth.{Action, PermissionScope}
import yipada.admin.db.GroupPermissionRepo
import yipada.core.model.{EnvId, GroupId, OrgId, ProjectId, UserId}

class GroupPermissionRepoPsql(clock: Clock[ConnectionIO] = Clock[ConnectionIO])
    extends GroupPermissionRepo[ConnectionIO]
    with DoobieOps {

  override def assignAction(
      orgId: OrgId,
      groupId: GroupId,
      action: Action,
      scope: PermissionScope,
  ): ConnectionIO[Unit] =
    clock.realTimeInstant.flatMap { ts =>
      scope match {
        case PermissionScope.Organization(_) =>
          sql"""INSERT INTO group_permissions (group_id, action, project_id, environment_id, created_at)
                SELECT $groupId, $action, NULL, NULL, $ts
                FROM groups g
                WHERE g.id = $groupId AND g.organization_id = $orgId
                ON CONFLICT (group_id, action) WHERE project_id IS NULL AND environment_id IS NULL
                DO NOTHING""".update.run.void
        case PermissionScope.Project(_, projectId) =>
          sql"""INSERT INTO group_permissions (group_id, action, project_id, environment_id, created_at)
                SELECT $groupId, $action, $projectId, NULL, $ts
                FROM groups g
                WHERE g.id = $groupId AND g.organization_id = $orgId
                ON CONFLICT (group_id, action, project_id) WHERE project_id IS NOT NULL AND environment_id IS NULL
                DO NOTHING""".update.run.void
        case PermissionScope.Environment(_, projectId, envId) =>
          sql"""INSERT INTO group_permissions (group_id, action, project_id, environment_id, created_at)
                SELECT $groupId, $action, $projectId, $envId, $ts
                FROM groups g
                WHERE g.id = $groupId AND g.organization_id = $orgId
                ON CONFLICT (group_id, action, project_id, environment_id) WHERE environment_id IS NOT NULL
                DO NOTHING""".update.run.void
      }
    }

  override def removeAction(
      orgId: OrgId,
      groupId: GroupId,
      action: Action,
      scope: PermissionScope,
  ): ConnectionIO[Boolean] = {
    val (projectId, envId) = scopeToIds(scope)
    (projectId, envId) match {
      case (None, None) =>
        sql"""DELETE FROM group_permissions gp
              USING groups g
              WHERE gp.group_id = $groupId AND gp.action = $action
              AND gp.project_id IS NULL AND gp.environment_id IS NULL
              AND gp.group_id = g.id AND g.organization_id = $orgId""".update.run.map(_ > 0)
      case (Some(pid), None) =>
        sql"""DELETE FROM group_permissions gp
              USING groups g
              WHERE gp.group_id = $groupId AND gp.action = $action
              AND gp.project_id = $pid AND gp.environment_id IS NULL
              AND gp.group_id = g.id AND g.organization_id = $orgId""".update.run.map(_ > 0)
      case (Some(pid), Some(eid)) =>
        sql"""DELETE FROM group_permissions gp
              USING groups g
              WHERE gp.group_id = $groupId AND gp.action = $action
              AND gp.project_id = $pid AND gp.environment_id = $eid
              AND gp.group_id = g.id AND g.organization_id = $orgId""".update.run.map(_ > 0)
      case _ =>
        connPure(false)
    }
  }

  override def listGroupActions(orgId: OrgId, groupId: GroupId): ConnectionIO[List[(Action, PermissionScope)]] =
    sql"""SELECT gp.action, g.organization_id, gp.project_id, gp.environment_id
          FROM group_permissions gp
          JOIN groups g ON g.id = gp.group_id
          WHERE gp.group_id = $groupId AND g.organization_id = $orgId
          ORDER BY gp.action"""
      .query[(Action, OrgId, Option[ProjectId], Option[EnvId])]
      .to[List]
      .map(_.map { case (action, oId, projectId, envId) =>
        (action, idsToScope(oId, projectId, envId))
      })

  override def getUserActionsViaGroups(userId: UserId): ConnectionIO[List[(Action, PermissionScope)]] =
    sql"""SELECT gp.action, g.organization_id, gp.project_id, gp.environment_id
          FROM group_permissions gp
          JOIN groups g ON g.id = gp.group_id
          JOIN group_members gm ON gm.group_id = g.id
          WHERE gm.user_id = $userId"""
      .query[(Action, OrgId, Option[ProjectId], Option[EnvId])]
      .to[List]
      .map(_.map { case (action, orgId, projectId, envId) =>
        (action, idsToScope(orgId, projectId, envId))
      })

  override def assignActions(
      orgId: OrgId,
      groupId: GroupId,
      actions: Set[Action],
      scope: PermissionScope,
  ): ConnectionIO[Unit] =
    actions.toList.traverse_(action => assignAction(orgId, groupId, action, scope))

  override def removeAllActionsAtScope(
      orgId: OrgId,
      groupId: GroupId,
      scope: PermissionScope,
  ): ConnectionIO[Int] = {
    val (projectId, envId) = scopeToIds(scope)
    (projectId, envId) match {
      case (None, None) =>
        sql"""DELETE FROM group_permissions gp
              USING groups g
              WHERE gp.group_id = $groupId
              AND gp.project_id IS NULL AND gp.environment_id IS NULL
              AND gp.group_id = g.id AND g.organization_id = $orgId""".update.run
      case (Some(pid), None) =>
        sql"""DELETE FROM group_permissions gp
              USING groups g
              WHERE gp.group_id = $groupId
              AND gp.project_id = $pid AND gp.environment_id IS NULL
              AND gp.group_id = g.id AND g.organization_id = $orgId""".update.run
      case (Some(pid), Some(eid)) =>
        sql"""DELETE FROM group_permissions gp
              USING groups g
              WHERE gp.group_id = $groupId
              AND gp.project_id = $pid AND gp.environment_id = $eid
              AND gp.group_id = g.id AND g.organization_id = $orgId""".update.run
      case _ =>
        connPure(0)
    }
  }

  override def setActionsAtScope(
      orgId: OrgId,
      groupId: GroupId,
      actions: Set[Action],
      scope: PermissionScope,
  ): ConnectionIO[Unit] =
    removeAllActionsAtScope(orgId, groupId, scope) >> assignActions(orgId, groupId, actions, scope)

  override def clearAllPermissions(orgId: OrgId, groupId: GroupId): ConnectionIO[Int] =
    sql"""DELETE FROM group_permissions gp
          USING groups g
          WHERE gp.group_id = $groupId
          AND gp.group_id = g.id
          AND g.organization_id = $orgId""".update.run

  private def scopeToIds(scope: PermissionScope): (Option[ProjectId], Option[EnvId]) = scope match {
    case PermissionScope.Organization(_)          => (None, None)
    case PermissionScope.Project(_, pid)          => (Some(pid), None)
    case PermissionScope.Environment(_, pid, eid) => (Some(pid), Some(eid))
  }

  private def idsToScope(
      orgId: OrgId,
      projectId: Option[ProjectId],
      envId: Option[EnvId],
  ): PermissionScope =
    (projectId, envId) match {
      case (None, None)           => PermissionScope.Organization(orgId)
      case (Some(pid), None)      => PermissionScope.Project(orgId, pid)
      case (Some(pid), Some(eid)) => PermissionScope.Environment(orgId, pid, eid)
      case (None, Some(_))        => PermissionScope.Organization(orgId) // Invalid state, default to org
    }
}
