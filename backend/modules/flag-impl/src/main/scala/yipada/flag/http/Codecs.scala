package yipada.flag.http

import io.circe.generic.semiauto.deriveCodec
import io.circe.{Codec, Decoder, Encoder}
import yipada.core.model.{FlagValueType, MatchCondition, MatchType, SegmentRule, Variant, Variants}
import yipada.flag.model.*

import scala.util.Try

object Codecs {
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
  given matchConditionCodec: Codec[MatchCondition] = deriveCodec

  // FlagRuleCondition ADT codec
  given flagRuleConditionEncoder: Encoder[FlagRuleCondition] = Encoder.instance {
    case FlagRuleCondition.Conditions(conditions) =>
      io.circe.Json.obj(
        "Conditions" -> io.circe.Json.obj("conditions" -> Encoder.encodeSeq[MatchCondition].apply(conditions))
      )
    case FlagRuleCondition.Segment(segmentId) =>
      io.circe.Json.obj("Segment" -> io.circe.Json.obj("segmentId" -> Encoder.encodeInt(segmentId)))
  }
  given flagRuleConditionDecoder: Decoder[FlagRuleCondition] = Decoder.instance { cursor =>
    cursor.downField("Conditions").downField("conditions").as[Seq[MatchCondition]] match {
      case Right(conditions) => Right(FlagRuleCondition.Conditions(conditions))
      case Left(_)           =>
        cursor.downField("Segment").downField("segmentId").as[Int].map(FlagRuleCondition.Segment(_))
    }
  }
  given flagRuleConditionCodec: Codec[FlagRuleCondition] =
    Codec.from(flagRuleConditionDecoder, flagRuleConditionEncoder)

  given flagRuleCodec: Codec[FlagRule]       = deriveCodec
  given variantCodec: Codec[Variant]         = deriveCodec
  given variantsCodec: Codec[Variants]       = deriveCodec
  given flagCodec: Codec[Flag]               = deriveCodec
  given segmentRuleCodec: Codec[SegmentRule] = deriveCodec
  given segmentCodec: Codec[Segment]         = deriveCodec
  given environmentCodec: Codec[Environment] = deriveCodec
}
