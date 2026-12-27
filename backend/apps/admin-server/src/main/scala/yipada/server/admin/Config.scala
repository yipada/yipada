package yipada.server.admin

import ciris.*
import com.comcast.ip4s.*
import yipada.admin.auth.SlackOAuthConfig
import yipada.admin.config.*
import yipada.admin.email.SmtpConfig
import yipada.config.ConfigDecoders.given
import yipada.config.ServerConfig
import yipada.db.DatabaseConfig
import yipada.http.RateLimitConfig

import scala.concurrent.duration.*

case class EventDeliveryConfig(
    enabled: Boolean,
    fanoutPollInterval: FiniteDuration,
    deliveryPollInterval: FiniteDuration,
    fanoutBatchSize: Int,
    deliveryBatchSize: Int,
    deliveryLeaseSeconds: Int,
    deliveryMaxParallelism: Int,
)

case class AdminServerConfig(
    server: ServerConfig,
    database: DatabaseConfig,
    auth: AuthConfig,
    cors: CorsConfig,
    sentry: SentryConfig,
    email: EmailConfig,
    rateLimit: RateLimitConfig,
    events: EventDeliveryConfig,
    webhooksAllowLocalUrls: Boolean,
    slack: Option[SlackOAuthConfig],
    encryptionKey: String,
    smtp: Option[SmtpConfig],
)

object Config {

  val rateLimitConfig: ConfigValue[Effect, RateLimitConfig] =
    for {
      enabled     <- env("RATE_LIMIT_ENABLED").as[Boolean].default(true)
      adminMax    <- env("RATE_LIMIT_ADMIN_MAX_TOKENS").as[Int].default(30)
      adminRefill <- env("RATE_LIMIT_ADMIN_REFILL_RATE").as[Int].default(30)
    } yield RateLimitConfig(
      enabled = enabled,
      adminMaxTokens = adminMax,
      adminRefillRate = adminRefill,
    )

  val eventDeliveryConfig: ConfigValue[Effect, EventDeliveryConfig] =
    for {
      enabled              <- env("EVENTS_ENABLED").as[Boolean].default(true)
      fanoutPollInterval   <- env("EVENTS_FANOUT_POLL_INTERVAL").as[FiniteDuration].default(1.second)
      deliveryPollInterval <- env("EVENTS_DELIVERY_POLL_INTERVAL").as[FiniteDuration].default(1.second)
      fanoutBatchSize      <- env("EVENTS_FANOUT_BATCH_SIZE").as[Int].default(100)
      deliveryBatchSize    <- env("EVENTS_DELIVERY_BATCH_SIZE").as[Int].default(100)
      deliveryLeaseSecs    <- env("EVENTS_DELIVERY_LEASE_SECONDS").as[Int].default(60)
      deliveryParallelism  <- env("EVENTS_DELIVERY_MAX_PARALLELISM").as[Int].default(8)
    } yield EventDeliveryConfig(
      enabled = enabled,
      fanoutPollInterval = fanoutPollInterval,
      deliveryPollInterval = deliveryPollInterval,
      fanoutBatchSize = fanoutBatchSize,
      deliveryBatchSize = deliveryBatchSize,
      deliveryLeaseSeconds = deliveryLeaseSecs,
      deliveryMaxParallelism = math.max(1, deliveryParallelism),
    )

  val appConfig: ConfigValue[Effect, AdminServerConfig] =
    for {
      server                 <- ServerConfig.fromEnv(port"8080")
      database               <- DatabaseConfig.fromEnv
      auth                   <- SharedConfig.authConfig
      cors                   <- SharedConfig.corsConfig
      sentry                 <- SharedConfig.sentryConfig
      email                  <- SharedConfig.emailConfig
      rateLimit              <- rateLimitConfig
      events                 <- eventDeliveryConfig
      webhooksAllowLocalUrls <- env("WEBHOOKS_ALLOW_LOCAL_URLS").as[Boolean].default(false)
      slack                  <- SharedConfig.slackOAuthConfig
      encryptionKey          <- env("ENCRYPTION_KEY").as[String]
      smtp                   <- SharedConfig.smtpConfig
    } yield AdminServerConfig(
      server,
      database,
      auth,
      cors,
      sentry,
      email,
      rateLimit,
      events,
      webhooksAllowLocalUrls,
      slack,
      encryptionKey,
      smtp,
    )
}
