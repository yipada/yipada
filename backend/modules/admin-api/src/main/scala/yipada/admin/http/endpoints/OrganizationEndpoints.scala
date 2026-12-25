package yipada.admin.http.endpoints

import sttp.model.StatusCode
import sttp.tapir.*
import sttp.tapir.generic.auto.*
import sttp.tapir.json.circe.*
import yipada.admin.http.Codecs.given
import yipada.admin.http.endpoints.BaseEndpoints.*
import yipada.admin.http.endpoints.TapirSchemas.given
import yipada.admin.model.{Organization, OrganizationData}
import yipada.core.model.OrgId

/** Endpoint definitions for Organization management */
object OrganizationEndpoints {

  val listOrganizations: Endpoint[String, Unit, ErrorResponse, List[Organization], Any] =
    orgsBase.get
      .out(jsonBody[List[Organization]])
      .summary("List organizations")
      .description("List all organizations the user belongs to")

  val getOrganization: Endpoint[String, OrgId, ErrorResponse, Organization, Any] =
    orgBase.get
      .out(jsonBody[Organization])
      .summary("Get organization")
      .description("Get an organization by ID")
      .tag("Organizations")

  val createOrganization: Endpoint[String, OrganizationData, ErrorResponse, OrgId, Any] =
    orgsBase.post
      .in(jsonBody[OrganizationData])
      .out(statusCode(StatusCode.Created).and(jsonBody[OrgId]))
      .summary("Create organization")
      .description("Create a new organization. The creating user becomes the owner.")

  val updateOrganization: Endpoint[String, (OrgId, OrganizationData), ErrorResponse, Unit, Any] =
    orgBase.put
      .in(jsonBody[OrganizationData])
      .out(statusCode(StatusCode.NoContent))
      .summary("Update organization")
      .description("Update an existing organization. Requires OrgAdmin or higher.")
      .tag("Organizations")

  val deleteOrganization: Endpoint[String, OrgId, ErrorResponse, Unit, Any] =
    orgBase.delete
      .out(statusCode(StatusCode.NoContent))
      .summary("Delete organization")
      .description("Delete an organization and all its resources. Requires OrgAdmin.")
      .tag("Organizations")

  val all = List(listOrganizations, getOrganization, createOrganization, updateOrganization, deleteOrganization)
}
