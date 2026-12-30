package yipada.admin.auth

import io.circe.{Decoder, Encoder}
import yipada.core.model.{EnvId, OrgId, ProjectId}

/**
 * Fine-grained action that can be permitted or denied.
 * Actions follow the pattern: resource:action
 */
sealed trait Action

object Action {
  enum Org extends Action {
    case Read, Manage, MemberManage, ProjectCreate, AnalyticsRead
  }

  enum Project extends Action {
    case Read, Manage, SegmentManage, FlagManage, AuditLogRead, EnvCreate
  }

  enum Env extends Action {
    case Manage, FlagRuleManage, ApiKeyManage
  }

  val all: Set[Action] = (Action.Org.values ++ Action.Project.values ++ Action.Env.values).toSet

  // Action -> database key mapping
  def toDbKey(action: Action): String = action match {
    case org: Org =>
      org match {
        case Org.Read          => "org:read"
        case Org.Manage        => "org:manage"
        case Org.MemberManage  => "org:member_manage"
        case Org.ProjectCreate => "org:project_create"
        case Org.AnalyticsRead => "org:analytics_read"
      }
    case project: Project =>
      project match {
        case Project.Read          => "project:read"
        case Project.Manage        => "project:manage"
        case Project.SegmentManage => "project:segment_manage"
        case Project.FlagManage    => "project:flag_manage"
        case Project.AuditLogRead  => "project:audit_log_read"
        case Project.EnvCreate     => "project:env_create"
      }
    case env: Env =>
      env match {
        case Env.Manage         => "env:manage"
        case Env.FlagRuleManage => "env:flag_rule_manage"
        case Env.ApiKeyManage   => "env:api_key_manage"
      }
  }

  private val fromDb: Map[String, Action] = all.map(a => toDbKey(a) -> a).toMap

  def fromDbKey(key: String): Option[Action] = fromDb.get(key)

  given Encoder[Action] = Encoder.encodeString.contramap(toDbKey)

  given Decoder[Action] = Decoder.decodeString.emap(key => fromDbKey(key).toRight(s"Unknown action: $key"))
}

/**
 * Permission scope - where does this permission apply?
 */
enum PermissionScope {
  case Organization(orgId: OrgId)
  case Project(orgId: OrgId, projectId: ProjectId)
  case Environment(orgId: OrgId, projectId: ProjectId, envId: EnvId)
}

object PermissionScope {
  extension (scope: PermissionScope) {
    def orgId: OrgId = scope match {
      case PermissionScope.Organization(o)      => o
      case PermissionScope.Project(o, _)        => o
      case PermissionScope.Environment(o, _, _) => o
    }

    def projectId: Option[ProjectId] = scope match {
      case PermissionScope.Organization(_)      => None
      case PermissionScope.Project(_, p)        => Some(p)
      case PermissionScope.Environment(_, p, _) => Some(p)
    }

    def envId: Option[EnvId] = scope match {
      case PermissionScope.Organization(_)      => None
      case PermissionScope.Project(_, _)        => None
      case PermissionScope.Environment(_, _, e) => Some(e)
    }

    /**
     * Whether a permission granted at this scope also applies at the required scope.
     * Organization scope covers all projects and environments within, project scope all environments within.
     */
    def covers(required: PermissionScope): Boolean = scope match {
      case PermissionScope.Organization(o)      => o == required.orgId
      case PermissionScope.Project(o, p)        => o == required.orgId && required.projectId.contains(p)
      case PermissionScope.Environment(_, _, _) => scope == required
    }
  }
}

/**
 * A resolved permission: action + scope where it applies.
 *
 * Permissions follow a hierarchical model:
 * - Org actions can only be granted at Organization scope
 * - Project actions can be granted at Organization scope (covers all projects) or Project scope
 * - Env actions can be granted at Organization scope (covers all envs), Project scope (covers project's envs), or Environment scope
 */
case class ResolvedPermission private (
    action: Action,
    scope: PermissionScope,
)
object ResolvedPermission {
  // Org actions - only at org scope
  def apply(orgAction: Action.Org, scope: PermissionScope.Organization): ResolvedPermission =
    new ResolvedPermission(orgAction, scope)

  // Project actions - at org or project scope
  def apply(projectAction: Action.Project, scope: PermissionScope.Organization): ResolvedPermission =
    new ResolvedPermission(projectAction, scope)

  def apply(projectAction: Action.Project, scope: PermissionScope.Project): ResolvedPermission =
    new ResolvedPermission(projectAction, scope)

  // Env actions - at org, project, or env scope
  def apply(envAction: Action.Env, scope: PermissionScope.Organization): ResolvedPermission =
    new ResolvedPermission(envAction, scope)

  def apply(envAction: Action.Env, scope: PermissionScope.Project): ResolvedPermission =
    new ResolvedPermission(envAction, scope)

  def apply(envAction: Action.Env, scope: PermissionScope.Environment): ResolvedPermission =
    new ResolvedPermission(envAction, scope)
}
