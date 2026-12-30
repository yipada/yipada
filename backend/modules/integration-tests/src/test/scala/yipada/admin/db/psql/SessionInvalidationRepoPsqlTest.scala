package yipada.admin.db.psql

import yipada.core.model.Email
import org.typelevel.doobie.implicits.*

import java.time.Instant
import java.time.temporal.ChronoUnit

class SessionInvalidationRepoPsqlTest extends RepoTest {

  val userRepo                = UserRepoPsql()
  val sessionInvalidationRepo = SessionInvalidationRepoPsql()

  it should "return None when user has no invalidation watermark" in {
    val test = for {
      userId <- userRepo.createPasswordUser(Email.fromStringUnsafe("test@example.com"), "hash", "Test", "User").orError
      invalidBefore <- sessionInvalidationRepo.getInvalidBefore(userId)
    } yield invalidBefore

    test.transact(transactor).asserting { invalidBefore =>
      invalidBefore shouldBe None
    }
  }

  it should "store and update invalidation watermark for a user" in {
    val firstWatermark  = Instant.now().minus(1, ChronoUnit.HOURS).truncatedTo(ChronoUnit.SECONDS)
    val secondWatermark = firstWatermark.plus(30, ChronoUnit.MINUTES)

    val test = for {
      userId <- userRepo.createPasswordUser(Email.fromStringUnsafe("test@example.com"), "hash", "Test", "User").orError
      _      <- sessionInvalidationRepo.invalidateAllForUser(userId, firstWatermark)
      afterFirstUpdate  <- sessionInvalidationRepo.getInvalidBefore(userId)
      _                 <- sessionInvalidationRepo.invalidateAllForUser(userId, secondWatermark)
      afterSecondUpdate <- sessionInvalidationRepo.getInvalidBefore(userId)
    } yield (afterFirstUpdate, afterSecondUpdate)

    test.transact(transactor).asserting { (afterFirstUpdate, afterSecondUpdate) =>
      afterFirstUpdate.value shouldBe firstWatermark
      afterSecondUpdate.value shouldBe secondWatermark
    }
  }
}
