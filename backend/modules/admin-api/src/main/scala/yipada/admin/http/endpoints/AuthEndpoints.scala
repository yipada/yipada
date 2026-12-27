package yipada.admin.http.endpoints

import io.circe.*
import io.circe.generic.semiauto.*
import sttp.model.headers.CookieValueWithMeta
import sttp.tapir.*
import sttp.tapir.generic.auto.*
import sttp.tapir.json.circe.*
import yipada.admin.http.Codecs.given
import yipada.admin.http.SessionTokenResponse
import yipada.admin.http.endpoints.BaseEndpoints.*
import yipada.admin.http.endpoints.TapirSchemas.given
import yipada.core.model.{Email, EnvId, OrgId, ProjectId, UserId}

/** Request body for login endpoint. */
case class LoginRequest(
    email: Email,
    password: String,
)

object LoginRequest {
  given Encoder[LoginRequest] = deriveEncoder
  given Decoder[LoginRequest] = deriveDecoder
}

/** Response for user info endpoint. */
case class UserInfoResponse(
    id: UserId,
    email: String,
    firstName: String,
    lastName: String,
    authMethod: String,
    emailVerified: Boolean,
    isSystemAdmin: Boolean,
)

object UserInfoResponse {
  given Encoder[UserInfoResponse] = deriveEncoder
  given Decoder[UserInfoResponse] = deriveDecoder
}

/** Request body for updating user profile. */
case class UpdateProfileRequest(
    firstName: String,
    lastName: String,
)

object UpdateProfileRequest {
  given Encoder[UpdateProfileRequest] = deriveEncoder
  given Decoder[UpdateProfileRequest] = deriveDecoder
}

/** Response for user preferences endpoint. */
case class UserPreferencesResponse(
    theme: String
)

object UserPreferencesResponse {
  given Encoder[UserPreferencesResponse] = deriveEncoder
  given Decoder[UserPreferencesResponse] = deriveDecoder
}

/** Request body for updating user preferences. */
case class UpdatePreferencesRequest(
    theme: String
)

object UpdatePreferencesRequest {
  given Encoder[UpdatePreferencesRequest] = deriveEncoder
  given Decoder[UpdatePreferencesRequest] = deriveDecoder
}

/** Single permission entry for the user. */
case class UserPermission(
    action: String,
    scope: String, // "organization", "project", or "environment"
    projectId: Option[ProjectId],
    environmentId: Option[EnvId],
)

object UserPermission {
  given Encoder[UserPermission] = deriveEncoder
  given Decoder[UserPermission] = deriveDecoder
}

/** Response for user permissions endpoint. */
case class UserPermissionsResponse(
    organizationId: OrgId,
    permissions: List[UserPermission],
)

object UserPermissionsResponse {
  given Encoder[UserPermissionsResponse] = deriveEncoder
  given Decoder[UserPermissionsResponse] = deriveDecoder
}

/** Summary of an organization for deletion preview. */
case class OrgSummary(id: OrgId, name: String)

object OrgSummary {
  given Encoder[OrgSummary] = deriveEncoder
  given Decoder[OrgSummary] = deriveDecoder
}

/** Response for deletion preview endpoint. */
case class DeletionPreviewResponse(
    organizationsToDelete: List[OrgSummary],
    organizationsRequiringNewAdmin: List[OrgSummary],
    groupMemberships: Int,
    canDelete: Boolean,
)

object DeletionPreviewResponse {
  given Encoder[DeletionPreviewResponse] = deriveEncoder
  given Decoder[DeletionPreviewResponse] = deriveDecoder
}

/** Request body for deleting the current user's account. */
case class DeleteAccountRequest(
    password: Option[String],
    email: Option[String],
)

object DeleteAccountRequest {
  given Encoder[DeleteAccountRequest] = deriveEncoder
  given Decoder[DeleteAccountRequest] = deriveDecoder
}

/**
 * Request body for setting or changing the current user's password.
 *
 * `currentPassword` is absent when an OAuth-only account adds a password for the first
 * time, and required when a password account changes its existing password.
 */
case class ChangePasswordRequest(
    currentPassword: Option[String],
    newPassword: String,
)

object ChangePasswordRequest {
  given Encoder[ChangePasswordRequest] = deriveEncoder
  given Decoder[ChangePasswordRequest] = deriveDecoder
}

/** Authentication endpoint definitions. */
object AuthEndpoints {
  private val authBase = endpoint.in("api" / "v1" / "auth").tag("Authentication")

  /** Login returns access token in body + refresh token as httpOnly cookie. */
  val login: Endpoint[Unit, LoginRequest, ErrorResponse, (SessionTokenResponse, CookieValueWithMeta), Any] =
    authBase.post
      .in("login")
      .in(jsonBody[LoginRequest])
      .out(jsonBody[SessionTokenResponse])
      .out(setCookie("refresh_token"))
      .errorOut(errorOutput)
      .summary("Login with email and password")
      .description(
        "Authenticate with email and password. Returns access token in body and refresh token as httpOnly cookie."
      )

