package yipada.admin.http.endpoints

import io.circe.*
import io.circe.generic.semiauto.*
import sttp.tapir.*
import sttp.tapir.generic.auto.*
import sttp.tapir.json.circe.*
import yipada.admin.http.endpoints.BaseEndpoints.*

/** Request to initiate device authorization flow. */
case class DeviceAuthRequest(
    clientId: Option[String] // Reserved for future use
)

object DeviceAuthRequest {
  given Encoder[DeviceAuthRequest] = deriveEncoder
  given Decoder[DeviceAuthRequest] = deriveDecoder
}

/** Response with device and user codes. */
case class DeviceAuthResponse(
    deviceCode: String,
    userCode: String,
    verificationUri: String,
    verificationUriComplete: String,
    expiresIn: Int,
    interval: Int,
)

object DeviceAuthResponse {
  given Encoder[DeviceAuthResponse] = deriveEncoder
  given Decoder[DeviceAuthResponse] = deriveDecoder
}

/** Request to poll for token. */
case class DeviceTokenRequest(
    deviceCode: String
)

object DeviceTokenRequest {
  given Encoder[DeviceTokenRequest] = deriveEncoder
  given Decoder[DeviceTokenRequest] = deriveDecoder
}

/** Successful token response. */
case class DeviceTokenSuccess(
    accessToken: String,
    tokenType: String,
    expiresIn: Int,
    refreshToken: Option[String],
)

object DeviceTokenSuccess {
  given Encoder[DeviceTokenSuccess] = Encoder.instance { s =>
    Json.obj(
      "access_token"  -> Json.fromString(s.accessToken),
      "token_type"    -> Json.fromString(s.tokenType),
      "expires_in"    -> Json.fromInt(s.expiresIn),
      "refresh_token" -> s.refreshToken.fold(Json.Null)(Json.fromString),
    )
  }
  given Decoder[DeviceTokenSuccess] = Decoder.instance { c =>
    for {
      accessToken  <- c.downField("access_token").as[String]
      tokenType    <- c.downField("token_type").as[String]
      expiresIn    <- c.downField("expires_in").as[Int]
      refreshToken <- c.downField("refresh_token").as[Option[String]]
    } yield DeviceTokenSuccess(accessToken, tokenType, expiresIn, refreshToken)
  }
}

/** Error response for device token polling. */
case class DeviceTokenError(
    error: String,
    errorDescription: Option[String],
)

object DeviceTokenError {
  given Encoder[DeviceTokenError] = Encoder.instance { e =>
    Json.obj(
      "error"             -> Json.fromString(e.error),
      "error_description" -> e.errorDescription.fold(Json.Null)(Json.fromString),
    )
  }
  given Decoder[DeviceTokenError] = Decoder.instance { c =>
    for {
      error       <- c.downField("error").as[String]
      description <- c.downField("error_description").as[Option[String]]
    } yield DeviceTokenError(error, description)
  }

  val AuthorizationPending: DeviceTokenError =
    DeviceTokenError("authorization_pending", Some("The user has not yet authorized this device"))
  val SlowDown: DeviceTokenError =
    DeviceTokenError("slow_down", Some("Polling too frequently"))
  val ExpiredToken: DeviceTokenError =
    DeviceTokenError("expired_token", Some("The device code has expired"))
  val AccessDenied: DeviceTokenError =
    DeviceTokenError("access_denied", Some("The user denied the authorization request"))
}

/** Request to authorize a device (from web UI). */
case class DeviceAuthorizeRequest(
    userCode: String
)

object DeviceAuthorizeRequest {
  given Encoder[DeviceAuthorizeRequest] = deriveEncoder
  given Decoder[DeviceAuthorizeRequest] = deriveDecoder
}

/** Response after authorizing a device. */
case class DeviceAuthorizeResponse(
    success: Boolean,
    message: String,
)

object DeviceAuthorizeResponse {
  given Encoder[DeviceAuthorizeResponse] = deriveEncoder
  given Decoder[DeviceAuthorizeResponse] = deriveDecoder
}

/** Device authorization endpoint definitions. */
object DeviceAuthEndpoints {
  private val authBase = endpoint.in("api" / "v1" / "auth").tag("Device Authorization")

  /** Request a device code. No authentication required. */
  val deviceAuth: Endpoint[Unit, DeviceAuthRequest, ErrorResponse, DeviceAuthResponse, Any] =
    authBase.post
      .in("device")
      .in(jsonBody[DeviceAuthRequest])
      .out(jsonBody[DeviceAuthResponse])
      .errorOut(errorOutput)
      .summary("Request device code")
      .description(
        "Request a device authorization code pair. Returns a device_code for polling and a user_code for the user to enter in the web UI."
      )

  /** Poll for token. Returns success or error (authorization_pending, slow_down, expired_token). */
  val deviceToken: Endpoint[Unit, DeviceTokenRequest, DeviceTokenError, DeviceTokenSuccess, Any] =
    authBase.post
      .in("device" / "token")
      .in(jsonBody[DeviceTokenRequest])
      .out(jsonBody[DeviceTokenSuccess])
      .errorOut(
        oneOf[DeviceTokenError](
          oneOfVariant(sttp.model.StatusCode.BadRequest, jsonBody[DeviceTokenError])
        )
      )
      .summary("Poll for device token")
      .description(
        "Poll to check if the user has authorized the device. Returns tokens on success, or an error code indicating the current status."
      )

  /** Authorize a device (authenticated endpoint for web UI). */
  val deviceAuthorize: Endpoint[String, DeviceAuthorizeRequest, ErrorResponse, DeviceAuthorizeResponse, Any] =
    authBase.post
      .in("device" / "authorize")
      .securityIn(auth.bearer[String]())
      .in(jsonBody[DeviceAuthorizeRequest])
      .out(jsonBody[DeviceAuthorizeResponse])
      .errorOut(errorOutput)
      .summary("Authorize device")
      .description(
        "Authorize a device by entering the user code displayed on the CLI. Requires authentication."
      )

  /** Verify a user code exists (for web UI pre-validation). */
  val deviceVerify: Endpoint[Unit, String, ErrorResponse, DeviceAuthorizeResponse, Any] =
    authBase.get
      .in("device" / "verify")
      .in(query[String]("user_code"))
      .out(jsonBody[DeviceAuthorizeResponse])
      .errorOut(errorOutput)
      .summary("Verify user code")
      .description(
        "Check if a user code is valid and pending authorization. Used by the web UI to validate before showing the authorization form."
      )

  val all = List(
    deviceAuth,
    deviceToken,
    deviceAuthorize,
    deviceVerify,
  )
}
