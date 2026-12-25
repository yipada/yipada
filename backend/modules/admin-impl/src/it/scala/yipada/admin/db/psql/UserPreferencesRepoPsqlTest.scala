package yipada.admin.db.psql

import yipada.admin.model.Theme
import yipada.core.model.Email
import org.typelevel.doobie.implicits.*

class UserPreferencesRepoPsqlTest extends RepoTest {

  val userRepo            = UserRepoPsql()
  val userPreferencesRepo = UserPreferencesRepoPsql()

  it should "get preferences for user with none set" in {
    val test = for {
      userId <- userRepo.createPasswordUser(Email.fromStringUnsafe("test@example.com"), "hash", "Test", "User").orError
      prefs  <- userPreferencesRepo.get(userId)
    } yield prefs

    test.transact(transactor).asserting { prefs =>
      prefs shouldBe None
    }
  }

  it should "upsert and get preferences" in {
    val test = for {
      uid   <- userRepo.createPasswordUser(Email.fromStringUnsafe("test@example.com"), "hash", "Test", "User").orError
      _     <- userPreferencesRepo.upsert(uid, Theme.Dark)
      prefs <- userPreferencesRepo.get(uid)
    } yield (uid, prefs)

    test.transact(transactor).asserting { case (uid, prefs) =>
      prefs shouldBe defined
      prefs.value.userId shouldBe uid
      prefs.value.theme shouldBe Theme.Dark
    }
  }

  it should "update existing preferences" in {
    val test = for {
      userId <- userRepo.createPasswordUser(Email.fromStringUnsafe("test@example.com"), "hash", "Test", "User").orError
      _      <- userPreferencesRepo.upsert(userId, Theme.Light)
      before <- userPreferencesRepo.get(userId)
      _      <- userPreferencesRepo.upsert(userId, Theme.Dark)
      after  <- userPreferencesRepo.get(userId)
    } yield (before, after)

    test.transact(transactor).asserting { (before, after) =>
      before.value.theme shouldBe Theme.Light
      after.value.theme shouldBe Theme.Dark
    }
  }

  it should "handle multiple users with different preferences" in {
    val test = for {
      userId1 <- userRepo.createPasswordUser(Email.fromStringUnsafe("user1@example.com"), "hash", "User", "One").orError
      userId2 <- userRepo.createPasswordUser(Email.fromStringUnsafe("user2@example.com"), "hash", "User", "Two").orError
      _       <- userPreferencesRepo.upsert(userId1, Theme.Dark)
      _       <- userPreferencesRepo.upsert(userId2, Theme.Light)
      prefs1  <- userPreferencesRepo.get(userId1)
      prefs2  <- userPreferencesRepo.get(userId2)
    } yield (prefs1, prefs2)

    test.transact(transactor).asserting { (prefs1, prefs2) =>
      prefs1.value.theme shouldBe Theme.Dark
      prefs2.value.theme shouldBe Theme.Light
    }
  }
}
