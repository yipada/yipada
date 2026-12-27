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
import yipada.core.model.{EnvId, GroupId, OrgId, ProjectId, UserId}

import java.time.Instant

/** Request to create a group */
case class CreateGroupRequest(
    name: String,
    description: Option[String],
)

object CreateGroupRequest {
  given CirceCodec[CreateGroupRequest] = deriveCodec
}

/** Request to update a group */
case class UpdateGroupRequest(
    name: String,
    description: Option[String],
)

object UpdateGroupRequest {
  given CirceCodec[UpdateGroupRequest] = deriveCodec
}

/** Response for a group */
case class GroupResponse(
    id: GroupId,
    name: String,
    description: Option[String],
    memberCount: Int,
    isProtected: Boolean,
    createdAt: Instant,
    updatedAt: Instant,
)

object GroupResponse {
  given CirceCodec[GroupResponse] = deriveCodec
}

/** Response for a group member */
case class GroupMemberResponse(
    userId: UserId,
    email: String,
    firstName: String,
    lastName: String,
    addedAt: Instant,
)

object GroupMemberResponse {
  given CirceCodec[GroupMemberResponse] = deriveCodec
}

/** Paginated response for group members */
case class PaginatedGroupMembersResponse(
    items: List[GroupMemberResponse],
    total: Int,
)

object PaginatedGroupMembersResponse {
  given CirceCodec[PaginatedGroupMembersResponse] = deriveCodec
}

/** Request to add a member to a group */
case class AddGroupMemberRequest(userId: UserId)

object AddGroupMemberRequest {
  given CirceCodec[AddGroupMemberRequest] = deriveCodec
}

/** Request to add multiple members to a group */
case class AddGroupMembersRequest(userIds: List[UserId])

object AddGroupMembersRequest {
  given CirceCodec[AddGroupMembersRequest] = deriveCodec
}

/** Response for batch member addition */
case class AddGroupMembersResponse(addedCount: Int)

object AddGroupMembersResponse {
  given CirceCodec[AddGroupMembersResponse] = deriveCodec
}

/** Response for a group permission */
case class GroupPermissionResponse(
    action: String,
    scope: String, // "organization", "project", or "environment"
    projectId: Option[ProjectId],
    projectName: Option[String],
    environmentId: Option[EnvId],
    environmentName: Option[String],
)

object GroupPermissionResponse {
  given CirceCodec[GroupPermissionResponse] = deriveCodec
}

/** Entry for a permission action assignment */
case class GroupPermissionEntry(
    action: String,
    projectId: Option[ProjectId],
    environmentId: Option[EnvId],
)

object GroupPermissionEntry {
  given CirceCodec[GroupPermissionEntry] = deriveCodec
}

/** Request to update group permissions */
case class UpdateGroupPermissionsRequest(
    permissions: List[GroupPermissionEntry]
)

object UpdateGroupPermissionsRequest {
  given CirceCodec[UpdateGroupPermissionsRequest] = deriveCodec
}

/** Group endpoint definitions */
object GroupEndpoints {

  private val groupsBase = orgBase.in("groups").tag("Groups")

  // Group CRUD
  val listGroups: Endpoint[String, OrgId, ErrorResponse, List[GroupResponse], Any] =
    groupsBase.get
      .out(jsonBody[List[GroupResponse]])
      .summary("List groups")
      .description("List all groups in the organization.")

  val createGroup: Endpoint[String, (OrgId, CreateGroupRequest), ErrorResponse, GroupId, Any] =
    groupsBase.post
      .in(jsonBody[CreateGroupRequest])
      .out(statusCode(StatusCode.Created))
      .out(jsonBody[GroupId])
      .summary("Create group")
      .description("Create a new group in the organization.")

  val getGroup: Endpoint[String, (OrgId, GroupId), ErrorResponse, GroupResponse, Any] =
    groupsBase.get
      .in(path[GroupId]("groupId"))
      .out(jsonBody[GroupResponse])
      .summary("Get group")
      .description("Get details of a specific group.")

  val updateGroup: Endpoint[String, (OrgId, GroupId, UpdateGroupRequest), ErrorResponse, Unit, Any] =
    groupsBase.put
      .in(path[GroupId]("groupId"))
      .in(jsonBody[UpdateGroupRequest])
      .out(statusCode(StatusCode.NoContent))
      .summary("Update group")
      .description("Update a group's name or description.")

  val deleteGroup: Endpoint[String, (OrgId, GroupId), ErrorResponse, Unit, Any] =
    groupsBase.delete
      .in(path[GroupId]("groupId"))
      .out(statusCode(StatusCode.NoContent))
      .summary("Delete group")
      .description("Delete a group. All permission assignments for this group will also be removed.")

  // Group membership
  private val membersBase = groupsBase.in(path[GroupId]("groupId") / "members")

  val listGroupMembers: Endpoint[
    String,
    (OrgId, GroupId, Option[String], Option[Int], Option[Int]),
    ErrorResponse,
    PaginatedGroupMembersResponse,
    Any,
  ] =
    membersBase.get
      .in(query[Option[String]]("search"))
      .in(query[Option[Int]]("limit"))
      .in(query[Option[Int]]("offset"))
      .out(jsonBody[PaginatedGroupMembersResponse])
      .summary("List group members")
      .description("List members of a group with optional search and pagination.")

  val addGroupMember: Endpoint[String, (OrgId, GroupId, AddGroupMemberRequest), ErrorResponse, Unit, Any] =
    membersBase.post
      .in(jsonBody[AddGroupMemberRequest])
      .out(statusCode(StatusCode.Created))
      .summary("Add group member")
      .description("Add a user to a group.")

  val addGroupMembers
      : Endpoint[String, (OrgId, GroupId, AddGroupMembersRequest), ErrorResponse, AddGroupMembersResponse, Any] =
    membersBase.post
      .in("batch")
      .in(jsonBody[AddGroupMembersRequest])
      .out(jsonBody[AddGroupMembersResponse])
      .summary("Add multiple group members")
      .description("Add multiple users to a group at once.")

  val removeGroupMember: Endpoint[String, (OrgId, GroupId, UserId), ErrorResponse, Unit, Any] =
    membersBase.delete
      .in(path[UserId]("userId"))
      .out(statusCode(StatusCode.NoContent))
      .summary("Remove group member")
      .description("Remove a user from a group.")

  // Group permissions
  private val permissionsBase = groupsBase.in(path[GroupId]("groupId") / "permissions")

  val listGroupPermissions: Endpoint[String, (OrgId, GroupId), ErrorResponse, List[GroupPermissionResponse], Any] =
    permissionsBase.get
      .out(jsonBody[List[GroupPermissionResponse]])
      .summary("List group permissions")
      .description("List all permission assignments for a group.")

  val updateGroupPermissions
      : Endpoint[String, (OrgId, GroupId, UpdateGroupPermissionsRequest), ErrorResponse, Unit, Any] =
    permissionsBase.put
      .in(jsonBody[UpdateGroupPermissionsRequest])
      .out(statusCode(StatusCode.NoContent))
      .summary("Update group permissions")
      .description("Update all permissions for a group.")

  val all = List(
    listGroups,
    createGroup,
    getGroup,
    updateGroup,
    deleteGroup,
    listGroupMembers,
    addGroupMember,
    addGroupMembers,
    removeGroupMember,
    listGroupPermissions,
    updateGroupPermissions,
  )
}
