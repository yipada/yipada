package yipada.admin.http.endpoints

import io.circe.Codec as CirceCodec
import io.circe.generic.semiauto.*
import sttp.model.StatusCode
import sttp.tapir.*
import sttp.tapir.generic.auto.*
import sttp.tapir.json.circe.*
import yipada.admin.http.endpoints.BaseEndpoints.*

/** Public info about an email confirmation token */
case class EmailConfirmationInfoResponse(
    email: String,
    expired: Boolean,
    confirmed: Boolean,
)

object EmailConfirmationInfoResponse {
  given CirceCodec[EmailConfirmationInfoResponse] = deriveCodec
}

/** Response after confirming email */
case class ConfirmEmailResponse(
    success: Boolean,
    message: String,
)

object ConfirmEmailResponse {
  given CirceCodec[ConfirmEmailResponse] = deriveCodec
}

/** Response for email verification status */
case class EmailVerificationStatusResponse(
    verified: Boolean
)

object EmailVerificationStatusResponse {
  given CirceCodec[EmailVerificationStatusResponse] = deriveCodec
}

/** Email confirmation endpoint definitions */
object EmailConfirmationEndpoints {

  // ============================================================================
  // AUTHENTICATED ENDPOINTS
  // ============================================================================

  private val authBase = secureEndpoint.in("api" / "v1" / "email-confirmation").tag("Email Confirmation")

  /**
   * Request email confirmation (send confirmation email to current user). Never returns the link: receiving it by email
   * is what proves that the address belongs to the user.
   */
  val requestConfirmation: Endpoint[String, Unit, ErrorResponse, Unit, Any] =
    authBase.post
      .out(statusCode(StatusCode.NoContent))
      .summary("Request email confirmation")
      .description("Send a confirmation email to the currently authenticated user's email address")

  /** Get current user's email verification status */
  val getVerificationStatus: Endpoint[String, Unit, ErrorResponse, EmailVerificationStatusResponse, Any] =
    authBase.get
      .out(jsonBody[EmailVerificationStatusResponse])
      .summary("Get email verification status")
      .description("Check if the currently authenticated user's email is verified")

  // ============================================================================
  // PUBLIC ENDPOINTS (No auth required)
  // ============================================================================

  private val publicBase =
    endpoint.in("api" / "v1" / "email-confirmation").tag("Email Confirmation").errorOut(errorOutput)

  /** Get email confirmation token info */
  val getConfirmationInfo: Endpoint[Unit, String, ErrorResponse, EmailConfirmationInfoResponse, Any] =
    publicBase.get
      .in(path[String]("token"))
      .out(jsonBody[EmailConfirmationInfoResponse])
      .summary("Get email confirmation info")
      .description("Get information about an email confirmation token (email, expiry status)")

  /** Confirm email using token */
  val confirmEmail: Endpoint[Unit, String, ErrorResponse, ConfirmEmailResponse, Any] =
    publicBase.post
      .in(path[String]("token"))
      .out(jsonBody[ConfirmEmailResponse])
      .summary("Confirm email")
      .description("Confirm email address using a valid confirmation token")

  val all = List(requestConfirmation, getVerificationStatus, getConfirmationInfo, confirmEmail)
}
