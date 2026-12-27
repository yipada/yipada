package yipada.flag.http

import sttp.apispec.openapi.Info
import sttp.apispec.openapi.circe.yaml.*
import sttp.tapir.docs.openapi.OpenAPIDocsInterpreter
import yipada.flag.http.endpoints.{FlagEventsEndpoints, OFREPEndpoints}

/** OpenAPI documentation generator for the Flag API */
object OpenApiDocs {

  /** All flag API endpoints */
  val allEndpoints =
    OFREPEndpoints.all ++
      FlagEventsEndpoints.all

  /** OpenAPI specification as YAML */
  val openApiYaml: String =
    OpenAPIDocsInterpreter()
      .toOpenAPI(
        allEndpoints,
        Info(
          title = "Yipada Flag Evaluation API",
          version = "1.0.0",
          description =
            Some("API for evaluating feature flags and setting up real-time flag updates. Fully OFREP Compliant"),
        ),
      )
      .toYaml
}
