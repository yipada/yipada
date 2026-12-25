package yipada.flag.db.psql

import cats.syntax.all.*
import yipada.admin.db.psql.{ApiKeyRepoPsql, EnvironmentRepoPsql, OrganizationRepoPsql, ProjectRepoPsql}
import yipada.core.Crypto
import org.typelevel.doobie.implicits.*

class ApiKeyLookupIndexTest extends RepoTest {

  private val orgRepo     = OrganizationRepoPsql()
  private val projectRepo = ProjectRepoPsql()
  private val envRepo     = EnvironmentRepoPsql()
  private val apiKeysRepo = ApiKeyRepoPsql(testEncryptionService)

  it should "create api_keys_token_hash_idx via migrations" in {
    val check =
      sql"SELECT to_regclass('public.api_keys_token_hash_idx') IS NOT NULL"
        .query[Boolean]
        .unique

    transact(check).asserting(_ shouldBe true)
  }

  it should "use api_keys_token_hash_idx for hash-based auth lookup" in {
    val lookupHash = Crypto.sha256(apiKey1.token)

    val setupAndExplain = for {
      orgId     <- orgRepo.insert(org1).orError
      projectId <- projectRepo.insert(orgId, project1).orRepoError
      envId     <- envRepo.insert(orgId, projectId, env1).orRepoError
      _         <- apiKeysRepo.createInitialKey(orgId, projectId, envId, apiKey1).orError

      // Force the planner away from seq scans so missing index usage is visible.
      planLines <- (sql"SET LOCAL enable_seqscan = off".update.run *>
        sql"""
          EXPLAIN
          SELECT k.environment_id
          FROM api_keys k
          WHERE k.token_hash = $lookupHash
            AND (k.is_primary = true OR (k.valid_until IS NOT NULL AND k.valid_until > now()))
        """.query[String].to[List])
    } yield planLines.mkString("\n")

    transact(setupAndExplain).asserting { plan =>
      plan.toLowerCase.contains("api_keys_token_hash_idx") shouldBe true
    }
  }
}
