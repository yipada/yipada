package yipada.db

import cats.effect.kernel.{Async, Resource, Sync}
import cats.implicits.catsSyntaxApplicativeId
import cats.syntax.flatMap.*
import cats.syntax.functor.*
import com.zaxxer.hikari.HikariConfig
import org.flywaydb.core.Flyway
import org.typelevel.doobie.hikari.HikariTransactor
import org.typelevel.doobie.util.transactor.Transactor

import java.sql.Connection

object PostgresDatabase {
  private def flywayClean[F[_]: Async](config: HikariConfig): F[Unit] =
    Sync[F].delay {
      Flyway
        .configure()
        .dataSource(config.getJdbcUrl, config.getUsername, config.getPassword)
        .cleanDisabled(false)
        .load()
        .clean()
    }.void

  private def flywayMigration[F[_]: Async](config: HikariConfig): F[Unit] =
    Sync[F].delay {
      Flyway
        .configure()
        .dataSource(config.getJdbcUrl, config.getUsername, config.getPassword)
        .load()
        .migrate()
    }.void

  private def hikariConfig(config: DatabaseConfig): HikariConfig = {
    val hikariConfig = new HikariConfig
    hikariConfig.setDriverClassName(config.driverClassName)
    hikariConfig.setJdbcUrl(config.url)
    hikariConfig.setUsername(config.username)
    hikariConfig.setPassword(config.password.value)
    hikariConfig.setMaximumPoolSize(config.poolSize)
    hikariConfig.setMinimumIdle(config.poolSize)
    hikariConfig.setAutoCommit(false)
    hikariConfig
  }

  private def dbExecute[F[_]: Async](
      config: DatabaseConfig,
      dbProgram: HikariConfig => F[Unit],
  ): Resource[F, Transactor[F]] = {
    val hConfig = hikariConfig(config)
    for {
      _  <- Resource.eval(dbProgram(hConfig))
      xa <- HikariTransactor.fromHikariConfig[F](hConfig)
    } yield xa
  }

  def migrate[F[_]: Async](config: DatabaseConfig): Resource[F, Transactor[F]] =
    dbExecute(config, flywayMigration(_))

  def cleanAndMigrate[F[_]: Async](config: DatabaseConfig): Resource[F, Transactor[F]] =
    dbExecute(config, hc => flywayClean(hc) >> flywayMigration(hc))

  def noOp[F[_]: Async](config: DatabaseConfig): Resource[F, Transactor[F]] =
    dbExecute(config, _ => ().pure[F])

  /**
   * A single dedicated connection, held for as long as the resource is open.
   *
   * Intended for PostgreSQL LISTEN, which is session state and must not be issued on a
   * connection that is shared or recycled. Kept separate from the application pool so the
   * listener can target a direct endpoint while normal traffic stays pooled.
   */
  def dedicatedConnection[F[_]: Async](config: DatabaseConfig): Resource[F, Connection] = {
    val single = hikariConfig(config.copy(poolSize = 1))
    for {
      xa   <- HikariTransactor.fromHikariConfig[F](single)
      conn <- xa.connect(xa.kernel)
    } yield conn
  }
}
