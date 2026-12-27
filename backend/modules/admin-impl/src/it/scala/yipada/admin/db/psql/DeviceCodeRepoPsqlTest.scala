package yipada.admin.db.psql

import org.typelevel.doobie.implicits.*
import yipada.core.model.Email

import java.time.Instant
import java.time.temporal.ChronoUnit

class DeviceCodeRepoPsqlTest extends RepoTest {

  val userRepo = UserRepoPsql()
  val repo     = DeviceCodeRepoPsql()

  private def createUser =
    userRepo.createPasswordUser(Email.fromStringUnsafe("test@example.com"), "hash", "Test", "User").orError

  it should "consume an authorized code only once" in {
    val test = for {
      userId <- createUser
      _      <- repo.create("device-code", "ABCD-1234", Instant.now().plus(15, ChronoUnit.MINUTES))
      _      <- repo.authorize("ABCD-1234", userId)
      first  <- repo.consume("device-code")
      second <- repo.consume("device-code")
      found  <- repo.findByDeviceCode("device-code")
    } yield (first, second, found)

    test.transact(transactor).asserting { (first, second, found) =>
      first shouldBe true
      second shouldBe false
      found shouldBe None
    }
  }

  it should "not consume a code that is not authorized" in {
    val test = for {
      _        <- repo.create("device-code", "ABCD-1234", Instant.now().plus(15, ChronoUnit.MINUTES))
      consumed <- repo.consume("device-code")
      found    <- repo.findByDeviceCode("device-code")
    } yield (consumed, found)

    test.transact(transactor).asserting { (consumed, found) =>
      consumed shouldBe false
      found shouldBe defined
    }
  }
}
