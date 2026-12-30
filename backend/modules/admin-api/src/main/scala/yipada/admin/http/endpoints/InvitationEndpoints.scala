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
import yipada.core.model.{Email, GroupId, InvitationId, OrgId, UserId}

import java.time.Instant

/** Request to create an invitation */
case class CreateInvitationRequest(
    email: Email,
    groupIds: List[GroupId], // Groups the invitee will be added to
)

object CreateInvitationRequest {
  given CirceCodec[CreateInvitationRequest] = deriveCodec
}

/** Response after creating an invitation */
case class CreateInvitationResponse(
    id: InvitationId,
    token: String,
    inviteUrl: String,
    emailSent: Boolean, // False when email is not set up or sending failed: the inviter has to share inviteUrl
)

object CreateInvitationResponse {
  given CirceCodec[CreateInvitationResponse] = deriveCodec
}

/** Public invitation details (shown to invited user) */
case class InvitationDetailsResponse(
    organizationName: String,
    email: String,
    accessDescription: String, // Human-readable description of access type
    expiresAt: Instant,
    invitedByEmail: String,
    accountExists: Boolean, // The invitee has to sign in instead of creating an account
)

object InvitationDetailsResponse {
  given CirceCodec[InvitationDetailsResponse] = deriveCodec
}

/** Response listing invitations */
case class InvitationListResponse(
    id: InvitationId,
    email: String,
    groupIds: List[GroupId],
    groupNames: List[String],
    createdAt: Instant,
    expiresAt: Instant,
    accepted: Boolean,
    inviteUrl: Option[String], // Only if it can still be accepted and the caller has the access it gives
)

object InvitationListResponse {
  given CirceCodec[InvitationListResponse] = deriveCodec
}

/** Request to accept an invitation (password flow) */
case class AcceptInvitationRequest(
    firstName: String,
    lastName: String,
    password: String,
)

object AcceptInvitationRequest {
  given CirceCodec[AcceptInvitationRequest] = deriveCodec
}

/** Response after accepting an invitation */
case class AcceptInvitationResponse(
    userId: UserId,
    organizationId: OrgId,
    message: String,
)

object AcceptInvitationResponse {
  given CirceCodec[AcceptInvitationResponse] = deriveCodec
}

/** Invitation endpoint definitions */
object InvitationEndpoints {

  // ============================================================================
  // AUTHENTICATED ENDPOINTS (Org Admin)
  // ============================================================================

  private val invitationsBase = orgBase.in("invitations").tag("Organization Invitations")

  val createInvitation
      : Endpoint[String, (OrgId, CreateInvitationRequest), ErrorResponse, CreateInvitationResponse, Any] =
    invitationsBase.post
      .in(jsonBody[CreateInvitationRequest])
      .out(statusCode(StatusCode.Created))
      .out(jsonBody[CreateInvitationResponse])
      .summary("Create invitation")
      .description("Invite a user to join the organization. Requires OrgAdmin role.")

  val listInvitations: Endpoint[String, OrgId, ErrorResponse, List[InvitationListResponse], Any] =
    invitationsBase.get
      .out(jsonBody[List[InvitationListResponse]])
      .summary("List invitations")
      .description("List all invitations for the organization. Requires OrgAdmin role.")

  val deleteInvitation: Endpoint[String, (OrgId, InvitationId), ErrorResponse, Unit, Any] =
    invitationsBase.delete
      .in(path[InvitationId]("invitationId"))
      .out(statusCode(StatusCode.NoContent))
      .summary("Revoke invitation")
      .description("Revoke a pending invitation. Requires OrgAdmin role.")

  val resendInvitation: Endpoint[String, (OrgId, InvitationId), ErrorResponse, Unit, Any] =
    invitationsBase.post
      .in(path[InvitationId]("invitationId"))
      .in("resend")
      .out(statusCode(StatusCode.NoContent))
      .summary("Resend invitation email")
      .description("Resend the invitation email for a pending invitation. Requires OrgAdmin role.")

  // ============================================================================
  // PUBLIC ENDPOINTS (No auth required)
  // ============================================================================

  private val publicInvitationsBase =
    endpoint.in("api" / "v1" / "invitations").tag("Invitation Acceptance").errorOut(errorOutput)

  val getInvitationByToken: Endpoint[Unit, String, ErrorResponse, InvitationDetailsResponse, Any] =
    publicInvitationsBase.get
      .in(path[String]("token"))
      .out(jsonBody[InvitationDetailsResponse])
      .summary("Get invitation details")
      .description("Get public details about an invitation using the invitation token.")

  val acceptInvitation
      : Endpoint[Unit, (String, AcceptInvitationRequest), ErrorResponse, AcceptInvitationResponse, Any] =
    publicInvitationsBase.post
      .in(path[String]("token"))
      .in("accept")
      .in(jsonBody[AcceptInvitationRequest])
      .out(jsonBody[AcceptInvitationResponse])
      .summary("Accept invitation (password)")
      .description("Accept an invitation and create an account with password authentication.")

  // Authenticated accept endpoint for logged-in users
  val acceptInvitationAuthenticated: Endpoint[String, String, ErrorResponse, AcceptInvitationResponse, Any] =
    secureEndpoint.post
      .in("api" / "v1" / "invitations" / path[String]("token") / "join")
      .out(jsonBody[AcceptInvitationResponse])
      .tag("Invitation Acceptance")
      .summary("Accept invitation (authenticated)")
      .description(
        "Accept an invitation as a logged-in user. Email must match the invitation."
      )

  val all = List(
    createInvitation,
    listInvitations,
    deleteInvitation,
    resendInvitation,
    getInvitationByToken,
    acceptInvitation,
    acceptInvitationAuthenticated,
  )
}
