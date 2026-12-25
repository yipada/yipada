package yipada.admin.http.endpoints

import sttp.model.StatusCode
import sttp.tapir.*
import sttp.tapir.generic.auto.*
import sttp.tapir.json.circe.*
import yipada.admin.http.Codecs.given
import yipada.admin.http.endpoints.BaseEndpoints.*
import yipada.admin.http.endpoints.TapirSchemas.given
import yipada.admin.model.{CreateProjectRequest, Project, ProjectData}
import yipada.core.model.{OrgId, ProjectId}

/** Endpoint definitions for Project management (org-scoped) */
object ProjectEndpoints {

  private val projectsBase = orgBase.in("projects").tag("Projects")

  /** List projects in an organization. Input: (orgId) */
  val listProjects: Endpoint[String, OrgId, ErrorResponse, List[Project], Any] =
    projectsBase.get
      .out(jsonBody[List[Project]])
      .summary("List projects")
      .description("List all projects in the organization")

  /** Get a project by ID. Input: (orgId, projectId) */
  val getProject: Endpoint[String, (OrgId, ProjectId), ErrorResponse, Project, Any] =
    projectsBase.get
      .in(path[ProjectId]("projectId"))
      .out(jsonBody[Project])
      .summary("Get project")
      .description("Get a project by ID")

  /** Create a new project. Input: (orgId, createProjectRequest) */
  val createProject: Endpoint[String, (OrgId, CreateProjectRequest), ErrorResponse, ProjectId, Any] =
    projectsBase.post
      .in(jsonBody[CreateProjectRequest])
      .out(statusCode(StatusCode.Created).and(jsonBody[ProjectId]))
      .summary("Create project")
      .description("Create a new project in the organization, optionally with initial environments")

  /** Update a project. Input: (orgId, projectId, projectData) */
  val updateProject: Endpoint[String, (OrgId, ProjectId, ProjectData), ErrorResponse, Unit, Any] =
    projectsBase.put
      .in(path[ProjectId]("projectId"))
      .in(jsonBody[ProjectData])
      .out(statusCode(StatusCode.NoContent))
      .summary("Update project")
      .description("Update an existing project")

  /** Delete a project. Input: (orgId, projectId) */
  val deleteProject: Endpoint[String, (OrgId, ProjectId), ErrorResponse, Unit, Any] =
    projectsBase.delete
      .in(path[ProjectId]("projectId"))
      .out(statusCode(StatusCode.NoContent))
      .summary("Delete project")
      .description("Delete a project")

  val all = List(listProjects, getProject, createProject, updateProject, deleteProject)
}
