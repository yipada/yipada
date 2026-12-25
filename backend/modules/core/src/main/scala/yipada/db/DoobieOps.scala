package yipada.db

import org.typelevel.doobie.Meta
import yipada.core.model.{*, given}

trait DoobieOps {
  // Generic derivation for entity IDs
  private def entityIdMeta[A](using ev: EntityId[A]): Meta[A] =
    Meta[Int].imap(ev.fromIntUnsafe)(ev.value)

  given keyMeta: Meta[Key] = Meta[String].imap(Key.applyUnsafe)(_.value)
  // Reads normalize defensively; after V048 all stored emails are already normalized.
  given emailMeta: Meta[Email]                 = Meta[String].imap(Email.fromStringUnsafe)(_.value)
  given matchTypeMeta: Meta[MatchType]         = Meta[String].imap(MatchType.valueOf)(_.toString)
  given flagValueTypeMeta: Meta[FlagValueType] =
    Meta[String].imap(FlagValueType.valueOf)(_.toString)
  export org.typelevel.doobie.postgres.implicits.JavaInstantMeta

  // Typed entity ID Meta instances
  given userIdMeta: Meta[UserId]                                     = entityIdMeta[UserId]
  given organizationIdMeta: Meta[OrgId]                              = entityIdMeta[OrgId]
  given projectIdMeta: Meta[ProjectId]                               = entityIdMeta[ProjectId]
  given environmentIdMeta: Meta[EnvId]                               = entityIdMeta[EnvId]
  given featureFlagIdMeta: Meta[FeatureFlagId]                       = entityIdMeta[FeatureFlagId]
  given segmentIdMeta: Meta[SegmentId]                               = entityIdMeta[SegmentId]
  given apiKeyIdMeta: Meta[ApiKeyId]                                 = entityIdMeta[ApiKeyId]
  given groupIdMeta: Meta[GroupId]                                   = entityIdMeta[GroupId]
  given invitationIdMeta: Meta[InvitationId]                         = entityIdMeta[InvitationId]
  given passwordResetTokenIdMeta: Meta[PasswordResetTokenId]         = entityIdMeta[PasswordResetTokenId]
  given auditEntryIdMeta: Meta[AuditEntryId]                         = entityIdMeta[AuditEntryId]
  given refreshTokenIdMeta: Meta[RefreshTokenId]                     = entityIdMeta[RefreshTokenId]
  given emailConfirmationTokenIdMeta: Meta[EmailConfirmationTokenId] = entityIdMeta[EmailConfirmationTokenId]
}

object DoobieOps extends DoobieOps
