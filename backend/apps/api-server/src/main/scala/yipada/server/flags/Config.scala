package yipada.server.flags

import ciris.*
import com.comcast.ip4s.*
import yipada.config.OptionalEnv.optionalEnv
import yipada.config.ServerConfig
import yipada.db.DatabaseConfig
import yipada.http.RateLimitConfig

case class SentryConfig(enabled: Boolean)

case class FlagServerConfig(
    server: ServerConfig,
    database: DatabaseConfig,
    // Dedicated connection for PostgreSQL LISTEN; see DatabaseConfig.listenerFromEnv.
    listenDatabase: DatabaseConfig,
    sentry: SentryConfig,
    rateLimit: RateLimitConfig,
)

object Config {

  val sentryConfig: ConfigValue[Effect, SentryConfig] =
    optionalEnv("SENTRY_DSN").map(dsn => SentryConfig(enabled = dsn.isDefined))

  val rateLimitConfig: ConfigValue[Effect, RateLimitConfig] =
    for {
      enabled    <- env("RATE_LIMIT_ENABLED").as[Boolean].default(true)
      flagMax    <- env("RATE_LIMIT_FLAG_MAX_TOKENS").as[Int].default(100)
      flagRefill <- env("RATE_LIMIT_FLAG_REFILL_RATE").as[Int].default(100)
    } yield RateLimitConfig(
      enabled = enabled,
      flagEvalMaxTokens = flagMax,
      flagEvalRefillRate = flagRefill,
    )

  val appConfig: ConfigValue[Effect, FlagServerConfig] =
    for {
      server         <- ServerConfig.fromEnv(port"8081")
      database       <- DatabaseConfig.fromEnv
      listenDatabase <- DatabaseConfig.listenerFromEnv
      sentry         <- sentryConfig
      rateLimit      <- rateLimitConfig
    } yield FlagServerConfig(server, database, listenDatabase, sentry, rateLimit)
}
