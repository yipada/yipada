package yipada.admin.http.endpoints

import cats.data.NonEmptyList
import sttp.tapir.{Codec, CodecFormat, DecodeResult, Schema, SchemaType}
import yipada.admin.http.ContextKeySuggestion
import yipada.admin.model.{
  AuditUser,
  AuthMethod,
  DeletedFeatureFlag,
  FlagKeyStyle,
  FlagRulesVersion,
  GroupSummary,
  OrgMemberInfo,
}
import yipada.core.model.{*, given}

/** Explicit Tapir Schema instances for domain types that can't be auto-derived */
object TapirSchemas {
  // Generic derivation for entity ID schemas
  private def entityIdSchema[A](using ev: EntityId[A]): Schema[A] =
    Schema.schemaForInt.map(n => ev.fromInt(n).toOption)(ev.value)

  // Generic derivation for entity ID path codecs
  private def entityIdPathCodec[A](using ev: EntityId[A]): Codec[String, A, CodecFormat.TextPlain] =
    Codec.int.mapDecode { n =>
      ev.fromInt(n) match {
        case Right(id) => DecodeResult.Value(id)
        case Left(err) => DecodeResult.Error(n.toString, new IllegalArgumentException(err))
      }
    }(ev.value)

  // Typed entity ID schemas
  given Schema[UserId]               = entityIdSchema[UserId]
  given Schema[OrgId]                = entityIdSchema[OrgId]
  given Schema[ProjectId]            = entityIdSchema[ProjectId]
  given Schema[EnvId]                = entityIdSchema[EnvId]
  given Schema[FeatureFlagId]        = entityIdSchema[FeatureFlagId]
  given Schema[SegmentId]            = entityIdSchema[SegmentId]
  given Schema[ApiKeyId]             = entityIdSchema[ApiKeyId]
  given Schema[GroupId]              = entityIdSchema[GroupId]
  given Schema[InvitationId]         = entityIdSchema[InvitationId]
  given Schema[PasswordResetTokenId] = entityIdSchema[PasswordResetTokenId]
  given Schema[AuditEntryId]         = entityIdSchema[AuditEntryId]
  given Schema[RefreshTokenId]       = entityIdSchema[RefreshTokenId]

  // Typed entity ID path codecs
  given Codec[String, UserId, CodecFormat.TextPlain]               = entityIdPathCodec[UserId]
  given Codec[String, OrgId, CodecFormat.TextPlain]                = entityIdPathCodec[OrgId]
  given Codec[String, ProjectId, CodecFormat.TextPlain]            = entityIdPathCodec[ProjectId]
  given Codec[String, EnvId, CodecFormat.TextPlain]                = entityIdPathCodec[EnvId]
  given Codec[String, FeatureFlagId, CodecFormat.TextPlain]        = entityIdPathCodec[FeatureFlagId]
  given Codec[String, SegmentId, CodecFormat.TextPlain]            = entityIdPathCodec[SegmentId]
  given Codec[String, ApiKeyId, CodecFormat.TextPlain]             = entityIdPathCodec[ApiKeyId]
  given Codec[String, GroupId, CodecFormat.TextPlain]              = entityIdPathCodec[GroupId]
  given Codec[String, InvitationId, CodecFormat.TextPlain]         = entityIdPathCodec[InvitationId]
  given Codec[String, PasswordResetTokenId, CodecFormat.TextPlain] = entityIdPathCodec[PasswordResetTokenId]
  given Codec[String, AuditEntryId, CodecFormat.TextPlain]         = entityIdPathCodec[AuditEntryId]
  given Codec[String, RefreshTokenId, CodecFormat.TextPlain]       = entityIdPathCodec[RefreshTokenId]

  // Key is an opaque type wrapping a refined String - define as simple string schema
  given keySchema: Schema[Key] = Schema.string.description("Flag key (non-empty string)")

  // Email is an opaque type wrapping a refined String - OpenAPI exposes it as a string
  given emailSchema: Schema[Email] = Schema.string.description("Email address (normalized to lowercase)")

  // Enums need explicit schemas
  given authMethodSchema: Schema[AuthMethod]       = Schema.derivedEnumeration.defaultStringBased
  given matchTypeSchema: Schema[MatchType]         = Schema.derivedEnumeration.defaultStringBased
  given flagValueTypeSchema: Schema[FlagValueType] = Schema.derivedEnumeration.defaultStringBased
  given flagKeyStyleSchema: Schema[FlagKeyStyle]   = Schema.derivedEnumeration.defaultStringBased

  // Helper to make a Seq field required (not optional) in OpenAPI
  private def requiredSeq[T](schema: Schema[Seq[T]]): Schema[Seq[T]] =
    schema.copy(isOptional = false)

  // Schemas with required array fields (Seq[T] defaults to optional in OpenAPI)
  given Schema[MatchCondition] = Schema.derived[MatchCondition]

  // NonEmptyList schema - represented as array with minItems: 1
  given nelMatchConditionSchema: Schema[NonEmptyList[MatchCondition]] =
    Schema.schemaForArray[MatchCondition].map(arr => NonEmptyList.fromList(arr.toList))(_.toList.toArray)

  // RuleCondition ADT schema - derived from enum cases
  given matchConditionsSchema: Schema[RuleCondition.MatchConditions] =
    Schema.derived[RuleCondition.MatchConditions]
  given matchSegmentSchema: Schema[RuleCondition.MatchSegment] =
    Schema.derived[RuleCondition.MatchSegment]
  given ruleConditionSchema: Schema[RuleCondition] =
    Schema.oneOfWrapped

  given Schema[MatchRule]         = Schema.derived[MatchRule]
  given Schema[Variant]           = Schema.derived[Variant]
  given Schema[Variants]          = Schema.derived[Variants].modify(_.variants)(requiredSeq)
  given Schema[FlagRules]         = Schema.derived[FlagRules].modify(_.matchRules)(requiredSeq)
  given Schema[FlagEnabledStatus] = Schema.derived[FlagEnabledStatus]
  given Schema[SegmentRule]       = Schema.derived[SegmentRule]
  given Schema[SegmentData]       = Schema.derived[SegmentData].modify(_.rules)(requiredSeq)
  given Schema[Segment]           = Schema.derived[Segment]

  // Helper to make a List field required
  private def requiredList[T](schema: Schema[List[T]]): Schema[List[T]] =
    schema.copy(isOptional = false)

  // OrgMemberInfo with required groups list
  given Schema[GroupSummary]  = Schema.derived[GroupSummary]
  given Schema[OrgMemberInfo] = Schema.derived[OrgMemberInfo].modify(_.groups)(requiredList)

  // Invitation DTOs with required array fields
  given Schema[InvitationListResponse] =
    Schema
      .derived[InvitationListResponse]
      .modify(_.groupIds)(requiredList)
      .modify(_.groupNames)(requiredList)

  // UserPermissionsResponse with required permissions list
  given Schema[UserPermission]          = Schema.derived[UserPermission]
  given Schema[UserPermissionsResponse] = Schema.derived[UserPermissionsResponse].modify(_.permissions)(requiredList)

  // Context key suggestion schema
  given Schema[ContextKeySuggestion] = Schema.derived[ContextKeySuggestion]

  // Flag versioning schemas
  given Schema[FeatureFlagData]    = Schema.derived[FeatureFlagData]
  given Schema[AuditUser]          = Schema.derived[AuditUser]
  given Schema[FlagRulesVersion]   = Schema.derived[FlagRulesVersion]
  given Schema[DeletedFeatureFlag] = Schema.derived[DeletedFeatureFlag]
}
