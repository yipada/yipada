package yipada.flag

import yipada.flag.http.OpenApiDocs

import java.nio.file.{Files, Path}

/** CLI tool to generate OpenAPI specification file for the Flag API */
object OpenApiGenerator {
  @main def generateFlagOpenApi(outputPath: String = "api-spec/flag-api.yml"): Unit = {
    val path = Path.of(outputPath)
    Files.writeString(path, OpenApiDocs.openApiYaml)
    println(s"Flag API specification written to: ${path.toAbsolutePath}")
  }
}
