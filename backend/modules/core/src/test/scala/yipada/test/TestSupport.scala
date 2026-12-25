package yipada.test

import yipada.core.model.*

/** Test utilities for creating domain types from primitive values. */
trait TestSupport {

  /** Create a Key from a String. Use only in tests with known-valid kebab-case values. */
  def testKey(s: String): Key = Key.applyUnsafe(s)

  // Typed entity ID test helpers
  def userId(n: Int): UserId                             = UserId.applyUnsafe(n)
  def orgId(n: Int): OrgId                               = OrgId.applyUnsafe(n)
  def projectId(n: Int): ProjectId                       = ProjectId.applyUnsafe(n)
  def envId(n: Int): EnvId                               = EnvId.applyUnsafe(n)
  def featureFlagId(n: Int): FeatureFlagId               = FeatureFlagId.applyUnsafe(n)
  def segmentId(n: Int): SegmentId                       = SegmentId.applyUnsafe(n)
  def apiKeyId(n: Int): ApiKeyId                         = ApiKeyId.applyUnsafe(n)
  def groupId(n: Int): GroupId                           = GroupId.applyUnsafe(n)
  def invitationId(n: Int): InvitationId                 = InvitationId.applyUnsafe(n)
  def passwordResetTokenId(n: Int): PasswordResetTokenId = PasswordResetTokenId.applyUnsafe(n)
  def auditEntryId(n: Int): AuditEntryId                 = AuditEntryId.applyUnsafe(n)
  def refreshTokenId(n: Int): RefreshTokenId             = RefreshTokenId.applyUnsafe(n)
}
