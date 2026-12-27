package yipada.admin.http.endpoints

import sttp.model.StatusCode
import sttp.tapir.*
import sttp.tapir.generic.auto.*
import sttp.tapir.json.circe.*
import yipada.admin.http.endpoints.TapirSchemas.given
import yipada.core.model.OrgId

/** Base endpoint definitions for the Admin API */
object BaseEndpoints {

  /** Error response model */
  case class ErrorResponse(message: String)

  given errorCodec: io.circe.Codec[ErrorResponse] =
    io.circe.generic.semiauto.deriveCodec

  /** Common error outputs for API endpoints */
  val errorOutput: EndpointOutput[ErrorResponse] =
    oneOf[ErrorResponse](
      oneOfVariant(StatusCode.BadRequest, jsonBody[ErrorResponse]),
      oneOfVariant(StatusCode.Unauthorized, jsonBody[ErrorResponse]),
      oneOfVariant(StatusCode.Forbidden, jsonBody[ErrorResponse]),
      oneOfVariant(StatusCode.NotFound, jsonBody[ErrorResponse]),
      oneOfVariant(StatusCode.Conflict, jsonBody[ErrorResponse]),
      oneOfDefaultVariant(jsonBody[ErrorResponse]),
    )

  /** Base endpoint with bearer token authentication */
  val secureEndpoint: Endpoint[String, Unit, ErrorResponse, Unit, Any] =
    endpoint
      .securityIn(auth.bearer[String]())
      .errorOut(errorOutput)

  /** Admin API base path */
  val adminBase: Endpoint[String, Unit, ErrorResponse, Unit, Any] =
    secureEndpoint.in("api" / "v1" / "admin").tag("Admin API")

  /** Organization-scoped base path */
  val orgBase: Endpoint[String, OrgId, ErrorResponse, Unit, Any] =
    secureEndpoint.in("api" / "v1" / "orgs" / path[OrgId]("orgId"))

  /** Organizations base path (for listing/creating orgs) */
  val orgsBase: Endpoint[String, Unit, ErrorResponse, Unit, Any] =
    secureEndpoint.in("api" / "v1" / "orgs").tag("Organizations")
}
