package yipada.admin.db.psql

import cats.effect.IO
import cats.syntax.all.*
import io.circe.Json
import io.circe.parser.parse
import org.typelevel.doobie.*
import org.typelevel.doobie.implicits.*
import org.typelevel.doobie.postgres.PHC
import org.typelevel.doobie.util.transactor.Transactor
import yipada.core.model.Email

import scala.concurrent.duration.*

//noinspection TypeAnnotation
class FlagChangeNotificationsPsqlTest extends RepoTest {

  val orgRepo       = OrganizationRepoPsql()
  val projectRepo   = ProjectRepoPsql()
  val envRepo       = EnvironmentRepoPsql()
  val userRepo      = UserRepoPsql()
  val flagRepo      = FeatureFlagRepoPsql()
  val flagRulesRepo = FlagRulesRepoPsql()
  val apiKeyRepo    = ApiKeyRepoPsql(testEncryptionService)

  case class SetupResult(orgId: Int, projectId: Int, envId: Int, flagId: Int, userId: Int)

  private def setupProjectWithFlag: ConnectionIO[SetupResult] =
    for {
      oId    <- orgRepo.insert(org1).orError
      pId    <- projectRepo.insert(oId, project1).orRepoError
      eId    <- envRepo.insert(oId, pId, env1).orRepoError
      flagId <- flagRepo.insert(oId, pId, flag1).orRepoError
      uId    <- userRepo
        .createPasswordUser(Email.fromStringUnsafe("notify-test@example.com"), "hash", "Notify", "Test")
        .orError
    } yield SetupResult(oId.value, pId.value, eId.value, flagId.value, uId.value)

  private def captureFlagChangePayloads(action: IO[Unit]): IO[List[Json]] = {
    val xa = transactor
    xa.connect(xa.kernel).use { conn =>
      val listenerXa = Transactor.fromConnection[IO](conn, logHandler = None)

      val listen: IO[Unit] =
        Fragment.const("LISTEN flag_change").update.run.void.transact(listenerXa)

      val drainRaw: IO[List[String]] =
        PHC.pgGetNotifications.transact(listenerXa).map(_.map(_.getParameter))

      for {
        _    <- listen
        _    <- drainRaw // clear stale notifications before action
        _    <- action
        _    <- IO.sleep(150.millis)
        _    <- sql"SELECT 1".query[Int].unique.transact(listenerXa).void
        raw  <- drainRaw
        json <- raw.traverse(p => IO.fromEither(parse(p)))
      } yield json
    }
  }

  private def captureFrom(action: ConnectionIO[Unit]): IO[List[Json]] =
    captureFlagChangePayloads(action.transact(transactor))

  private def hasEvent(payload: Json, eventType: String, environmentId: Int): Boolean = {
    val c = payload.hcursor
    c.get[String]("eventType").toOption.contains(eventType) &&
    c.get[Int]("environmentId").toOption.contains(environmentId)
  }

  it should "emit config-updated notification on feature flag soft delete" in {
    val test = for {
      ids      <- setupProjectWithFlag.transact(transactor)
      payloads <- captureFrom(
        flagRepo
          .delete(orgId(ids.orgId), projectId(ids.projectId), featureFlagId(ids.flagId), userId(ids.userId))
          .void
      )
    } yield (ids, payloads)

    test.asserting { (ids, payloads) =>
      payloads.exists(p => hasEvent(p, "config-updated", ids.envId)) shouldBe true
      payloads.exists(_.hcursor.get[String]("reason").toOption.contains("feature-flag-modified")) shouldBe true
    }
  }

  it should "emit config-updated notification on feature flag restore" in {
    val test = for {
      ids <- setupProjectWithFlag.transact(transactor)
      _   <- flagRepo
        .delete(orgId(ids.orgId), projectId(ids.projectId), featureFlagId(ids.flagId), userId(ids.userId))
        .transact(transactor)
      payloads <- captureFrom(
        flagRepo
          .restore(orgId(ids.orgId), projectId(ids.projectId), featureFlagId(ids.flagId))
          .orRepoError
          .void
      )
    } yield (ids, payloads)

    test.asserting { (ids, payloads) =>
      payloads.exists(p => hasEvent(p, "config-updated", ids.envId)) shouldBe true
      payloads.exists(_.hcursor.get[String]("reason").toOption.contains("feature-flag-modified")) shouldBe true
    }
  }

  it should "emit flag-updated notification when flag_values row is deleted" in {
    val test = for {
      ids <- setupProjectWithFlag.transact(transactor)
      _   <- flagRulesRepo
        .upsert(
          orgId(ids.orgId),
          projectId(ids.projectId),
          envId(ids.envId),
          featureFlagId(ids.flagId),
          flagRules1,
        )
        .transact(transactor)
      payloads <- captureFrom(
        sql"""
          DELETE FROM flag_values
          WHERE feature_flag_id = ${ids.flagId}
            AND environment_id = ${ids.envId}
        """.update.run.void
      )
    } yield (ids, payloads)

    test.asserting { (ids, payloads) =>
      payloads.exists(p => hasEvent(p, "flag-updated", ids.envId)) shouldBe true
    }
  }

  it should "emit api-key-rotated notification with null validUntil when api key row is deleted" in {
    val test = for {
      ids <- setupProjectWithFlag.transact(transactor)
      _   <- apiKeyRepo
        .createInitialKey(orgId(ids.orgId), projectId(ids.projectId), envId(ids.envId), apiKey1)
        .transact(transactor)
      payloads <- captureFrom(
        sql"""
          DELETE FROM api_keys
          WHERE environment_id = ${ids.envId}
            AND token_prefix = ${apiKey1.tokenPrefix}
        """.update.run.void
      )
    } yield (ids, payloads)

    test.asserting { (ids, payloads) =>
      val matching = payloads.filter(p => hasEvent(p, "api-key-rotated", ids.envId))
      matching.nonEmpty shouldBe true
      matching.exists(_.hcursor.downField("validUntil").focus.contains(Json.Null)) shouldBe true
    }
  }
}
