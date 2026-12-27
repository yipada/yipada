package yipada.admin.http

import cats.data.NonEmptyList
import io.circe.generic.semiauto.deriveCodec
import io.circe.{Codec, Decoder, Encoder}
import io.github.iltotore.iron.circe.given
import yipada.admin.model.*
import yipada.core.model.{*, given}

import scala.util.Try

object Codecs {
  // Generic derivation for entity IDs
  private def entityIdCodec[A](using ev: EntityId[A]): Codec[A] =
    Codec.from(
      Decoder.decodeInt.emap(ev.fromInt),
      Encoder.encodeInt.contramap(ev.value),
    )

  // Typed entity ID codecs
  given Codec[UserId]               = entityIdCodec[UserId]
  given Codec[OrgId]                = entityIdCodec[OrgId]
  given Codec[ProjectId]            = entityIdCodec[ProjectId]
  given Codec[EnvId]                = entityIdCodec[EnvId]
  given Codec[FeatureFlagId]        = entityIdCodec[FeatureFlagId]
  given Codec[SegmentId]            = entityIdCodec[SegmentId]
  given Codec[ApiKeyId]             = entityIdCodec[ApiKeyId]
  given Codec[GroupId]              = entityIdCodec[GroupId]
  given Codec[InvitationId]         = entityIdCodec[InvitationId]
  given Codec[PasswordResetTokenId] = entityIdCodec[PasswordResetTokenId]
  given Codec[AuditEntryId]         = entityIdCodec[AuditEntryId]
  given Codec[RefreshTokenId]       = entityIdCodec[RefreshTokenId]

  // Email codec: the decoder normalizes (trim + lowercase), so any inbound email is
  // normalized at the JSON boundary. Overrides Iron's validate-only generic codec.
  given Codec[Email] = Codec.from(
    Decoder.decodeString.emap(Email.fromString),
    Encoder.encodeString.contramap(_.value),
  )

  given matchTypeCodec: Codec[MatchType] = Codec.from(
    Decoder.decodeString.emap { str =>
      Try(MatchType.valueOf(str)).toEither.left.map(_ => s"Invalid match type: $str")
    },
    Encoder.encodeString.contramap(_.toString),
  )
  given flagValueTypeCodec: Codec[FlagValueType] = Codec.from(
    Decoder.decodeString.emap { str =>
      Try(FlagValueType.valueOf(str)).toEither.left.map(_ => s"Invalid flag value type: $str")
    },
    Encoder.encodeString.contramap(_.toString),
  )
  given flagKeyStyleCodec: Codec[FlagKeyStyle] = Codec.from(
    Decoder.decodeString.emap { str =>
      Try(FlagKeyStyle.valueOf(str)).toEither.left.map(_ => s"Invalid flag key style: $str")
    },
    Encoder.encodeString.contramap(_.toString),
  )

  // Custom decoder for EnvironmentData to make sortOrder optional with default
  given environmentDataCodec: Codec[EnvironmentData] = Codec.from(
    Decoder.instance { cursor =>
      for {
        name        <- cursor.downField("name").as[String]
        description <- cursor.downField("description").as[Option[String]]
        color       <- cursor.downField("color").as[String]
        sortOrder   <- cursor.downField("sortOrder").as[Option[Int]].map(_.getOrElse(0))
      } yield EnvironmentData(name, description, color, sortOrder)
    },
    Encoder.instance { env =>
      io.circe.Json.obj(
        "name"        -> Encoder.encodeString(env.name),
        "description" -> Encoder.encodeOption[String].apply(env.description),
        "color"       -> Encoder.encodeString(env.color),
        "sortOrder"   -> Encoder.encodeInt(env.sortOrder),
      )
    },
  )

  // Custom decoder for ProjectData to make flagKeyStyle optional with default
  given projectDataCodec: Codec[ProjectData] = Codec.from(
    Decoder.instance { cursor =>
      for {
        name         <- cursor.downField("name").as[String]
        color        <- cursor.downField("color").as[String]
        flagKeyStyle <- cursor.downField("flagKeyStyle").as[Option[FlagKeyStyle]].map(_.getOrElse(FlagKeyStyle.Kebab))
      } yield ProjectData(name, color, flagKeyStyle)
    },
    Encoder.instance { pd =>
      io.circe.Json.obj(
        "name"         -> Encoder.encodeString(pd.name),
        "color"        -> Encoder.encodeString(pd.color),
        "flagKeyStyle" -> Encoder[FlagKeyStyle].apply(pd.flagKeyStyle),
      )
    },
  )
  given createProjectRequestCodec: Codec[CreateProjectRequest] = Codec.from(
    Decoder.instance { cursor =>
      for {
        name         <- cursor.downField("name").as[String]
        color        <- cursor.downField("color").as[String]
        flagKeyStyle <- cursor.downField("flagKeyStyle").as[Option[FlagKeyStyle]].map(_.getOrElse(FlagKeyStyle.Kebab))
        environments <- cursor.downField("environments").as[Option[List[EnvironmentData]]]
      } yield CreateProjectRequest(name, color, flagKeyStyle, environments)
    },
    Encoder.instance { req =>
      io.circe.Json.obj(
        "name"         -> Encoder.encodeString(req.name),
        "color"        -> Encoder.encodeString(req.color),
        "flagKeyStyle" -> Encoder[FlagKeyStyle].apply(req.flagKeyStyle),
        "environments" -> Encoder.encodeOption[List[EnvironmentData]].apply(req.environments),
      )
    },
  )
  given projectCodec: Codec[Project] = deriveCodec

