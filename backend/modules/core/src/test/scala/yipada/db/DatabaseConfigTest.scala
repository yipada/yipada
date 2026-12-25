package yipada.db

import cats.effect.IO
import cats.effect.unsafe.implicits.global
import org.scalatest.flatspec.AnyFlatSpec
import org.scalatest.matchers.should.Matchers

class DatabaseConfigTest extends AnyFlatSpec with Matchers {

  "DatabaseConfig.parseUrl" should "preserve the query string" in {
    // Regression: the query string used to be dropped, silently discarding sslmode and
    // leaving connections to TLS-requiring endpoints failing the handshake.
    val (_, _, jdbcUrl) =
      DatabaseConfig.parseUrl("postgres://u:p@direct.example.flympg.net:5432/yipada?sslmode=require")

    jdbcUrl shouldBe "jdbc:postgresql://direct.example.flympg.net:5432/yipada?sslmode=require"
  }

  it should "preserve multiple query parameters" in {
    val (_, _, jdbcUrl) =
      DatabaseConfig.parseUrl("postgres://u:p@host:5432/db?sslmode=require&connectTimeout=10")

    jdbcUrl shouldBe "jdbc:postgresql://host:5432/db?sslmode=require&connectTimeout=10"
  }

  it should "not append a bare '?' when there is no query string" in {
    val (_, _, jdbcUrl) = DatabaseConfig.parseUrl("postgres://u:p@host:5432/db")

    jdbcUrl shouldBe "jdbc:postgresql://host:5432/db"
  }

  it should "default to port 5432 when the port is omitted" in {
    val (_, _, jdbcUrl) = DatabaseConfig.parseUrl("postgres://u:p@host/db")

    jdbcUrl shouldBe "jdbc:postgresql://host:5432/db"
  }

  it should "extract username and password" in {
    val (username, password, _) = DatabaseConfig.parseUrl("postgres://yipada:s3cr3t@host:5432/db")

    username shouldBe "yipada"
    password shouldBe "s3cr3t"
  }

  it should "keep a password containing colons intact" in {
    val (username, password, _) = DatabaseConfig.parseUrl("postgres://yipada:a:b:c@host:5432/db")

    username shouldBe "yipada"
    password shouldBe "a:b:c"
  }

  "DatabaseConfig.listenerFromEnv" should "load and request a single connection" in {
    // Also guards the val initialization order: listenerFromEnv refers to fromEnv, so declaring
    // it first would resolve fromEnv to null. Asserting only on poolSize keeps this independent
    // of whether the developer's environment happens to set DATABASE_URL.
    val config = DatabaseConfig.listenerFromEnv.load[IO].unsafeRunSync()

    config.poolSize shouldBe 1
  }
}
