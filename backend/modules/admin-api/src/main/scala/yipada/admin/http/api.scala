package yipada.admin.http

import io.circe.generic.semiauto.{deriveDecoder, deriveEncoder}
import io.circe.{Decoder, Encoder}
import io.github.iltotore.iron.circe.given
import yipada.core.model.ApiKeyId

import java.time.Instant

/** Request to rotate an API key with configurable leeway period */
case class RotateApiKeyRequest(
    leewayHours: Option[Int] // Default: 24 hours
)

object RotateApiKeyRequest {
  given decoder: Decoder[RotateApiKeyRequest] = deriveDecoder
  given encoder: Encoder[RotateApiKeyRequest] = deriveEncoder
}

/** Response after rotating an API key - includes the new token (shown once) */
case class RotateApiKeyResponse(
    newToken: String,
    tokenPrefix: String,
    oldKeyValidUntil: Instant,
)

object RotateApiKeyResponse {
  given encoder: Encoder[RotateApiKeyResponse] = deriveEncoder
  given decoder: Decoder[RotateApiKeyResponse] = deriveDecoder
}

/** Response after aborting a rotation */
case class AbortRotationResponse(
    success: Boolean,
    warning: Option[String], // Warning if new key was already used
)

object AbortRotationResponse {
  given encoder: Encoder[AbortRotationResponse] = deriveEncoder
  given decoder: Decoder[AbortRotationResponse] = deriveDecoder
}

/** Response after completing a rotation (revoking old key immediately) */
case class CompleteRotationResponse(
    success: Boolean
)

object CompleteRotationResponse {
  given encoder: Encoder[CompleteRotationResponse] = deriveEncoder
  given decoder: Decoder[CompleteRotationResponse] = deriveDecoder
}

/** API key status - returned when getting API key info for an environment */
case class ApiKeyStatusResponse(
    token: String,
    tokenPrefix: String,
    lastUsedAt: Option[Instant],
    rotation: Option[RotationStatus],
)

/** Status of an in-progress rotation */
case class RotationStatus(
    oldKeyValidUntil: Instant,
    newKeyUsed: Boolean, // Whether the new key has been used yet
)

object RotationStatus {
  given encoder: Encoder[RotationStatus] = deriveEncoder
  given decoder: Decoder[RotationStatus] = deriveDecoder
}

object ApiKeyStatusResponse {
  given encoder: Encoder[ApiKeyStatusResponse] = deriveEncoder
  given decoder: Decoder[ApiKeyStatusResponse] = deriveDecoder
}

/** @deprecated Use ApiKeyStatusResponse instead - kept for backwards compatibility */
case class ApiKeyInfo(
    id: ApiKeyId,
    token: String,
    tokenPrefix: String,
    lastUsedAt: Option[Instant],
)

object ApiKeyInfo {
  given encoder: Encoder[ApiKeyInfo] = deriveEncoder
  given decoder: Decoder[ApiKeyInfo] = deriveDecoder
}

/** Response returned after successful authentication. */
case class SessionTokenResponse(
    accessToken: String,
    expiresIn: Long,
    tokenType: String = "Bearer",
)

/** A context key suggestion for targeting rules (from observed evaluation contexts) */
case class ContextKeySuggestion(
    key: String,
    lastSeenAt: Instant,
)

object ContextKeySuggestion {
  given encoder: Encoder[ContextKeySuggestion] = deriveEncoder
  given decoder: Decoder[ContextKeySuggestion] = deriveDecoder
}
