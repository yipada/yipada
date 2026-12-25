package yipada.admin.http.endpoints

import sttp.model.StatusCode
import sttp.tapir.*
import sttp.tapir.json.circe.*
import yipada.admin.http.Codecs.given
import yipada.admin.http.endpoints.BaseEndpoints.*
import yipada.admin.http.endpoints.TapirSchemas.given
import yipada.core.model.{OrgId, ProjectId, Segment, SegmentData, SegmentId}

/** Endpoint definitions for Segment management (org-scoped) */
object SegmentEndpoints {

  private val segmentsBase = orgBase.in("projects" / path[ProjectId]("projectId") / "segments").tag("Segments")

  /** List segments in a project. Input: (orgId, projectId) */
  val listSegments: Endpoint[String, (OrgId, ProjectId), ErrorResponse, List[Segment], Any] =
    segmentsBase.get
      .out(jsonBody[List[Segment]])
      .summary("List segments")
      .description("List all user segments for a project")

  /** Get segment by ID. Input: (orgId, projectId, segmentId) */
  val getSegment: Endpoint[String, (OrgId, ProjectId, SegmentId), ErrorResponse, Segment, Any] =
    segmentsBase.get
      .in(path[SegmentId]("segmentId"))
      .out(jsonBody[Segment])
      .summary("Get segment")
      .description("Get a user segment by ID")

  /** Create segment. Input: (orgId, projectId, segmentData) */
  val createSegment: Endpoint[String, (OrgId, ProjectId, SegmentData), ErrorResponse, SegmentId, Any] =
    segmentsBase.post
      .in(jsonBody[SegmentData])
      .out(statusCode(StatusCode.Created).and(jsonBody[SegmentId]))
      .summary("Create segment")
      .description("Create a new user segment in a project")

  /** Update segment. Input: (orgId, projectId, segmentId, segmentData) */
  val updateSegment: Endpoint[String, (OrgId, ProjectId, SegmentId, SegmentData), ErrorResponse, Unit, Any] =
    segmentsBase.put
      .in(path[SegmentId]("segmentId"))
      .in(jsonBody[SegmentData])
      .out(statusCode(StatusCode.NoContent))
      .summary("Update segment")
      .description("Update an existing user segment")

  /** Delete segment. Input: (orgId, projectId, segmentId) */
  val deleteSegment: Endpoint[String, (OrgId, ProjectId, SegmentId), ErrorResponse, Unit, Any] =
    segmentsBase.delete
      .in(path[SegmentId]("segmentId"))
      .out(statusCode(StatusCode.NoContent))
      .summary("Delete segment")
      .description("Delete a user segment")

  val all = List(listSegments, getSegment, createSegment, updateSegment, deleteSegment)
}
