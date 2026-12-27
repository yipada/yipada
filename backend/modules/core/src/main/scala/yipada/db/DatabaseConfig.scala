package yipada.db

import ciris.*
import yipada.config.OptionalEnv.optionalEnv

case class DatabaseConfig(
    username: String,
    password: Secret[String],
    url: String,
    driverClassName: String = "org.postgresql.Driver",
    poolSize: Int = 10,
)

object DatabaseConfig {

  /**
   * Parse a postgres:// URL into username, password and a JDBC URL.
   *
   * The query string is preserved: dropping it silently discards connection parameters such as
   * `sslmode=require`, which external managed Postgres endpoints need.
   */
  private[db] def parseUrl(url: String): (String, String, String) = {
    val parsed   = new java.net.URI(url)
    val userInfo = parsed.getUserInfo.split(":", 2)
    val port     = if (parsed.getPort == -1) 5432 else parsed.getPort
    val query    = Option(parsed.getQuery).filter(_.nonEmpty).map("?" + _).getOrElse("")
    val jdbcUrl  = s"jdbc:postgresql://${parsed.getHost}:$port${parsed.getPath}$query"
    (userInfo(0), userInfo(1), jdbcUrl)
  }

  /**
   * Load database config from environment variables.
   * Supports a DATABASE_URL in the common managed-Postgres form (postgres://user:pass@host:port/db)
   * or individual DB_USERNAME, DB_PASSWORD, DB_URL variables.
   */
  val fromEnv: ConfigValue[Effect, DatabaseConfig] =
    optionalEnv("DATABASE_URL").flatMap {
      case Some(url) =>
        // Parse DATABASE_URL: postgres://user:pass@host:port/db?params
        val (username, password, jdbcUrl) = parseUrl(url)
        for {
          poolSize <- env("DB_POOL_SIZE").as[Int].default(10)
        } yield DatabaseConfig(
          username = username,
          password = Secret(password),
          url = jdbcUrl,
          poolSize = poolSize,
        )
      case None =>
        // Fallback for local development
        for {
          username <- env("DB_USERNAME").default("yipada")
          password <- env("DB_PASSWORD").default("yipada").secret
          url      <- env("DB_URL").default("jdbc:postgresql://localhost:5432/yipada")
          poolSize <- env("DB_POOL_SIZE").as[Int].default(10)
        } yield DatabaseConfig(username, password, url, poolSize = poolSize)
    }

  /**
   * Config for the dedicated LISTEN/NOTIFY connection.
   *
   * PostgreSQL LISTEN is session state, so it cannot be issued through a transaction-mode
   * connection pooler: the LISTEN is accepted and notifications are then never delivered.
   * `LISTEN_DATABASE_URL` lets the listener point at a direct (session-mode) endpoint while the
   * rest of the application keeps using the pooled `DATABASE_URL`. Falls back to `DATABASE_URL`
   * when unset, so local development and tests are unaffected.
   *
   * Declared after `fromEnv` because it refers to it.
   */
  val listenerFromEnv: ConfigValue[Effect, DatabaseConfig] =
    optionalEnv("LISTEN_DATABASE_URL").flatMap {
      case Some(url) =>
        val (username, password, jdbcUrl) = parseUrl(url)
        // A single session-mode connection is all the listener needs.
        ConfigValue.default(
          DatabaseConfig(username = username, password = Secret(password), url = jdbcUrl, poolSize = 1)
        )
      case None => fromEnv.map(_.copy(poolSize = 1))
    }
}
