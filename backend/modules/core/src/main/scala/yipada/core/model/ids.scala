package yipada.core.model

import io.github.iltotore.iron.*
import io.github.iltotore.iron.constraint.numeric.Positive0

/** Typeclass for entity ID operations, enabling generic codec derivation */
trait EntityId[A] {
  def value(a: A): Int
  def fromInt(n: Int): Either[String, A]
  def fromIntUnsafe(n: Int): A
}

object EntityId {
  def apply[A](using ev: EntityId[A]): EntityId[A] = ev
}

// Entity ID types - each extends RefinedType for consistency with Id and Key

type UserId = UserId.T
object UserId extends RefinedType[Int, Positive0]
given EntityId[UserId] with {
  def value(a: UserId): Int                   = a.value
  def fromInt(n: Int): Either[String, UserId] = UserId.either(n)
  def fromIntUnsafe(n: Int): UserId           = UserId.applyUnsafe(n)
}

type OrgId = OrgId.T
object OrgId extends RefinedType[Int, Positive0]
given EntityId[OrgId] with {
  def value(a: OrgId): Int                   = a.value
  def fromInt(n: Int): Either[String, OrgId] = OrgId.either(n)
  def fromIntUnsafe(n: Int): OrgId           = OrgId.applyUnsafe(n)
}

type ProjectId = ProjectId.T
object ProjectId extends RefinedType[Int, Positive0]
given EntityId[ProjectId] with {
  def value(a: ProjectId): Int                   = a.value
  def fromInt(n: Int): Either[String, ProjectId] = ProjectId.either(n)
  def fromIntUnsafe(n: Int): ProjectId           = ProjectId.applyUnsafe(n)
}

type EnvId = EnvId.T
object EnvId extends RefinedType[Int, Positive0]
given EntityId[EnvId] with {
  def value(a: EnvId): Int                   = a.value
  def fromInt(n: Int): Either[String, EnvId] = EnvId.either(n)
  def fromIntUnsafe(n: Int): EnvId           = EnvId.applyUnsafe(n)
}

type FeatureFlagId = FeatureFlagId.T
object FeatureFlagId extends RefinedType[Int, Positive0]
given EntityId[FeatureFlagId] with {
  def value(a: FeatureFlagId): Int                   = a.value
  def fromInt(n: Int): Either[String, FeatureFlagId] = FeatureFlagId.either(n)
  def fromIntUnsafe(n: Int): FeatureFlagId           = FeatureFlagId.applyUnsafe(n)
}

type SegmentId = SegmentId.T
object SegmentId extends RefinedType[Int, Positive0]
given EntityId[SegmentId] with {
  def value(a: SegmentId): Int                   = a.value
  def fromInt(n: Int): Either[String, SegmentId] = SegmentId.either(n)
  def fromIntUnsafe(n: Int): SegmentId           = SegmentId.applyUnsafe(n)
}

type ApiKeyId = ApiKeyId.T
object ApiKeyId extends RefinedType[Int, Positive0]
given EntityId[ApiKeyId] with {
  def value(a: ApiKeyId): Int                   = a.value
  def fromInt(n: Int): Either[String, ApiKeyId] = ApiKeyId.either(n)
  def fromIntUnsafe(n: Int): ApiKeyId           = ApiKeyId.applyUnsafe(n)
}

type GroupId = GroupId.T
object GroupId extends RefinedType[Int, Positive0]
given EntityId[GroupId] with {
  def value(a: GroupId): Int                   = a.value
  def fromInt(n: Int): Either[String, GroupId] = GroupId.either(n)
  def fromIntUnsafe(n: Int): GroupId           = GroupId.applyUnsafe(n)
}

type InvitationId = InvitationId.T
object InvitationId extends RefinedType[Int, Positive0]
given EntityId[InvitationId] with {
  def value(a: InvitationId): Int                   = a.value
  def fromInt(n: Int): Either[String, InvitationId] = InvitationId.either(n)
  def fromIntUnsafe(n: Int): InvitationId           = InvitationId.applyUnsafe(n)
}

type PasswordResetTokenId = PasswordResetTokenId.T
object PasswordResetTokenId extends RefinedType[Int, Positive0]
given EntityId[PasswordResetTokenId] with {
  def value(a: PasswordResetTokenId): Int                   = a.value
  def fromInt(n: Int): Either[String, PasswordResetTokenId] = PasswordResetTokenId.either(n)
  def fromIntUnsafe(n: Int): PasswordResetTokenId           = PasswordResetTokenId.applyUnsafe(n)
}

type AuditEntryId = AuditEntryId.T
object AuditEntryId extends RefinedType[Int, Positive0]
given EntityId[AuditEntryId] with {
  def value(a: AuditEntryId): Int                   = a.value
  def fromInt(n: Int): Either[String, AuditEntryId] = AuditEntryId.either(n)
  def fromIntUnsafe(n: Int): AuditEntryId           = AuditEntryId.applyUnsafe(n)
}

type RefreshTokenId = RefreshTokenId.T
object RefreshTokenId extends RefinedType[Int, Positive0]
given EntityId[RefreshTokenId] with {
  def value(a: RefreshTokenId): Int                   = a.value
  def fromInt(n: Int): Either[String, RefreshTokenId] = RefreshTokenId.either(n)
  def fromIntUnsafe(n: Int): RefreshTokenId           = RefreshTokenId.applyUnsafe(n)
}

type EmailConfirmationTokenId = EmailConfirmationTokenId.T
object EmailConfirmationTokenId extends RefinedType[Int, Positive0]
given EntityId[EmailConfirmationTokenId] with {
  def value(a: EmailConfirmationTokenId): Int                   = a.value
  def fromInt(n: Int): Either[String, EmailConfirmationTokenId] = EmailConfirmationTokenId.either(n)
  def fromIntUnsafe(n: Int): EmailConfirmationTokenId           = EmailConfirmationTokenId.applyUnsafe(n)
}
