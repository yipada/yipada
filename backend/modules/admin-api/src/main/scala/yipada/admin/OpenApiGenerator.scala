package yipada.admin

import yipada.admin.http.OpenApiDocs

import java.nio.file.{Files, Path}

/** CLI tool to generate OpenAPI specification file */
object OpenApiGenerator {
  @main def generateOpenApi(outputPath: String = "frontend/openapi.yml"): Unit = {
    val path = Path.of(outputPath)
    Files.writeString(path, OpenApiDocs.openApiYaml)
    println(s"OpenAPI specification written to: ${path.toAbsolutePath}")
  }
}
