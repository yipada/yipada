import Dependencies.*
import com.typesafe.sbt.packager.archetypes.JavaAppPackaging

ThisBuild / scalaVersion := "3.9.0"

// Reload the build automatically when build files change
Global / onChangedBuildSource := ReloadOnSourceChanges

ThisBuild / semanticdbEnabled := true
// One shared config at the repo root, so scalafixAll works from both the root and backend/
ThisBuild / scalafixConfig := Some((ThisBuild / baseDirectory).value.getParentFile / ".scalafix.conf")
ThisBuild / licenses       := Seq("Apache-2.0" -> uri("https://www.apache.org/licenses/LICENSE-2.0"))

// This setting makes the build not fail on warnings when doing local development.
// It's overridden explicitly in the CI build.
ThisBuild / tpolecatDefaultOptionsMode := org.typelevel.sbt.tpolecat.DevMode
ThisBuild / tpolecatExcludeOptions ++= Set(
  // After careful consideration: Add scalac options to exclude here
  /// ...
)

// Disable WartRemover for tests to avoid path issues (https://github.com/wartremover/wartremover/issues/531)
ThisBuild / Test / wartremover.WartRemover.autoImport.wartremoverErrors   := Nil
ThisBuild / Test / wartremover.WartRemover.autoImport.wartremoverWarnings := Nil

lazy val excludedWarts = Seq(
  // After careful consideration: Add warts to exclude here
  Wart.Any,
  Wart.DefaultArguments,
)
lazy val warts               = Warts.unsafe.filterNot(excludedWarts.contains)
lazy val wartRemoverSettings = Seq(
  // We only enforce wart checks in production code (i.e. not in tests)
  Compile / compile / wartremoverWarnings ++= warts,
  // Managed sources are excluded from wartremover checks
  wartremoverExcluded ++= Seq(
    sourceManaged.value
  ),
)

val commonSettings = Seq(
  organization := "yipada",
  scalacOptions ++= Seq(
    "-Wunused:all",
    "-no-indent",
  ),
  Test / scalacOptions ++= Seq(
    "-Wconf:id=E176:s" // Suppress "unused explicit parameter" in test destructuring patterns
  ),
  // Nobody uses the generated API docs, and packaging the servers would build them for every module
  Compile / packageDoc / publishArtifact := false,
  libraryDependencies ++=
    Bundles.logging ++
      Bundles.scalaTest ++
      Bundles.ciris ++
      Bundles.catsEffect ++
      Bundles.flyway ++
      Bundles.iron,
) ++ wartRemoverSettings

val core = project
  .in(file("modules/core"))
  .enablePlugins(BuildInfoPlugin)
  .settings(commonSettings)
  .settings(
    // The Docker build sets BUILD_TIME. Don't use BuildInfoOption.BuildTime: it changes every time,
    // so nothing that depends on this module could come from the build cache.
    buildInfoKeys    := Seq[BuildInfoKey](version, scalaVersion, "buildTime" -> sys.env.get("BUILD_TIME")),
    buildInfoPackage := "yipada.buildinfo",
    buildInfoObject  := "BuildInfo",
    libraryDependencies ++=
      Bundles.doobie ++
        Bundles.circe ++
        Bundles.sentry ++
        Bundles.http4sCore ++
        Bundles.http4sServer ++
        Bundles.httpClient ++
        Seq(Bundles.tapirServer) ++
        Seq(Bundles.prometheusClient),
  )

val `flag-api` = project
  .in(file("modules/flag-api"))
  .settings(commonSettings)
  .settings(
    libraryDependencies ++=
      Bundles.tapir ++
        Bundles.circe ++
        Seq(Bundles.circeYaml % Test)
  )
  .dependsOn(core)

val `admin-api` = project
  .in(file("modules/admin-api"))
  .settings(commonSettings)
  .settings(
    libraryDependencies ++=
      Bundles.tapir ++
        Bundles.circe
  )
  .dependsOn(core)

val `admin-impl` = project
  .in(file("modules/admin-impl"))
  .settings(commonSettings)
  .settings(
    libraryDependencies ++=
      Bundles.http4s ++
        Bundles.circe ++
        Bundles.tsecPassword ++
        Bundles.jwtScala ++
        Bundles.tapir ++
        Bundles.tapirTest.map(_ % Test) ++
        Bundles.smtp
  )
  .dependsOn(core % "compile->compile;test->test", `admin-api`)

val `flag-impl` = project
  .in(file("modules/flag-impl"))
  .settings(commonSettings)
  .settings(
    libraryDependencies ++=
      Bundles.http4s ++
        Bundles.circe ++
        Bundles.tapir ++
        Bundles.tapirTest.map(_ % Test) ++
        Seq(Bundles.tapirPrometheusMetrics, Bundles.prometheusJvmMetrics)
  )
  .dependsOn(core, `flag-api`)

// Integration tests. Needs PostgreSQL, so no other project aggregates this one and `sbt test` works without a database.
val `integration-tests` = project
  .in(file("modules/integration-tests"))
  .settings(commonSettings)
  .settings(
    // All suites use the same database, and each one starts by emptying it
    Test / parallelExecution := false
  )
  .dependsOn(core % "test->test", `admin-impl` % "test->compile", `flag-impl` % "test->compile")

