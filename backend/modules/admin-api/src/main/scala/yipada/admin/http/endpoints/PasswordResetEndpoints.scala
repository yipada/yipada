package yipada.admin.http.endpoints

import io.circe.Codec as CirceCodec
import io.circe.generic.semiauto.*
import sttp.model.StatusCode
import sttp.tapir.*
import sttp.tapir.generic.auto.*
import sttp.tapir.json.circe.*
import yipada.admin.http.Codecs.given
import yipada.admin.http.endpoints.BaseEndpoints.*
import yipada.admin.http.endpoints.TapirSchemas.given
import yipada.core.model.Email

/** Request to initiate a password reset (self-service) */
case class RequestPasswordResetRequest(
    email: Email
)

object RequestPasswordResetRequest {
  given CirceCodec[RequestPasswordResetRequest] = deriveCodec
}

/** Public info about a password reset token */
case class PasswordResetInfoResponse(
    email: String,
    expired: Boolean,
    used: Boolean,
)

object PasswordResetInfoResponse {
  given CirceCodec[PasswordResetInfoResponse] = deriveCodec
}

/** Request to set a new password */
case class SetPasswordRequest(
    newPassword: String
)

object SetPasswordRequest {
  given CirceCodec[SetPasswordRequest] = deriveCodec
}

/** Response after setting a new password */
case class SetPasswordResponse(
    success: Boolean,
    message: String,
)

object SetPasswordResponse {
  given CirceCodec[SetPasswordResponse] = deriveCodec
}

/** Password reset endpoint definitions */
object PasswordResetEndpoints {

  // ============================================================================
  // PUBLIC ENDPOINTS (No auth required)
  // ============================================================================

  private val publicBase =
    endpoint.in("api" / "v1" / "password-reset").tag("Password Reset").errorOut(errorOutput)

  /** Request a password reset email (self-service) */
  val requestPasswordReset: Endpoint[Unit, RequestPasswordResetRequest, ErrorResponse, Unit, Any] =
    publicBase.post
      .in("request")
      .in(jsonBody[RequestPasswordResetRequest])
      .out(statusCode(StatusCode.Ok))
      .summary("Request password reset")
      .description("Request a password reset email. Always returns success to prevent email enumeration.")

  /** Get password reset token info */
  val getPasswordResetInfo: Endpoint[Unit, String, ErrorResponse, PasswordResetInfoResponse, Any] =
    publicBase.get
      .in(path[String]("token"))
      .out(jsonBody[PasswordResetInfoResponse])
      .summary("Get password reset info")
      .description("Get information about a password reset token (email, expiry status)")

  /** Set new password using reset token */
  val setPassword: Endpoint[Unit, (String, SetPasswordRequest), ErrorResponse, SetPasswordResponse, Any] =
    publicBase.post
      .in(path[String]("token"))
      .in(jsonBody[SetPasswordRequest])
      .out(jsonBody[SetPasswordResponse])
      .summary("Set new password")
      .description("Set a new password using a valid reset token")

  val all = List(requestPasswordReset, getPasswordResetInfo, setPassword)
}
