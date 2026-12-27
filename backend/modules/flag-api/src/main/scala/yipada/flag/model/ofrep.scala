package yipada.flag.model

import cats.syntax.traverse.*
import io.circe.generic.semiauto.{deriveDecoder, deriveEncoder}
import io.circe.{Decoder, Encoder, Json}
import sttp.tapir.Schema

// Provide a Schema for Json (used in properties and metadata)
private given Schema[Json] = Schema.any

// ==================== Request Models ====================

/** OFREP evaluation context - the user/request context for flag evaluation */
case class EvaluationContext(
    targetingKey: String,
    properties: Option[Map[String, Json]] = None,
)

object EvaluationContext {
  given decoder: Decoder[EvaluationContext] = Decoder.instance { c =>
    for {
      targetingKey <- c.get[Option[String]]("targetingKey").map(_.getOrElse(""))
      // All other fields become properties
      allFields      = c.keys.map(_.toSet).getOrElse(Set.empty)
      propertyFields = allFields - "targetingKey"
      properties <-
        if propertyFields.isEmpty then Right(None)
        else
          propertyFields.toList
            .traverse(key => c.get[Json](key).map(key -> _))
            .map(pairs => Some(pairs.toMap))
    } yield EvaluationContext(targetingKey, properties)
  }

  given encoder: Encoder[EvaluationContext] = Encoder.instance { ctx =>
    val base = Json.obj("targetingKey" -> Json.fromString(ctx.targetingKey))
    ctx.properties match {
      case Some(props) => base.deepMerge(Json.fromFields(props))
      case None        => base
    }
  }

  given schema: Schema[EvaluationContext] = Schema.derived
}

/** OFREP evaluation request wrapper - wraps context per OFREP spec */
case class EvaluationRequest(context: EvaluationContext)

object EvaluationRequest {
  given encoder: Encoder[EvaluationRequest] = deriveEncoder
  given decoder: Decoder[EvaluationRequest] = Decoder.instance { c =>
    c.get[EvaluationContext]("context").map(EvaluationRequest(_))
  }
  given schema: Schema[EvaluationRequest] = Schema.derived
}

// ==================== Response Models ====================

/** OFREP reason codes */
object Reason {
  val Static         = "STATIC"
  val TargetingMatch = "TARGETING_MATCH"
  val Split          = "SPLIT"
  val Disabled       = "DISABLED"
  val Default        = "DEFAULT"
  val Unknown        = "UNKNOWN"
}

/** OFREP error codes */
object ErrorCode {
  val FlagNotFound        = "FLAG_NOT_FOUND"
  val ParseError          = "PARSE_ERROR"
  val TargetingKeyMissing = "TARGETING_KEY_MISSING"
  val InvalidContext      = "INVALID_CONTEXT"
  val General             = "GENERAL"
}

/**
 * Successful flag evaluation result
 * Per OFREP spec, value can be omitted for disabled flags (codeDefaultFlag)
 * which signals the client SDK to use the code default value
 */
case class EvaluationSuccess(
    key: String,
    value: Option[Json],
    reason: String,
    variant: Option[String] = None,
    metadata: Option[Map[String, Json]] = None,
)

object EvaluationSuccess {
  // Custom encoder that omits value field when None (codeDefaultFlag behavior)
  given encoder: Encoder[EvaluationSuccess] = Encoder.instance { s =>
    val base = Json.obj(
      "key"    -> Json.fromString(s.key),
      "reason" -> Json.fromString(s.reason),
    )
    val withValue   = s.value.fold(base)(v => base.deepMerge(Json.obj("value" -> v)))
    val withVariant =
      s.variant.fold(withValue)(v => withValue.deepMerge(Json.obj("variant" -> Json.fromString(v))))
    s.metadata.fold(withVariant)(m => withVariant.deepMerge(Json.obj("metadata" -> Json.fromFields(m))))
  }

  given decoder: Decoder[EvaluationSuccess] = Decoder.instance { c =>
    for {
      key      <- c.get[String]("key")
      value    <- c.get[Option[Json]]("value")
      reason   <- c.get[String]("reason")
      variant  <- c.get[Option[String]]("variant")
      metadata <- c.get[Option[Map[String, Json]]]("metadata")
    } yield EvaluationSuccess(key, value, reason, variant, metadata)
  }

  given schema: Schema[EvaluationSuccess] = Schema.derived
}

/** Failed flag evaluation result (used in bulk responses) */
case class EvaluationFailure(
    key: String,
    errorCode: String,
    errorDetails: Option[String] = None,
)

object EvaluationFailure {
  given encoder: Encoder[EvaluationFailure] = deriveEncoder
  given decoder: Decoder[EvaluationFailure] = deriveDecoder
  given schema: Schema[EvaluationFailure]   = Schema.derived
}

/** Union type for bulk evaluation results */
sealed trait EvaluationResult

object EvaluationResult {
  case class Success(result: EvaluationSuccess) extends EvaluationResult
  case class Failure(result: EvaluationFailure) extends EvaluationResult

  given encoder: Encoder[EvaluationResult] = Encoder.instance {
    case Success(r) => EvaluationSuccess.encoder(r)
    case Failure(r) => EvaluationFailure.encoder(r)
  }

  given decoder: Decoder[EvaluationResult] = Decoder.instance { c =>
    // If it has errorCode, it's a failure; otherwise success
    c.get[String]("errorCode") match {
      case Right(_) => EvaluationFailure.decoder(c).map(Failure(_))
      case Left(_)  => EvaluationSuccess.decoder(c).map(Success(_))
    }
  }

  given schema: Schema[EvaluationResult] = Schema.derived
}

/** Successful bulk evaluation response */
case class BulkEvaluationSuccess(
    flags: Seq[EvaluationResult],
    metadata: Option[Map[String, Json]] = None,
)

object BulkEvaluationSuccess {
  given encoder: Encoder[BulkEvaluationSuccess] = deriveEncoder
  given decoder: Decoder[BulkEvaluationSuccess] = deriveDecoder
  given schema: Schema[BulkEvaluationSuccess]   = Schema.derived
}

/** Request-level failure for bulk evaluation */
case class BulkEvaluationFailure(
    errorCode: String,
    errorDetails: Option[String] = None,
)

object BulkEvaluationFailure {
  given encoder: Encoder[BulkEvaluationFailure] = deriveEncoder
  given decoder: Decoder[BulkEvaluationFailure] = deriveDecoder
  given schema: Schema[BulkEvaluationFailure]   = Schema.derived
}

// ==================== Error Types ====================

/** OFREP API errors */
sealed trait OFREPError

object OFREPError {
  case object Unauthorized                                         extends OFREPError
  case object Forbidden                                            extends OFREPError
  case class NotFound(failure: EvaluationFailure)                  extends OFREPError
  case class BadRequest(failure: EvaluationFailure)                extends OFREPError
  case class BulkBadRequest(failure: BulkEvaluationFailure)        extends OFREPError
  case class InternalError(failure: Option[BulkEvaluationFailure]) extends OFREPError
}
