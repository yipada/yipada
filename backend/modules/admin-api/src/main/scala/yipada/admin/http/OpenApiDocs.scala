package yipada.admin.http

import sttp.apispec.openapi.Info
import sttp.apispec.openapi.circe.yaml.*
import sttp.tapir.docs.openapi.OpenAPIDocsInterpreter
import yipada.admin.http.endpoints.*

/** OpenAPI documentation generator for the Admin API */
object OpenApiDocs {

  /** All admin API endpoints */
  val allEndpoints =
    SetupEndpoints.all ++
      AuthEndpoints.all ++
      DeviceAuthEndpoints.all ++
      OidcEndpoints.all ++
      OrganizationEndpoints.all ++
      OrgMemberEndpoints.all ++
      InvitationEndpoints.all ++
      PasswordResetEndpoints.all ++
      EmailConfirmationEndpoints.all ++
      GroupEndpoints.all ++
      ProjectEndpoints.all ++
      EnvironmentEndpoints.all ++
      WebhookEndpoints.all ++
      SlackEndpoints.all ++
      FeatureFlagEndpoints.all ++
      FlagRulesEndpoints.all ++
      FlagVersionEndpoints.all ++
      SegmentEndpoints.all ++
      ApiKeyEndpoints.all ++
      AuditLogEndpoints.all ++
      ContextKeyEndpoints.all ++
      TelemetryEndpoints.all ++
      UsageEndpoints.all ++
      SystemEndpoints.all ++
      OrgAnalyticsEndpoints.all ++
      BuildInfoEndpoints.all

  /** OpenAPI specification as YAML */
  val openApiYaml: String =
    OpenAPIDocsInterpreter()
      .toOpenAPI(
        allEndpoints,
        Info(
          title = "Yipada Admin API",
          version = "1.0.0",
          description = Some("API for managing feature flags, environments, projects, and targeting rules"),
        ),
      )
      .toYaml
}
