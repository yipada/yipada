package yipada.flag.http.endpoints

import sttp.model.StatusCode
import sttp.tapir.*
import sttp.tapir.json.circe.*
import yipada.flag.model.*

/** SDK telemetry headers sent with requests */
case class TelemetryHeaders(
    sdk: Option[String],     // X-Yipada-SDK: java/0.1.0
    runtime: Option[String], // X-Yipada-Runtime: java/17.0.2
    os: Option[String],      // X-Yipada-OS: darwin/arm64
    features: Option[String], // X-Yipada-Features: sse=true
)

val telemetryHeaders: EndpointInput[TelemetryHeaders] =
  header[Option[String]]("X-Yipada-SDK")
    .and(header[Option[String]]("X-Yipada-Runtime"))
    .and(header[Option[String]]("X-Yipada-OS"))
    .and(header[Option[String]]("X-Yipada-Features"))
    .mapTo[TelemetryHeaders]

/** OFREP (OpenFeature Remote Evaluation Protocol) endpoint definitions */
object OFREPEndpoints {

  import OFREPError.*

  // ==================== Error Outputs ====================

  private val singleFlagErrorOutput: EndpointOutput[OFREPError] =
    oneOf[OFREPError](
      oneOfVariant(StatusCode.Unauthorized, emptyOutputAs(Unauthorized)),
      oneOfVariant(StatusCode.Forbidden, emptyOutputAs(Forbidden)),
      oneOfVariant(
        StatusCode.NotFound,
        jsonBody[EvaluationFailure]
          .mapTo[NotFound]
          .description("Flag not found"),
      ),
      oneOfVariant(
        StatusCode.BadRequest,
        jsonBody[EvaluationFailure]
          .mapTo[BadRequest]
          .description("Invalid request"),
      ),
      oneOfDefaultVariant(
        jsonBody[BulkEvaluationFailure]
          .map[OFREPError](f => InternalError(Some(f))) {
            case InternalError(Some(f)) => f
            case _                      => BulkEvaluationFailure(ErrorCode.General, Some("Internal error"))
          }
      ),
    )

  private val bulkFlagErrorOutput: EndpointOutput[OFREPError] =
    oneOf[OFREPError](
      oneOfVariant(StatusCode.Unauthorized, emptyOutputAs(Unauthorized)),
      oneOfVariant(StatusCode.Forbidden, emptyOutputAs(Forbidden)),
      oneOfVariant(
        StatusCode.BadRequest,
        jsonBody[BulkEvaluationFailure]
          .mapTo[BulkBadRequest]
          .description("Invalid request"),
      ),
      oneOfDefaultVariant(
        jsonBody[BulkEvaluationFailure]
          .map[OFREPError](f => InternalError(Some(f))) {
            case InternalError(Some(f)) => f
            case _                      => BulkEvaluationFailure(ErrorCode.General, Some("Internal error"))
          }
      ),
    )

  // ==================== Endpoints ====================

  /** Evaluate a single feature flag */
  val evaluateFlag
      : Endpoint[Unit, (String, String, TelemetryHeaders, EvaluationRequest), OFREPError, EvaluationSuccess, Any] =
    endpoint.post
      .tag("OFREP")
      .in("ofrep" / "v1" / "evaluate" / "flags" / path[String]("key").description("Flag key to evaluate"))
      .in(header[String]("X-API-Key").description("API key for authentication"))
      .in(telemetryHeaders)
      .in(jsonBody[EvaluationRequest].description("Evaluation request with context"))
      .out(jsonBody[EvaluationSuccess].description("Successful flag evaluation"))
      .errorOut(singleFlagErrorOutput)
      .summary("Evaluate single flag")
      .description("Evaluate a single feature flag for the given context")

  // ==================== Bulk Evaluation Response ====================

  /** Response for bulk evaluation - either 200 with results or 304 not modified */
  sealed trait BulkEvaluationResponse
  object BulkEvaluationResponse {
    case class Success(etag: String, result: BulkEvaluationSuccess) extends BulkEvaluationResponse
    case object NotModified                                         extends BulkEvaluationResponse
  }

  private val bulkSuccessOutput: EndpointOutput[BulkEvaluationResponse] =
    oneOf[BulkEvaluationResponse](
      oneOfVariantSingletonMatcher(
        StatusCode.NotModified,
        emptyOutputAs(BulkEvaluationResponse.NotModified: Unit),
      )(BulkEvaluationResponse.NotModified),
      oneOfVariantValueMatcher(
        StatusCode.Ok,
        header[String]("ETag")
          .and(jsonBody[BulkEvaluationSuccess])
          .mapTo[BulkEvaluationResponse.Success],
      ) { case _: BulkEvaluationResponse.Success => true },
    )

  /** Evaluate all feature flags (with ETag support) */
  val evaluateFlags: Endpoint[
    Unit,
    (String, Option[String], TelemetryHeaders, EvaluationRequest),
    OFREPError,
    BulkEvaluationResponse,
    Any,
  ] =
    endpoint.post
      .tag("OFREP")
      .in("ofrep" / "v1" / "evaluate" / "flags")
      .in(header[String]("X-API-Key").description("API key for authentication"))
      .in(
        header[Option[String]]("If-None-Match")
          .description(
            "ETag from a previous response. If the flag configuration hasn't changed, the server returns 304 Not Modified."
          )
      )
      .in(telemetryHeaders)
      .in(jsonBody[EvaluationRequest].description("Evaluation request with context"))
      .out(bulkSuccessOutput)
      .errorOut(bulkFlagErrorOutput)
      .summary("Evaluate all flags")
      .description(
        """Evaluate all feature flags for the given context.
          |
          |## ETag Caching
          |
          |This endpoint supports ETag-based caching to reduce bandwidth and improve performance for polling clients.
          |
          |### How it works
          |
          |1. **First request**: Call without `If-None-Match` header. Response includes an `ETag` header.
          |2. **Subsequent requests**: Include the `If-None-Match` header with the previous `ETag` value.
          |3. **If flags unchanged**: Server returns `304 Not Modified` with no body.
          |4. **If flags changed**: Server returns `200 OK` with new flag values and a new `ETag`.
          |
          |### Example flow
          |
          |```
          |# First request
          |POST /ofrep/v1/evaluate/flags
          |X-API-Key: your-api-key
          |
          |Response: 200 OK
          |ETag: "abc123"
          |{ "flags": [...] }
          |
          |# Subsequent request with ETag
          |POST /ofrep/v1/evaluate/flags
          |X-API-Key: your-api-key
          |If-None-Match: "abc123"
          |
          |Response: 304 Not Modified (no body)
          |```
          |
          |### When to use
          |
          |Use ETag caching when polling for flag updates. For real-time updates, consider using the SSE endpoint at `/api/v1/flags/events` instead.
          |""".stripMargin
      )

  val all: List[AnyEndpoint] = List(evaluateFlag, evaluateFlags)
}
