package yipada.admin.http.server

import cats.effect.IO
import cats.~>
import org.http4s.client.Client
import org.http4s.{HttpRoutes, ResponseCookie, SameSite}
import org.typelevel.doobie.ConnectionIO
import org.typelevel.log4cats.Logger
import sttp.model.headers.{Cookie, CookieValueWithMeta}
import sttp.tapir.server.http4s.{Http4sServerInterpreter, Http4sServerOptions}
import yipada.admin.auth.*
import yipada.admin.db.psql.*
import yipada.admin.email.EmailService
import yipada.admin.events.{HttpWebhookEventDeliverySender, SlackIncomingWebhookSender}
import yipada.admin.http.endpoints.OidcEndpoints
import yipada.core.EncryptionService

import scala.concurrent.duration.*

case class AdminRoutesConfig(
    auth: AdminRoutesConfig.AuthConfig,
    email: AdminRoutesConfig.EmailConfig,
    slack: Option[SlackOAuthConfig] = None,
)

object AdminRoutesConfig {
  case class AuthConfig(
      mode: AuthMode,
      jwtSecret: String,
      sessionTtl: scala.concurrent.duration.FiniteDuration,
      refreshTokenTtl: scala.concurrent.duration.FiniteDuration,
      secureCookies: Boolean,
      cookieDomain: Option[String],
      oidc: Option[OidcConfig],
  )

  case class EmailConfig(
      frontendUrl: String
  )
}

object AdminRouteBuilder {

  /**
   * Endpoints that only make sense with password sign-in. In OIDC mode they are not served. Invitations are applied at
   * login by the IdP-verified email, so both the token based accept and join endpoints are off.
   */
  private[server] def isPasswordOnlyPath(path: String): Boolean =
    path == "/api/v1/setup" ||
      path == "/api/v1/auth/login" ||
      path == "/api/v1/auth/me/password" ||
      path.startsWith("/api/v1/password-reset") ||
      (path.startsWith("/api/v1/invitations/") && (path.endsWith("/accept") || path.endsWith("/join")))

