package yipada.test

import ciris.Secret
import yipada.db.DatabaseConfig

trait PostgresItconstants {
  val integrationDbConf: DatabaseConfig =
    DatabaseConfig(
      url = s"jdbc:postgresql://localhost:5432/integration_test",
      username = "yipada",
      password = Secret("yipada"),
      poolSize = 2, // Small pool to avoid exhausting connections across test suites
    )
}

object PostgresItconstants extends PostgresItconstants
