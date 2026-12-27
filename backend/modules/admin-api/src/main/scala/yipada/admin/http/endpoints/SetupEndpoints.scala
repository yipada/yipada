package yipada.admin.http.endpoints

import io.circe.*
import io.circe.generic.semiauto.*
import sttp.tapir.*
import sttp.tapir.generic.auto.*
import sttp.tapir.json.circe.*
import yipada.admin.http.Codecs.given
import yipada.admin.http.endpoints.BaseEndpoints.*
import yipada.admin.http.endpoints.TapirSchemas.given
import yipada.core.model.{Email, UserId}

/** Response for setup status check. */
case class SetupStatusResponse(
    setupRequired: Boolean,
    message: String,
    /** How this instance signs users in: "password" or "oidc". */
    authMode: String,
    /** Whether this instance can send emails. If not, invitation links have to be shared by hand. */
    emailEnabled: Boolean,
)

object SetupStatusResponse {
  given Encoder[SetupStatusResponse] = deriveEncoder
  given Decoder[SetupStatusResponse] = deriveDecoder
}

/** Request body for initial setup. */
case class SetupRequest(
    email: Email,
    password: String,
    firstName: String,
    lastName: String,
)

object SetupRequest {
  given Encoder[SetupRequest] = deriveEncoder
  given Decoder[SetupRequest] = deriveDecoder
}

/** Response for successful setup. */
case class SetupResponse(
    userId: UserId,
    message: String,
)

object SetupResponse {
  given Encoder[SetupResponse] = deriveEncoder
  given Decoder[SetupResponse] = deriveDecoder
}

/** Setup endpoint definitions - only work when no users exist. */
object SetupEndpoints {
  private val setupBase = endpoint.in("api" / "v1" / "setup").tag("Setup")

  val status: Endpoint[Unit, Unit, ErrorResponse, SetupStatusResponse, Any] =
    setupBase.get
      .in("status")
      .out(jsonBody[SetupStatusResponse])
      .errorOut(errorOutput)
      .summary("Check if initial setup is required")
      .description("Returns whether the system needs initial setup (no users exist).")

  val setup: Endpoint[Unit, SetupRequest, ErrorResponse, SetupResponse, Any] =
    setupBase.post
      .in(jsonBody[SetupRequest])
      .out(jsonBody[SetupResponse])
      .errorOut(errorOutput)
      .summary("Create initial admin user")
      .description("Creates the first admin user. Only works when no users exist in the system.")

  val all = List(status, setup)
}