  def build(
      cfg: AdminRoutesConfig,
      transact: ConnectionIO ~> IO,
      httpClient: Client[IO],
      permissionService: PermissionService[IO],
      oauthStateService: OAuthStateService[IO],
      emailService: EmailService[IO],
      serverOptions: Http4sServerOptions[IO],
      usageMetricsRepoAdmin: yipada.admin.db.UsageMetricsRepo[ConnectionIO],
      allowLocalUrls: Boolean = false,
      encryptionService: EncryptionService,
  )(using Logger[IO]): HttpRoutes[IO] = {
    // Repositories
    val userRepo                  = UserRepoPsql()
    val auditLogRepo              = AuditLogRepoPsql()
    val organizationRepo          = OrganizationRepoPsql()
    val projectRepo               = ProjectRepoPsql()
    val environmentRepo           = EnvironmentRepoPsql()
    val featureFlagRepo           = FeatureFlagRepoPsql()
    val flagRulesRepo             = FlagRulesRepoPsql()
    val apiKeyRepo                = ApiKeyRepoPsql(encryptionService)
    val segmentRepo               = SegmentRepoPsql()
    val contextKeySuggestionsRepo = ContextKeySuggestionsRepoPsql()
    val groupRepo                 = GroupRepoPsql()
    val groupPermissionRepo       = GroupPermissionRepoPsql()
    val orgMemberRepo             = OrgMemberRepoPsql()
    val invitationRepo            = InvitationRepoPsql()
    val refreshTokenRepo          = RefreshTokenRepoPsql()
    val sessionInvalidationRepo   = SessionInvalidationRepoPsql()
    val userPreferencesRepo       = UserPreferencesRepoPsql()
    val passwordResetRepo         = PasswordResetRepoPsql()
    val emailConfirmationRepo     = EmailConfirmationRepoPsql()
    val deviceCodeRepo            = DeviceCodeRepoPsql()
    val systemAdminRepo           = SystemAdminRepoPsql()
    val eventOutboxRepo           = EventOutboxRepoPsql()

    // Auth components
    val sessionService = SessionTokenService[IO](
      cfg.auth.jwtSecret,
      cfg.auth.sessionTtl,
      payload => transact(sessionInvalidationRepo.getInvalidBefore(payload.userId)).map(_.forall(payload.isIssuedAfter)),
    )
    val refreshTokenConfig = RefreshTokenConfig(
      ttl = cfg.auth.refreshTokenTtl,
      secure = cfg.auth.secureCookies,
      cookieDomain = cfg.auth.cookieDomain,
    )
    val refreshTokenService = RefreshTokenService[IO](refreshTokenRepo, transact, refreshTokenConfig)
    val passwordAuth        = PasswordAuth[IO]

    // Both auth modes use the session tokens issued by this server; in OIDC mode they are issued after OIDC login.
    val unifiedAuth: UnifiedAuth[IO] = UnifiedAuth(sessionService, userRepo, transact)

    val securityLogic    = unifiedAuth.securityLogic
    val scopeVerifier    = ScopeVerifier[IO](projectRepo, environmentRepo, transact)
    val permissionChecks = new PermissionChecks[IO](permissionService, scopeVerifier)

    val eventDestinationRepo = EventDestinationRepoPsql(encryptionService)

    // Setup endpoints (only work when no users exist)
    val setupEndpoints = new SetupServerEndpoints[IO](
      userRepo,
      systemAdminRepo,
      passwordAuth,
      cfg.auth.mode,
      emailService.isEnabled,
      transact,
    ).all

    // Shared deletion flow used by both self-delete and admin-delete
    val userDeletionService = new UserDeletionServiceImpl[IO](
      userRepo,
      orgMemberRepo,
      groupRepo,
      organizationRepo,
      auditLogRepo,
      refreshTokenService,
      permissionService,
      transact,
    )

    // Auth endpoints (login, refresh, logout, me, permissionsMe)
    val authEndpoints = new AuthServerEndpoints[IO](
      userRepo,
      userPreferencesRepo,
      systemAdminRepo,
      auditLogRepo,
      passwordAuth,
      sessionService,
      refreshTokenService,
      sessionInvalidationRepo,
      permissionService,
      unifiedAuth,
      transact,
      userDeletionService,
    ).all

    // Device authorization endpoints (CLI login flow)
    val deviceAuthEndpoints = new DeviceAuthServerEndpoints[IO](
      deviceCodeRepo,
      userRepo,
      sessionService,
      refreshTokenService,
      transact,
      cfg.email.frontendUrl,
    ).all

    // Organization endpoints
    val organizationEndpoints = new OrganizationServerEndpoints[IO](
      organizationRepo,
      groupRepo,
      groupPermissionRepo,
      orgMemberRepo,
      auditLogRepo,
      permissionChecks,
      permissionService,
      securityLogic,
      transact,
    ).all

    val orgMemberEndpoints = new OrgMemberServerEndpoints[IO](
      organizationRepo,
      groupRepo,
      orgMemberRepo,
      permissionChecks,
      permissionService,
      securityLogic,
      transact,
    ).all

    val invitationEndpoints = new InvitationServerEndpoints[IO](
      invitationRepo,
      organizationRepo,
      userRepo,
      groupRepo,
      orgMemberRepo,
      passwordAuth,
      emailService,
      permissionChecks,
      permissionService,
      securityLogic,
      transact,
      cfg.email.frontendUrl,
    ).all

    val passwordResetEndpoints = new PasswordResetServerEndpoints[IO](
      passwordResetRepo,
      userRepo,
      passwordAuth,
      emailService,
      refreshTokenService,
      sessionInvalidationRepo,
      transact,
      cfg.email.frontendUrl,
    ).all

    val emailConfirmationEndpoints = new EmailConfirmationServerEndpoints[IO](
      emailConfirmationRepo,
      userRepo,
      emailService,
      securityLogic,
      transact,
      cfg.email.frontendUrl,
    ).all

    val groupEndpoints = new GroupServerEndpoints[IO](
      groupRepo,
      groupPermissionRepo,
      orgMemberRepo,
      permissionChecks,
      permissionService,
      scopeVerifier,
      securityLogic,
      transact,
    ).all

    // Resource endpoints
    val apiKeyEndpoints = new ApiKeyServerEndpoints[IO](
      apiKeyRepo,
      auditLogRepo,
      eventOutboxRepo,
      permissionChecks,
      securityLogic,
      transact,
      (orgId, projectId, envId) =>
        for {
          org     <- organizationRepo.getById(orgId)
          project <- projectRepo.getById(orgId, projectId)
          env     <- environmentRepo.getById(orgId, projectId, envId)
        } yield (org.map(_.data.name), project.map(_.data.name), env.map(_.data.name)),
    )

    val projectEndpoints = new ProjectServerEndpoints[IO](
      projectRepo,
      environmentRepo,
      auditLogRepo,
      eventOutboxRepo,
      apiKeyEndpoints,
      permissionChecks,
      permissionService,
      securityLogic,
      transact,
      orgId => organizationRepo.getById(orgId).map(_.map(_.data.name)),
    ).all

    val environmentEndpoints = new EnvironmentServerEndpoints[IO](
      environmentRepo,
      auditLogRepo,
      eventOutboxRepo,
      apiKeyEndpoints,
      permissionChecks,
      securityLogic,
      transact,
      (orgId, projectId) =>
        for {
          org     <- organizationRepo.getById(orgId)
          project <- projectRepo.getById(orgId, projectId)
        } yield (org.map(_.data.name), project.map(_.data.name)),
    ).all

    val eventDeliveryRepo = EventDeliveryRepoPsql(encryptionService)
    val slackSender       = new SlackIncomingWebhookSender[IO](httpClient, Some(cfg.email.frontendUrl), allowLocalUrls)
    val webhookEndpoints  = new WebhookServerEndpoints[IO](
      eventDestinationRepo,
      eventDeliveryRepo,
      environmentRepo,
      new HttpWebhookEventDeliverySender[IO](httpClient, slackSender, allowLocalUrls),
      permissionChecks,
      securityLogic,
      transact,
      allowLocalUrls = allowLocalUrls,
    ).all

    val slackOAuthServiceOpt = cfg.slack.map(c => SlackOAuthService[IO](httpClient, c))
    val slackEndpoints       = new SlackServerEndpoints[IO](
      eventDestinationRepo,
      environmentRepo,
      slackSender,
      permissionChecks,
      securityLogic,
      transact,
      slackOAuthServiceOpt,
      oauthStateService,
      cfg.slack.map(_.frontendUrl).getOrElse(cfg.email.frontendUrl),
      bindingValue =>
        CookieValueWithMeta.unsafeApply(
          value = bindingValue,
          maxAge = Some(5.minutes.toSeconds),
          domain = refreshTokenConfig.cookieDomain,
          path = Some("/api/v1/slack/oauth"),
          secure = refreshTokenConfig.secure,
          httpOnly = true,
          sameSite = Some(Cookie.SameSite.Lax),
        ),
    ).all

    val featureFlagEndpoints = new FeatureFlagServerEndpoints[IO](
      featureFlagRepo,
      auditLogRepo,
      eventOutboxRepo,
      permissionChecks,
      securityLogic,
      transact,
      (orgId, projectId) =>
        for {
          org     <- organizationRepo.getById(orgId)
          project <- projectRepo.getById(orgId, projectId)
        } yield (org.map(_.data.name), project.map(_.data.name)),
    ).all

    val flagRulesVersionRepo = FlagRulesVersionRepoPsql()

    val flagRulesEndpoints = new FlagRulesServerEndpoints[IO](
      flagRulesRepo,
      featureFlagRepo,
      auditLogRepo,
      flagRulesVersionRepo,
      eventOutboxRepo,
      segmentRepo,
      permissionChecks,
      securityLogic,
      transact,
      (orgId, projectId, envId) =>
        for {
          org     <- organizationRepo.getById(orgId)
          project <- projectRepo.getById(orgId, projectId)
          env     <- environmentRepo.getById(orgId, projectId, envId)
        } yield (org.map(_.data.name), project.map(_.data.name), env.map(_.data.name)),
    ).all

    val flagVersionEndpoints = new FlagVersionServerEndpoints[IO](
      flagRulesVersionRepo,
      flagRulesRepo,
      auditLogRepo,
      eventOutboxRepo,
      permissionChecks,
      securityLogic,
      transact,
      (orgId, projectId, envId) =>
        for {
          org     <- organizationRepo.getById(orgId)
          project <- projectRepo.getById(orgId, projectId)
          env     <- environmentRepo.getById(orgId, projectId, envId)
        } yield (org.map(_.data.name), project.map(_.data.name), env.map(_.data.name)),
      (orgId, projectId, flagId) =>
        featureFlagRepo
          .getById(orgId, projectId, flagId)
          .map(_.map(flag => (flag.data.key.toString, flag.data.name))),
    ).all

    val segmentEndpoints = new SegmentServerEndpoints[IO](
      segmentRepo,
      auditLogRepo,
      eventOutboxRepo,
      permissionChecks,
      securityLogic,
      transact,
      (orgId, projectId) =>
        for {
          org     <- organizationRepo.getById(orgId)
          project <- projectRepo.getById(orgId, projectId)
        } yield (org.map(_.data.name), project.map(_.data.name)),
    ).all

    val contextKeyEndpoints = new ContextKeyServerEndpoints[IO](
      contextKeySuggestionsRepo,
      permissionChecks,
      securityLogic,
      transact,
    ).all

    val sdkTelemetryRepo   = SdkTelemetryRepoPsql()
    val telemetryEndpoints = new TelemetryServerEndpoints[IO](
      sdkTelemetryRepo,
      permissionChecks,
      securityLogic,
      transact,
    ).all

    val usageEndpoints = new UsageServerEndpoints[IO](
      usageMetricsRepoAdmin,
      environmentRepo,
      permissionChecks,
      securityLogic,
      transact,
    ).all

    val apiKeyEndpointsList = apiKeyEndpoints.all

    val auditLogEndpoints = new AuditLogServerEndpoints[IO](
      auditLogRepo,
      permissionChecks,
      securityLogic,
      transact,
    ).all

    // System admin endpoints (cross-org visibility)
    val systemRepo      = SystemRepoPsql()
    val systemEndpoints = new SystemServerEndpoints[IO](
      systemRepo,
      systemAdminRepo,
      userRepo,
      userDeletionService,
      passwordResetRepo,
      securityLogic,
      transact,
      cfg.email.frontendUrl,
    ).all

    // Organization analytics endpoints (org-scoped, permission-gated)
    val orgAnalyticsEndpoints = new OrgAnalyticsServerEndpoints[IO](
      systemRepo,
      permissionChecks,
      securityLogic,
      transact,
    ).all

    // Build info endpoints (version + build time, system admin only)
    val buildInfoEndpoints = new BuildInfoServerEndpoints[IO](systemAdminRepo, securityLogic, transact).all

    // OIDC login endpoints (only in OIDC mode)
    val oidcEndpoints = (cfg.auth.mode, cfg.auth.oidc) match {
      case (AuthMode.Oidc, Some(oidcConfig)) =>
        val discovery    = new OidcDiscovery[IO](httpClient, oidcConfig.issuerUrl)
        val validator    = new JwtValidator[IO](httpClient, oidcConfig, discovery.jwksUri)
        val loginService = new OidcLoginService[IO](httpClient, oidcConfig, discovery, validator, oauthStateService)
        val provisioning = new OidcProvisioning[IO](
          oidcConfig,
          userRepo,
          systemAdminRepo,
          organizationRepo,
          orgMemberRepo,
          groupRepo,
          invitationRepo,
          transact,
        )
        new OidcServerEndpoints[IO](
          oidcConfig,
          loginService,
          provisioning,
          refreshTokenService,
          bindingValue =>
            ResponseCookie(
              name = OidcEndpoints.bindingCookieName,
              content = bindingValue,
              path = Some("/api/v1/auth/oidc"),
              domain = refreshTokenConfig.cookieDomain,
              maxAge = Some(5.minutes.toSeconds),
              secure = refreshTokenConfig.secure,
              httpOnly = true,
              sameSite = Some(SameSite.Lax),
            ),
        ).all
      case (AuthMode.Oidc, None) => sys.error("AUTH_MODE=oidc requires the OIDC_* settings")
      case _                     => Nil
    }

    def isPasswordOnly(se: sttp.tapir.server.ServerEndpoint[?, ?]): Boolean =
      AdminRouteBuilder.isPasswordOnlyPath(se.endpoint.showPathTemplate(showQueryParam = None))

    val allServerEndpoints =
      setupEndpoints ++
        authEndpoints ++
        deviceAuthEndpoints ++
        oidcEndpoints ++
        organizationEndpoints ++
        orgMemberEndpoints ++
        invitationEndpoints ++
        passwordResetEndpoints ++
        emailConfirmationEndpoints ++
        groupEndpoints ++
        projectEndpoints ++
        environmentEndpoints ++
        webhookEndpoints ++
        slackEndpoints ++
        flagRulesEndpoints ++
        flagVersionEndpoints ++
        featureFlagEndpoints ++
        segmentEndpoints ++
        contextKeyEndpoints ++
        telemetryEndpoints ++
        usageEndpoints ++
        apiKeyEndpointsList ++
        auditLogEndpoints ++
        systemEndpoints ++
        orgAnalyticsEndpoints ++
        buildInfoEndpoints

    val enabledEndpoints = cfg.auth.mode match {
      case AuthMode.Simple => allServerEndpoints
      case AuthMode.Oidc   => allServerEndpoints.filterNot(isPasswordOnly)
    }

    // Convert Tapir endpoints to http4s routes with metrics
    Http4sServerInterpreter[IO](serverOptions).toRoutes(enabledEndpoints)
  }
}
