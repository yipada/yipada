package yipada.admin.http.endpoints

import sttp.model.StatusCode
import sttp.tapir.*
import sttp.tapir.generic.auto.*
import sttp.tapir.json.circe.*
import yipada.admin.http.Codecs.given
import yipada.admin.http.endpoints.BaseEndpoints.*
import yipada.admin.http.endpoints.TapirSchemas.given
import yipada.admin.model.OrgMemberInfo
import yipada.core.model.{GroupId, OrgId, UserId}

/** Endpoint definitions for Organization member management */
object OrgMemberEndpoints {

  /** Request body for updating a member's groups */
  case class UpdateMemberGroupsRequest(groupIds: List[GroupId])
  given io.circe.Codec[UpdateMemberGroupsRequest] = io.circe.generic.semiauto.deriveCodec

  case class PaginatedMembersResponse(items: List[OrgMemberInfo], total: Int)

  object PaginatedMembersResponse {
    given io.circe.Codec[PaginatedMembersResponse] = io.circe.generic.semiauto.deriveCodec
  }

  private val membersBase = orgBase.in("members").tag("Organization Members")

  val listMembers: Endpoint[
    String,
    (OrgId, Option[String], Option[Int], Option[Int]),
    ErrorResponse,
    PaginatedMembersResponse,
    Any,
  ] =
    membersBase.get
      .in(query[Option[String]]("search"))
      .in(query[Option[Int]]("limit"))
      .in(query[Option[Int]]("offset"))
      .out(jsonBody[PaginatedMembersResponse])
      .summary("List organization members with groups")
      .description("List members of an organization with their group memberships, with optional search and pagination")

  val removeMember: Endpoint[String, (OrgId, UserId), ErrorResponse, Unit, Any] =
    membersBase.delete
      .in(path[UserId]("userId"))
      .out(statusCode(StatusCode.NoContent))
      .summary("Remove organization member")
      .description("Remove a user from an organization. Requires OrgAdmin or higher.")

  val updateMemberGroups: Endpoint[String, (OrgId, UserId, UpdateMemberGroupsRequest), ErrorResponse, Unit, Any] =
    membersBase.put
      .in(path[UserId]("userId"))
      .in("groups")
      .in(jsonBody[UpdateMemberGroupsRequest])
      .out(statusCode(StatusCode.NoContent))
      .summary("Update member groups")
      .description("Update a member's group memberships. Requires OrgAdmin or higher.")

  val all = List(listMembers, removeMember, updateMemberGroups)
}
