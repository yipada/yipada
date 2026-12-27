package yipada.admin.model

import yipada.core.model.{
  ApiKeyId,
  AuditEntryId,
  Email,
  EmailConfirmationTokenId,
  EnvId,
  GroupId,
  InvitationId,
  OrgId,
  PasswordResetTokenId,
  ProjectId,
  UserId,
}

import java.time.Instant

enum AuthMethod {
  case Password
  case Oidc
}

enum Theme {
  case Light
  case Dark
}

case class UserPreferences(
    userId: UserId,
    theme: Theme,
)

case class UserDetails(
    email: Email,
    firstName: String,
    lastName: String,
)

case class UserData(
    externalId: Option[String],
    authMethod: AuthMethod,
    details: UserDetails,
)

case class User(
    id: UserId,
    data: UserData,
)

case class OrganizationData(
    name: String
)

case class Organization(
    id: OrgId,
    data: OrganizationData,
)

/** Member info with group memberships */
case class OrgMemberInfo(
    userId: UserId,
    email: String,
    firstName: String,
    lastName: String,
    authMethod: AuthMethod,
    groups: List[GroupSummary],
)

case class GroupSummary(
    id: GroupId,
    name: String,
)

case class ProjectData(
    name: String,
    color: String,
    flagKeyStyle: FlagKeyStyle,
)

case class CreateProjectRequest(
    name: String,
    color: String,
    flagKeyStyle: FlagKeyStyle,
    environments: Option[List[EnvironmentData]],
) {
  def toProjectData: ProjectData = ProjectData(name, color, flagKeyStyle)
}

case class Project(
    id: ProjectId,
    data: ProjectData,
)

case class EnvironmentData(
    name: String,
    description: Option[String],
    color: String,
    sortOrder: Int = 0,
)

case class Environment(
    id: EnvId,
    data: EnvironmentData,
)

enum AuditAction {
  case Create
  case Update
  case Delete
}

enum EntityType {
  case Organization
  case Project
  case Environment
  case Flag
  case FlagRules
  case Segment
  case ApiKey
  case User
}

case class AuditEntry(
    id: AuditEntryId,
    timestamp: Instant,
    userId: UserId,
    action: AuditAction,
    entityType: EntityType,
    entityId: Int,
    organizationId: Option[OrgId],
    projectId: Option[ProjectId],
    beforeValue: Option[String],
    afterValue: Option[String],
)

case class AuditUser(
    firstName: String,
    lastName: String,
    email: String,
)

case class AuditEntryWithUser(
    id: AuditEntryId,
    timestamp: Instant,
    user: Option[AuditUser],
    action: AuditAction,
    entityType: EntityType,
    entityId: Int,
    beforeValue: Option[String],
    afterValue: Option[String],
)

case class Invitation(
    id: InvitationId,
    organizationId: OrgId,
    email: Email,
    groupIds: List[GroupId],
    token: String,
    invitedBy: UserId,
    createdAt: Instant,
    expiresAt: Instant,
    acceptedAt: Option[Instant],
    acceptedBy: Option[UserId],
) {
  def isExpired(time: Instant): Boolean = time.isAfter(expiresAt)
  def isAccepted: Boolean               = acceptedAt.isDefined
  def isPending(time: Instant): Boolean = !isAccepted && !isExpired(time)
}

case class PasswordResetToken(
    id: PasswordResetTokenId,
    userId: UserId,
    token: String,
    createdBy: UserId,
    createdAt: Instant,
    expiresAt: Instant,
    usedAt: Option[Instant],
) {
  def isExpired(time: Instant): Boolean = time.isAfter(expiresAt)
  def isUsed: Boolean                   = usedAt.isDefined
  def isValid(time: Instant): Boolean   = !isExpired(time) && !isUsed
}

case class ApiKeyData(
    tokenPrefix: String,
    token: String,
    isPrimary: Boolean,
    validUntil: Option[Instant],
    lastUsedAt: Option[Instant],
)

case class ApiKey(
    id: ApiKeyId,
    data: ApiKeyData,
)

/**
 * Group data for creation/updates.
 */
case class GroupData(
    name: String,
    description: Option[String],
)

/**
 * Group definition.
 * Groups are always organization-level.
 * Protected groups cannot be renamed or deleted (e.g., "Administrators" group).
 */
case class Group(
    id: GroupId,
    organizationId: OrgId,
    name: String,
    description: Option[String],
    isProtected: Boolean = false,
)

/**
 * Group member info.
 */
case class GroupMember(
    userId: UserId,
    email: String,
    firstName: String,
    lastName: String,
)

/**
 * Email confirmation token for verifying user email addresses.
 */
case class EmailConfirmationToken(
    id: EmailConfirmationTokenId,
    userId: UserId,
    email: String,
    token: String,
    createdAt: Instant,
    expiresAt: Instant,
    confirmedAt: Option[Instant],
) {
  def isExpired(time: Instant): Boolean = time.isAfter(expiresAt)
  def isConfirmed: Boolean              = confirmedAt.isDefined
  def isValid(time: Instant): Boolean   = !isExpired(time) && !isConfirmed
}

enum FlagKeyStyle {
  case Kebab
  case Camel
  case Snake
  case Pascal
  case Dot
  case ScreamingSnake
}

// =============================================================================
// FLAG VERSIONING
// =============================================================================

/**
 * A versioned snapshot of flag rules for a specific environment.
 */
case class FlagRulesVersion(
    version: Int,
    snapshot: yipada.core.model.FlagRules,
    user: Option[AuditUser],
    createdAt: Instant,
)

/**
 * A soft-deleted feature flag with deletion metadata.
 */
case class DeletedFeatureFlag(
    id: yipada.core.model.FeatureFlagId,
    data: yipada.core.model.FeatureFlagData,
    deletedAt: Instant,
    deletedBy: Option[AuditUser],
)
