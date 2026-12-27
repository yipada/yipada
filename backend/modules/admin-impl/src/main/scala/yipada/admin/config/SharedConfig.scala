package yipada.admin.config

import ciris.*
import yipada.admin.auth.{AuthMode, OidcConfig, SlackOAuthConfig}
import yipada.admin.email.SmtpConfig
import yipada.config.ConfigDecoders.given
import yipada.config.OptionalEnv.optionalEnv

import scala.concurrent.duration.*

case class AuthConfig(
    mode: AuthMode,
    jwtSecret: Secret[String],
    sessionTtl: FiniteDuration,
    refreshTokenTtl: FiniteDuration,
    secureCookies: Boolean,
    cookieDomain: Option[String],
    oidc: Option[OidcConfig],
)

case class CorsConfig(allowedOrigins: List[String])

case class SentryConfig(enabled: Boolean)

case class EmailConfig(frontendUrl: String)

given authModeDecoder: ConfigDecoder[String, AuthMode] =
  ConfigDecoder.lift { s =>
    s.toLowerCase match {
      case "simple" => Right(AuthMode.Simple)
      case "oidc"   => Right(AuthMode.Oidc)
      case _        => Left(ConfigError(s"Invalid auth mode: $s. Must be 'simple' or 'oidc'."))
    }
  }

object SharedConfig {

  /** Required when AUTH_MODE=oidc. */
  val oidcConfig: ConfigValue[Effect, OidcConfig] =
    for {
      issuer       <- env("OIDC_ISSUER_URL")
      clientId     <- env("OIDC_CLIENT_ID")
      clientSecret <- env("OIDC_CLIENT_SECRET").secret
      redirectUrl  <- env("OIDC_REDIRECT_URL")
      frontendUrl  <- env("FRONTEND_URL").default("http://localhost:5173")
      scopes       <- env("OIDC_SCOPES").default("openid email profile")
      adminEmails  <- env("OIDC_ADMIN_EMAILS").default("")
      defaultOrg   <- optionalEnv("OIDC_DEFAULT_ORG")
      defaultGroup <- optionalEnv("OIDC_DEFAULT_GROUP")
      trustEmail   <- env("OIDC_TRUST_EMAIL").as[Boolean].default(false)
    } yield OidcConfig(
      issuerUrl = issuer,
      clientId = clientId,
      clientSecret = clientSecret.value,
      redirectUrl = redirectUrl,
      frontendUrl = frontendUrl,
      scopes = scopes,
      adminEmails = adminEmails.split(",").map(_.trim.toLowerCase).filter(_.nonEmpty).toSet,
      defaultOrg = defaultOrg,
      defaultGroup = defaultGroup,
      trustEmail = trustEmail,
    )

  val authConfig: ConfigValue[Effect, AuthConfig] =
    for {
      mode            <- env("AUTH_MODE").as[AuthMode].default(AuthMode.Simple)
      jwtSecret       <- env("JWT_SECRET").secret
      sessionTtl      <- env("SESSION_TTL").as[FiniteDuration].default(15.minutes)
      refreshTokenTtl <- env("REFRESH_TOKEN_TTL").as[FiniteDuration].default(7.days)
      secureCookies   <- env("SECURE_COOKIES").as[Boolean].default(true)
      cookieDomain    <- optionalEnv("COOKIE_DOMAIN")
      oidc            <- mode match {
        case AuthMode.Oidc   => oidcConfig.map(Some(_))
        case AuthMode.Simple => ConfigValue.default(Option.empty[OidcConfig])
      }
    } yield AuthConfig(mode, jwtSecret, sessionTtl, refreshTokenTtl, secureCookies, cookieDomain, oidc)

  val corsConfig: ConfigValue[Effect, CorsConfig] =
    env("CORS_ORIGINS")
      .default("http://localhost:5173,http://localhost:3000")
      .map(origins => CorsConfig(origins.split(",").map(_.trim).toList))

  val sentryConfig: ConfigValue[Effect, SentryConfig] =
    optionalEnv("SENTRY_DSN").map(dsn => SentryConfig(enabled = dsn.isDefined))

  val slackOAuthConfig: ConfigValue[Effect, Option[SlackOAuthConfig]] =
    optionalEnv("SLACK_CLIENT_ID").flatMap {
      case None           => ConfigValue.default(None)
      case Some(clientId) =>
        for {
          clientSecret <- env("SLACK_CLIENT_SECRET")
          callbackUrl  <- env("SLACK_CALLBACK_URL")
          frontendUrl  <- env("FRONTEND_URL").default("http://localhost:5173")
        } yield Some(SlackOAuthConfig(clientId, clientSecret, callbackUrl, frontendUrl))
    }

  val smtpConfig: ConfigValue[Effect, Option[SmtpConfig]] =
    optionalEnv("SMTP_HOST").flatMap {
      case None       => ConfigValue.default(None)
      case Some(host) =>
        for {
          port     <- env("SMTP_PORT").as[Int].default(587)
          username <- optionalEnv("SMTP_USERNAME")
          password <- optionalEnv("SMTP_PASSWORD").map(_.map(Secret(_)))
          from     <- env("SMTP_FROM")
          startTls <- env("SMTP_STARTTLS").as[Boolean].default(true)
          ssl      <- env("SMTP_SSL").as[Boolean].default(false)
        } yield Some(SmtpConfig(host, port, username, password, from, startTls, ssl))
    }

  val emailConfig: ConfigValue[Effect, EmailConfig] =
    env("FRONTEND_URL").default("http://localhost:5173").map(EmailConfig(_))
}
