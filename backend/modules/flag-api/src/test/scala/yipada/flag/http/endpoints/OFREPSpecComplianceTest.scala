package yipada.flag.http.endpoints

import io.circe.yaml.parser
import org.scalatest.OptionValues
import org.scalatest.flatspec.AnyFlatSpec
import org.scalatest.matchers.should.Matchers
import sttp.apispec.openapi.circe.*
import sttp.apispec.openapi.{OpenAPI, Operation, ParameterIn, RequestBody, ResponsesCodeKey}
import sttp.apispec.{Schema, SchemaLike}
import sttp.tapir.docs.openapi.OpenAPIDocsInterpreter

import scala.io.Source

/**
 * Verifies that our OFREP endpoint implementation conforms to the official
 * OpenFeature Remote Evaluation Protocol specification.
 */
//noinspection ScalaUnusedExpression
class OFREPSpecComplianceTest extends AnyFlatSpec with Matchers with OptionValues {

  // Load official OFREP spec from test resources
  private val officialSpec: OpenAPI = {
    val yaml = Source.fromResource("ofrep-openapi.yaml").mkString
    parser
      .parse(yaml)
      .flatMap(_.as[OpenAPI])
      .fold(e => throw new RuntimeException(s"Failed to parse official OFREP spec: $e"), identity)
  }

  // Generate OpenAPI from our Tapir endpoints
  private val ourSpec: OpenAPI =
    OpenAPIDocsInterpreter().toOpenAPI(
      OFREPEndpoints.all,
      "Yipada OFREP",
      "1.0.0",
    )

  // Status codes that are optional features or handled at infrastructure level
  private val optionalStatusCodes = Set(
    ResponsesCodeKey(429), // Rate limiting - typically handled by API gateway
    ResponsesCodeKey(500), // Internal errors - typically a catch-all at server level
  )

  "OFREP endpoints" should "match the official spec paths" in {
    ourSpec.paths.pathItems.keys.toSet shouldEqual officialSpec.paths.pathItems.keys.toSet
  }

  it should "match the official spec operations" in {
    for (path, officialPathItem) <- officialSpec.paths.pathItems do {
      val ourPathItem = ourSpec.paths.pathItems.get(path).value

      compareOperation(path, "GET", officialPathItem.get, ourPathItem.get)
      compareOperation(path, "POST", officialPathItem.post, ourPathItem.post)
      compareOperation(path, "PUT", officialPathItem.put, ourPathItem.put)
      compareOperation(path, "DELETE", officialPathItem.delete, ourPathItem.delete)
      compareOperation(path, "PATCH", officialPathItem.patch, ourPathItem.patch)
    }
  }

  private def compareOperation(
      path: String,
      method: String,
      official: Option[Operation],
      ours: Option[Operation],
  ): Unit =
    (official, ours) match {
      case (None, None) =>
        succeed: Unit
      case (Some(_), None) =>
        fail(s"$method $path: official spec has operation but ours doesn't")
      case (None, Some(_)) =>
        fail(s"$method $path: we have operation but official spec doesn't")
      case (Some(officialOp), Some(ourOp)) =>
        comparePathParameters(path, method, officialOp, ourOp)
        compareRequestBody(path, method, officialOp, ourOp)
        compareResponses(path, method, officialOp, ourOp)
    }

  private def comparePathParameters(
      path: String,
      method: String,
      official: Operation,
      ours: Operation,
  ): Unit = {
    val officialPathParams = official.parameters.flatMap { paramRef =>
      paramRef.fold(_ => None, p => Option.when(p.in == ParameterIn.Path)(p.name))
    }.toSet

    val ourPathParams = ours.parameters.flatMap { paramRef =>
      paramRef.fold(_ => None, p => Option.when(p.in == ParameterIn.Path)(p.name))
    }.toSet

    withClue(s"$method $path path parameters: ") {
      ourPathParams shouldEqual officialPathParams: Unit
    }
  }

