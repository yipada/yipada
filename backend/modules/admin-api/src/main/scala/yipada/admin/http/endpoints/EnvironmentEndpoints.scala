package yipada.admin.http.endpoints

import sttp.model.StatusCode
import sttp.tapir.*
import sttp.tapir.generic.auto.*
import sttp.tapir.json.circe.*
import yipada.admin.http.Codecs.given
import yipada.admin.http.endpoints.BaseEndpoints.*
import yipada.admin.http.endpoints.TapirSchemas.given
import yipada.admin.model.{Environment, EnvironmentData}
import yipada.core.model.{EnvId, OrgId, ProjectId}

/** Endpoint definitions for Environment management (org-scoped) */
object EnvironmentEndpoints {

  private val envsBase = orgBase.in("projects" / path[ProjectId]("projectId") / "environments").tag("Environments")

  /** List environments in a project. Input: (orgId, projectId) */
  val listEnvironments: Endpoint[String, (OrgId, ProjectId), ErrorResponse, List[Environment], Any] =
    envsBase.get
      .out(jsonBody[List[Environment]])
      .summary("List environments")
      .description("List all environments for a project")

  /** Get environment by ID. Input: (orgId, projectId, envId) */
  val getEnvironment: Endpoint[String, (OrgId, ProjectId, EnvId), ErrorResponse, Environment, Any] =
    envsBase.get
      .in(path[EnvId]("envId"))
      .out(jsonBody[Environment])
      .summary("Get environment")
      .description("Get an environment by ID")

  /** Create environment. Input: (orgId, projectId, envData) */
  val createEnvironment: Endpoint[String, (OrgId, ProjectId, EnvironmentData), ErrorResponse, EnvId, Any] =
    envsBase.post
      .in(jsonBody[EnvironmentData])
      .out(statusCode(StatusCode.Created).and(jsonBody[EnvId]))
      .summary("Create environment")
      .description("Create a new environment in a project")

  /** Update environment. Input: (orgId, projectId, envId, envData) */
  val updateEnvironment: Endpoint[String, (OrgId, ProjectId, EnvId, EnvironmentData), ErrorResponse, Unit, Any] =
    envsBase.put
      .in(path[EnvId]("envId"))
      .in(jsonBody[EnvironmentData])
      .out(statusCode(StatusCode.NoContent))
      .summary("Update environment")
      .description("Update an existing environment")

  /** Delete environment. Input: (orgId, projectId, envId) */
  val deleteEnvironment: Endpoint[String, (OrgId, ProjectId, EnvId), ErrorResponse, Unit, Any] =
    envsBase.delete
      .in(path[EnvId]("envId"))
      .out(statusCode(StatusCode.NoContent))
      .summary("Delete environment")
      .description("Delete an environment")

  /** Reorder environments. Input: (orgId, projectId, envIds) */
  val reorderEnvironments: Endpoint[String, (OrgId, ProjectId, List[EnvId]), ErrorResponse, Unit, Any] =
    envsBase.put
      .in("reorder")
      .in(jsonBody[List[EnvId]])
      .out(statusCode(StatusCode.NoContent))
      .summary("Reorder environments")
      .description("Update the order of environments in a project")

  val all =
    List(listEnvironments, reorderEnvironments, getEnvironment, createEnvironment, updateEnvironment, deleteEnvironment)
}
