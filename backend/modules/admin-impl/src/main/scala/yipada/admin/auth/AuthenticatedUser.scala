package yipada.admin.auth

import io.circe.*
import io.circe.generic.semiauto.*
import yipada.admin.http.Codecs.given
import yipada.admin.model.AuthMethod
import yipada.core.model.UserId

/**
 * Unified authenticated user model for both password and OIDC authentication.
 *
 * This model represents the identity of an authenticated user, independent of how they authenticated. Permissions are
 * not stored here - they are fetched from the database via PermissionService.
 */
case class AuthenticatedUser(
    id: UserId,
    externalId: Option[String],
    email: String,
    firstName: String,
    lastName: String,
    authMethod: AuthMethod,
)

object AuthenticatedUser {
  given Encoder[AuthenticatedUser] = deriveEncoder
  given Decoder[AuthenticatedUser] = deriveDecoder
}