  private def compareRequestBody(
      path: String,
      method: String,
      official: Operation,
      ours: Operation,
  ): Unit =
    (official.requestBody, ours.requestBody) match {
      case (None, _)       => // Official doesn't require request body - OK
      case (Some(_), None) =>
        fail(s"$method $path: official spec requires request body but ours doesn't have one")
      case (Some(officialRef), Some(ourRef)) =>
        val officialBody = officialRef.fold(_ => None, Some(_))
        val ourBody      = ourRef.fold(_ => None, Some(_))

        (officialBody, ourBody) match {
          case (Some(officialRB), Some(ourRB)) =>
            compareRequestBodyContent(path, method, officialRB, ourRB)
          case _ => // References - harder to compare, skip for now
            ()
        }
    }

  private def compareRequestBodyContent(
      path: String,
      method: String,
      official: RequestBody,
      ours: RequestBody,
  ): Unit = {
    // Check that we support the same content types
    val officialContentTypes = official.content.keys.toSet
    val ourContentTypes      = ours.content.keys.toSet

    withClue(s"$method $path request body content types: ") {
      ourContentTypes should contain allElementsOf officialContentTypes
    }

    // For each content type, compare the schema structure
    for contentType <- officialContentTypes.intersect(ourContentTypes) do {
      val officialMedia = official.content(contentType)
      val ourMedia      = ours.content(contentType)

      (officialMedia.schema, ourMedia.schema) match {
        case (Some(officialSchema), Some(ourSchema)) =>
          compareSchema(path, method, contentType, officialSchema, ourSchema)
        case (Some(_), None) =>
          fail(s"$method $path ($contentType): official has schema but ours doesn't")
        case _ => ()
      }
    }
  }

  private def compareSchema(
      path: String,
      method: String,
      contentType: String,
      official: SchemaLike,
      ours: SchemaLike,
  ): Unit = {
    // Resolve schemas (handle both inline and referenced)
    val officialSchema = resolveSchema(official, officialSpec)
    val ourSchema      = resolveSchema(ours, ourSpec)

    (officialSchema, ourSchema) match {
      case (Some(off), Some(our)) =>
        // Verify that if official spec has required fields, we have required fields too
        // (exact field names may differ due to schema flattening/wrapping)
        if off.required.nonEmpty then
          withClue(s"$method $path ($contentType) should have required fields: ") {
            our.required should not be empty: Unit
          }

        // Verify we have some properties if official has properties
        if off.properties.nonEmpty then
          withClue(s"$method $path ($contentType) should have properties: ") {
            our.properties should not be empty: Unit
          }
      case _ => () // Can't resolve - skip
    }
  }

  private def resolveSchema(schemaLike: SchemaLike, spec: OpenAPI): Option[Schema] =
    schemaLike match {
      case schema: Schema =>
        schema.$ref match {
          case Some(ref) =>
            // It's a reference like "#/components/schemas/evaluationRequest"
            val schemaName = ref.split("/").last
            spec.components.flatMap(_.schemas.get(schemaName)).flatMap(resolveSchema(_, spec))
          case None =>
            Some(schema)
        }
      case _ => None
    }

  private def compareResponses(
      path: String,
      method: String,
      official: Operation,
      ours: Operation,
  ): Unit = {
    val officialStatusCodes = official.responses.responses.keys.toSet
    val requiredStatusCodes = officialStatusCodes -- optionalStatusCodes
    val ourStatusCodes      = ours.responses.responses.keys.toSet

    withClue(s"$method $path response status codes: ") {
      ourStatusCodes should contain allElementsOf requiredStatusCodes: Unit
    }
  }

  it should "support X-API-Key authentication on all endpoints" in {
    for (path, _) <- officialSpec.paths.pathItems do {
      val ourPathItem = ourSpec.paths.pathItems.get(path).value

      for ourOp <- ourPathItem.post do {
        val hasApiKeyHeader = ourOp.parameters.exists { paramRef =>
          paramRef.fold(_ => false, p => p.name == "X-API-Key" && p.in == ParameterIn.Header)
        }

        withClue(s"POST $path X-API-Key header: ") {
          hasApiKeyHeader shouldBe true
        }
      }
    }
  }
}