  /** Refresh reads refresh token from cookie, returns new access token + rotated refresh cookie. */
  val refresh: Endpoint[Unit, Option[String], ErrorResponse, (SessionTokenResponse, CookieValueWithMeta), Any] =
    authBase.post
      .in("refresh")
      .in(cookie[Option[String]]("refresh_token"))
      .out(jsonBody[SessionTokenResponse])
      .out(setCookie("refresh_token"))
      .errorOut(errorOutput)
      .summary("Refresh access token")
      .description("Get a new access token using the refresh token cookie. Returns rotated refresh cookie.")

  /** Logout revokes refresh token and clears the cookie. */
  val logout: Endpoint[String, Unit, ErrorResponse, CookieValueWithMeta, Any] =
    authBase.post
      .in("logout")
      .securityIn(auth.bearer[String]())
      .out(setCookie("refresh_token"))
      .errorOut(errorOutput)
      .summary("Logout")
      .description("Revoke refresh token and clear the cookie.")

  val me: Endpoint[String, Unit, ErrorResponse, UserInfoResponse, Any] =
    authBase.get
      .in("me")
      .securityIn(auth.bearer[String]())
      .out(jsonBody[UserInfoResponse])
      .errorOut(errorOutput)
      .summary("Get current user info")
      .description("Retrieve information about the currently authenticated user.")

  val updateMe: Endpoint[String, UpdateProfileRequest, ErrorResponse, UserInfoResponse, Any] =
    authBase.put
      .in("me")
      .securityIn(auth.bearer[String]())
      .in(jsonBody[UpdateProfileRequest])
      .out(jsonBody[UserInfoResponse])
      .errorOut(errorOutput)
      .summary("Update current user profile")
      .description("Update the current user's first name and last name.")

  val getPreferences: Endpoint[String, Unit, ErrorResponse, UserPreferencesResponse, Any] =
    authBase.get
      .in("preferences")
      .securityIn(auth.bearer[String]())
      .out(jsonBody[UserPreferencesResponse])
      .errorOut(errorOutput)
      .summary("Get user preferences")
      .description("Retrieve the current user's preferences including theme.")

  val updatePreferences: Endpoint[String, UpdatePreferencesRequest, ErrorResponse, UserPreferencesResponse, Any] =
    authBase.put
      .in("preferences")
      .securityIn(auth.bearer[String]())
      .in(jsonBody[UpdatePreferencesRequest])
      .out(jsonBody[UserPreferencesResponse])
      .errorOut(errorOutput)
      .summary("Update user preferences")
      .description("Update the current user's preferences including theme.")

  /** Get current user's permissions for a specific organization. */
  val permissionsMe: Endpoint[String, OrgId, ErrorResponse, UserPermissionsResponse, Any] =
    endpoint.get
      .in("api" / "v1" / "orgs" / path[OrgId]("orgId") / "permissions" / "me")
      .tag("Permissions")
      .securityIn(auth.bearer[String]())
      .out(jsonBody[UserPermissionsResponse])
      .errorOut(errorOutput)
      .summary("Get current user's permissions")
      .description("Retrieve the current user's permissions for a specific organization.")

  /** Preview what will happen when the account is deleted. */
  val deletionPreview: Endpoint[String, Unit, ErrorResponse, DeletionPreviewResponse, Any] =
    authBase.get
      .in("me" / "deletion-preview")
      .securityIn(auth.bearer[String]())
      .out(jsonBody[DeletionPreviewResponse])
      .errorOut(errorOutput)
      .summary("Preview account deletion")
      .description(
        "Get a preview of what will happen when the account is deleted, including organizations that will be deleted."
      )

  /** Delete the current user's account. */
  val deleteMe: Endpoint[String, DeleteAccountRequest, ErrorResponse, Unit, Any] =
    authBase.delete
      .in("me")
      .securityIn(auth.bearer[String]())
      .in(jsonBody[DeleteAccountRequest])
      .out(statusCode(sttp.model.StatusCode.NoContent))
      .errorOut(errorOutput)
      .summary("Delete account")
      .description(
        "Delete the current user's account. Password users must confirm with password, OIDC users with email."
      )

  /** Log out from all devices by revoking all refresh tokens. */
  val logoutEverywhere: Endpoint[String, Unit, ErrorResponse, CookieValueWithMeta, Any] =
    authBase.post
      .in("logout-everywhere")
      .securityIn(auth.bearer[String]())
      .out(setCookie("refresh_token"))
      .errorOut(errorOutput)
      .summary("Log out from all devices")
      .description("Revoke all refresh tokens for the current user, logging them out from all devices.")

  /** Set or change the current user's password. */
  val changePassword: Endpoint[String, ChangePasswordRequest, ErrorResponse, CookieValueWithMeta, Any] =
    authBase.put
      .in("me" / "password")
      .securityIn(auth.bearer[String]())
      .in(jsonBody[ChangePasswordRequest])
      .out(statusCode(sttp.model.StatusCode.NoContent))
      .out(setCookie("refresh_token"))
      .errorOut(errorOutput)
      .summary("Set or change password")
      .description(
        "Set a password for an OAuth-only account, or change an existing password. " +
          "Changing an existing password requires the current password. " +
          "Ends all of the user's sessions and returns a new refresh cookie for this one."
      )

  val all = List(
    login,
    refresh,
    logout,
    logoutEverywhere,
    me,
    updateMe,
    changePassword,
    getPreferences,
    updatePreferences,
    permissionsMe,
    deletionPreview,
    deleteMe,
  )
}