val modules = project
  .in(file("modules"))
  .aggregate(core, `admin-api`, `admin-impl`, `flag-api`, `flag-impl`)

val `admin-server` = project
  .in(file("apps/admin-server"))
  .enablePlugins(JavaAppPackaging)
  .settings(commonSettings)
  .settings(
    Compile / run / fork    := true,
    Universal / packageName := "admin-server",
    libraryDependencies ++=
      Bundles.http4s ++
        Seq(Bundles.tapirPrometheusMetrics, Bundles.prometheusJvmMetrics),
  )
  .dependsOn(`admin-api`, `admin-impl`)

val `api-server` = project
  .in(file("apps/api-server"))
  .enablePlugins(JavaAppPackaging)
  .settings(commonSettings)
  .settings(
    Universal / packageName := "api-server",
    libraryDependencies ++=
      Bundles.http4s ++
        Bundles.circe ++
        Bundles.tapir,
  )
  .dependsOn(`core`, `flag-api`, `flag-impl`)

val apps = project
  .in(file("apps"))
  .aggregate(`admin-server`, `api-server`)

// Runs an OpenAPI generator main class and waits for it to finish.
// sbt 2's runMain forks and returns before the process exits, so we call the runner directly.
def runOpenApiGenerator(proj: Project, mainClass: String, outputPath: java.nio.file.Path) = Def.task {
  val converter = fileConverter.value
  val classpath = (proj / Compile / fullClasspath).value.map(a => converter.toPath(a.data))
  (proj / Compile / runner).value.run(mainClass, classpath, Seq(outputPath.toString), streams.value.log).get
}

// OpenAPI generation task - generates both Admin and Flag API specs
lazy val generateOpenApi = taskKey[Unit]("Generate OpenAPI specifications")

// OpenAPI check task - verifies checked-in specs match generated
lazy val checkOpenApi = taskKey[Unit]("Check that OpenAPI specifications are up to date")

val root = project
  .in(file("."))
  .settings(
    name := "yipada",
    // The integration tests are not aggregated, but should be compiled and formatted with everything else
    Test / compile   := (Test / compile).dependsOn(`integration-tests` / Test / compile).value,
    scalafmtAll      := scalafmtAll.dependsOn(`integration-tests` / scalafmtAll).value,
    scalafmtCheckAll := scalafmtCheckAll.dependsOn(`integration-tests` / scalafmtCheckAll).value,
    scalafixAll      := scalafixAll.dependsOn((`integration-tests` / scalafixAll).toTask("")).evaluated,
    generateOpenApi  := Def.uncached(Def.taskDyn {
      import java.nio.file.Files
      val baseDir    = (ThisBuild / baseDirectory).value.getParentFile.toPath
      val apiSpecDir = baseDir.resolve("api-spec")
      Files.createDirectories(apiSpecDir)
      val adminSpecPath = apiSpecDir.resolve("admin-api.yml")
      val flagSpecPath  = apiSpecDir.resolve("flag-api.yml")
      Def.task {
        runOpenApiGenerator(`admin-api`, "yipada.admin.generateOpenApi", adminSpecPath).value
        runOpenApiGenerator(`flag-api`, "yipada.flag.generateFlagOpenApi", flagSpecPath).value
      }
    }.value),
    checkOpenApi := Def.uncached(Def.taskDyn {
      import java.nio.file.Files
      val baseDir       = (ThisBuild / baseDirectory).value.getParentFile.toPath
      val apiSpecDir    = baseDir.resolve("api-spec")
      val adminSpecPath = apiSpecDir.resolve("admin-api.yml")
      val flagSpecPath  = apiSpecDir.resolve("flag-api.yml")
      val tempAdminPath = Files.createTempFile("admin-api-check", ".yml")
      val tempFlagPath  = Files.createTempFile("flag-api-check", ".yml")
      Def.task {
        val log = streams.value.log
        // Generate to temp files
        runOpenApiGenerator(`admin-api`, "yipada.admin.generateOpenApi", tempAdminPath).value
        runOpenApiGenerator(`flag-api`, "yipada.flag.generateFlagOpenApi", tempFlagPath).value
        // Check admin spec
        val adminCheckedIn = Files.readString(adminSpecPath)
        val adminGenerated = Files.readString(tempAdminPath)
        Files.deleteIfExists(tempAdminPath)
        if (adminCheckedIn != adminGenerated) {
          sys.error(
            s"""Admin API specification is out of date!
               |Run 'sbt generateOpenApi' to update api-spec/admin-api.yml""".stripMargin
          )
        }
        // Check flag spec
        val flagCheckedIn = Files.readString(flagSpecPath)
        val flagGenerated = Files.readString(tempFlagPath)
        Files.deleteIfExists(tempFlagPath)
        if (flagCheckedIn != flagGenerated) {
          sys.error(
            s"""Flag API specification is out of date!
               |Run 'sbt generateOpenApi' to update api-spec/flag-api.yml""".stripMargin
          )
        }
        log.info("OpenAPI specifications are up to date")
      }
    }.value),
  )
  .aggregate(modules, apps)

addCommandAlias("format", "scalafixAll; scalafmtAll; scalafmtSbt")
