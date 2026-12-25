package yipada.test

import cats.ApplicativeError
import cats.effect.IO
import cats.effect.kernel.Resource
import cats.effect.unsafe.implicits.global
import cats.syntax.applicative.*
import org.scalatest.{BeforeAndAfterAll, BeforeAndAfterEach, Suite}
import org.typelevel.doobie.implicits.*
import org.typelevel.doobie.util.transactor.Transactor
import org.typelevel.doobie.{ConnectionIO, Fragment}
import yipada.core.db.RepositoryError
import yipada.db.{DatabaseConfig, PostgresDatabase}

import scala.compiletime.uninitialized

trait DbTestSuite extends BeforeAndAfterAll with BeforeAndAfterEach {
  this: Suite =>

  protected var transactor: Transactor[IO] = uninitialized

  private var closeDb: IO[Unit] = IO.unit

  protected def createDb(conf: DatabaseConfig): Resource[IO, Transactor[IO]] =
    PostgresDatabase.cleanAndMigrate[IO](conf)

  override def beforeAll(): Unit = {
    val (db, close) = createDb(PostgresItconstants.integrationDbConf).allocated.unsafeRunSync()
    transactor = db
    closeDb = close
  }

  // Without this, the pools stay open for as long as sbt runs and use up PostgreSQL's connections
  override def afterAll(): Unit =
    try closeDb.unsafeRunSync()
    finally super.afterAll()

  // Clean all tables before each test by querying pg_tables
  // Exclude reference/enum tables that are seeded by migrations
  override def beforeEach(): Unit = {
    val truncateAll: ConnectionIO[Unit] = for {
      tables <- sql"""
        SELECT tablename FROM pg_tables
        WHERE schemaname = 'public'
          AND tablename NOT IN ('flyway_schema_history', 'flag_value_types', 'match_types', 'actions')
      """.query[String].to[List]
      _ <-
        if tables.nonEmpty then {
          // Build: TRUNCATE table1, table2, ... RESTART IDENTITY CASCADE
          val tableList = tables.mkString(", ")
          Fragment.const(s"TRUNCATE $tableList RESTART IDENTITY CASCADE").update.run.map(_ => ()) // TODO: .void
        } else org.typelevel.doobie.free.connection.unit
    } yield ()

    truncateAll.transact(transactor).unsafeRunSync()
  }

  def transact[T](dbEffect: ConnectionIO[T]): IO[T] = dbEffect.transact(transactor)

  extension [T](cio: ConnectionIO[Either[String, T]]) {
    def orError: ConnectionIO[T] = cio.flatMap {
      case Left(error)  => ApplicativeError[ConnectionIO, Throwable].raiseError(new Exception(error))
      case Right(value) => value.pure[ConnectionIO]
    }
  }

  extension [T](cio: ConnectionIO[Either[RepositoryError, T]]) {
    def orRepoError: ConnectionIO[T] = cio.flatMap {
      case Left(error)  => ApplicativeError[ConnectionIO, Throwable].raiseError(new Exception(error.userMessage))
      case Right(value) => value.pure[ConnectionIO]
    }
  }
}