  given environmentCodec: Codec[Environment]         = deriveCodec
  given featureFlagDataCodec: Codec[FeatureFlagData] = deriveCodec
  given featureFlagCodec: Codec[FeatureFlag]         = deriveCodec
  given matchConditionCodec: Codec[MatchCondition]   = deriveCodec

  // NonEmptyList codec - encode as regular list, decode with validation
  given nelMatchConditionEncoder: Encoder[NonEmptyList[MatchCondition]] =
    Encoder.encodeList[MatchCondition].contramap(_.toList)
  given nelMatchConditionDecoder: Decoder[NonEmptyList[MatchCondition]] =
    Decoder.decodeList[MatchCondition].emap { list =>
      NonEmptyList.fromList(list).toRight("conditions must be non-empty")
    }

  // RuleCondition ADT codec - discriminated by case name
  given ruleConditionEncoder: Encoder[RuleCondition] = Encoder.instance {
    case RuleCondition.MatchConditions(conditions) =>
      io.circe.Json.obj("MatchConditions" -> io.circe.Json.obj("conditions" -> nelMatchConditionEncoder(conditions)))
    case RuleCondition.MatchSegment(segmentId) =>
      io.circe.Json.obj("MatchSegment" -> io.circe.Json.obj("segmentId" -> Encoder[SegmentId].apply(segmentId)))
  }
  given ruleConditionDecoder: Decoder[RuleCondition] = Decoder.instance { cursor =>
    cursor.downField("MatchConditions").downField("conditions").as[NonEmptyList[MatchCondition]] match {
      case Right(conditions) => Right(RuleCondition.MatchConditions(conditions))
      case Left(_)           =>
        cursor.downField("MatchSegment").downField("segmentId").as[SegmentId].map(RuleCondition.MatchSegment(_))
    }
  }
  given ruleConditionCodec: Codec[RuleCondition] = Codec.from(ruleConditionDecoder, ruleConditionEncoder)

  given matchRuleCodec: Codec[MatchRule]                 = deriveCodec
  given variantCodec: Codec[Variant]                     = deriveCodec
  given variantsCodec: Codec[Variants]                   = deriveCodec
  given flagRulesCodec: Codec[FlagRules]                 = deriveCodec
  given flagEnabledStatusCodec: Codec[FlagEnabledStatus] = deriveCodec
  given apiKeyDataCodec: Codec[ApiKeyData]               = deriveCodec
  given apiKeyCodec: Codec[ApiKey]                       = deriveCodec
  given segmentRuleCodec: Codec[SegmentRule]             = deriveCodec
  given segmentDataCodec: Codec[SegmentData]             = deriveCodec
  given segmentCodec: Codec[Segment]                     = deriveCodec

  // Organization codecs
  given organizationDataCodec: Codec[OrganizationData] = deriveCodec
  given organizationCodec: Codec[Organization]         = deriveCodec
  given groupSummaryCodec: Codec[GroupSummary]         = deriveCodec
  given orgMemberInfoCodec: Codec[OrgMemberInfo]       = deriveCodec

  // Invitation codecs
  given invitationCodec: Codec[Invitation] = deriveCodec

  // Session token response codec
  given Codec[SessionTokenResponse] = deriveCodec

  given Encoder[AuthMethod] = Encoder.encodeString.contramap(_.toString.toLowerCase)
  given Decoder[AuthMethod] = Decoder.decodeString.emap {
    case "password" => Right(AuthMethod.Password)
    case "oidc"     => Right(AuthMethod.Oidc)
    case other      => Left(s"Unknown auth method: $other")
  }

  given Encoder[Theme] = Encoder.encodeString.contramap(_.toString.toLowerCase)
  given Decoder[Theme] = Decoder.decodeString.emap {
    case "light" => Right(Theme.Light)
    case "dark"  => Right(Theme.Dark)
    case other   => Left(s"Unknown theme: $other")
  }

  // Audit user codec
  given auditUserCodec: Codec[AuditUser] = deriveCodec

  // Flag versioning codecs
  given flagRulesVersionCodec: Codec[FlagRulesVersion]     = deriveCodec
  given deletedFeatureFlagCodec: Codec[DeletedFeatureFlag] = deriveCodec
}
