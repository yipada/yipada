package yipada.admin.db.psql

import yipada.core.model.Email
import org.typelevel.doobie.implicits.*

import java.time.Instant
import java.time.temporal.ChronoUnit

class PasswordResetRepoPsqlTest extends RepoTest {

  val userRepo          = UserRepoPsql()
  val passwordResetRepo = PasswordResetRepoPsql()

  it should "create a password reset token" in {
    val expiresAt = Instant.now().plus(24, ChronoUnit.HOURS)

    val test = for {
      userId <- userRepo.createPasswordUser(Email.fromStringUnsafe("test@example.com"), "hash", "Test", "User").orError
      creatorId <- userRepo
        .createPasswordUser(Email.fromStringUnsafe("admin@example.com"), "hash", "Admin", "User")
        .orError
      result <- passwordResetRepo.create(userId, creatorId, expiresAt)
      (tokenId, _) = result.value
      token <- passwordResetRepo.getByToken(result.value._2)
    } yield (tokenId, token)

    test.transact(transactor).asserting { (tokenId, token) =>
      token shouldBe defined
      token.value.id shouldBe tokenId
      token.value.usedAt shouldBe None
    }
  }

  it should "get token by token string" in {
    val expiresAt = Instant.now().plus(24, ChronoUnit.HOURS)

    val test = for {
      userId <- userRepo.createPasswordUser(Email.fromStringUnsafe("test@example.com"), "hash", "Test", "User").orError
      result <- passwordResetRepo.create(userId, userId, expiresAt)
      (_, tokenString) = result.value
      found    <- passwordResetRepo.getByToken(tokenString)
      notFound <- passwordResetRepo.getByToken("invalid-token")
    } yield (found, notFound)

    test.transact(transactor).asserting { (found, notFound) =>
      found shouldBe defined
      notFound shouldBe None
    }
  }

  it should "mark token as used" in {
    val expiresAt = Instant.now().plus(24, ChronoUnit.HOURS)

    val test = for {
      userId <- userRepo.createPasswordUser(Email.fromStringUnsafe("test@example.com"), "hash", "Test", "User").orError
      result <- passwordResetRepo.create(userId, userId, expiresAt)
      (tokenId, token) = result.value
      beforeMark <- passwordResetRepo.getByToken(token)
      marked     <- passwordResetRepo.markUsed(tokenId)
      afterMark  <- passwordResetRepo.getByToken(token)
    } yield (beforeMark, marked, afterMark)

    test.transact(transactor).asserting { (beforeMark, marked, afterMark) =>
      beforeMark.value.usedAt shouldBe None
      marked shouldBe true
      afterMark.value.usedAt shouldBe defined
    }
  }

  it should "not mark already used token" in {
    val expiresAt = Instant.now().plus(24, ChronoUnit.HOURS)

    val test = for {
      userId <- userRepo.createPasswordUser(Email.fromStringUnsafe("test@example.com"), "hash", "Test", "User").orError
      result <- passwordResetRepo.create(userId, userId, expiresAt)
      (tokenId, _) = result.value
      firstMark  <- passwordResetRepo.markUsed(tokenId)
      secondMark <- passwordResetRepo.markUsed(tokenId)
    } yield (firstMark, secondMark)

    test.transact(transactor).asserting { (firstMark, secondMark) =>
      firstMark shouldBe true
      secondMark shouldBe false
    }
  }

  it should "invalidate existing tokens when creating new one" in {
    val expiresAt = Instant.now().plus(24, ChronoUnit.HOURS)

    val test = for {
      userId  <- userRepo.createPasswordUser(Email.fromStringUnsafe("test@example.com"), "hash", "Test", "User").orError
      result1 <- passwordResetRepo.create(userId, userId, expiresAt)
      (_, tok1) = result1.value
      before <- passwordResetRepo.getByToken(tok1)
      _      <- passwordResetRepo.create(userId, userId, expiresAt) // Create new token
      after  <- passwordResetRepo.getByToken(tok1)
    } yield (before, after)

    test.transact(transactor).asserting { (before, after) =>
      before.value.usedAt shouldBe None
      after.value.usedAt shouldBe defined // Old token should be invalidated
    }
  }

  it should "delete expired tokens" in {
    val expiredAt = Instant.now().minus(1, ChronoUnit.HOURS)
    val validAt   = Instant.now().plus(24, ChronoUnit.HOURS)

    val test = for {
      userId <- userRepo.createPasswordUser(Email.fromStringUnsafe("test@example.com"), "hash", "Test", "User").orError
      // Create an expired token and a valid one
      expired <- passwordResetRepo.create(userId, userId, expiredAt)
      _       <- passwordResetRepo.create(userId, userId, validAt)
      cutoff = Instant.now()
      deleted <- passwordResetRepo.deleteExpired(cutoff)
      // The expired one should be deleted
      expiredTok <- passwordResetRepo.getByToken(expired.value._2)
    } yield (deleted, expiredTok)

    test.transact(transactor).asserting { (deleted, expiredTok) =>
      deleted should be >= 1
      expiredTok shouldBe None
    }
  }

  it should "identify expired token" in {
    val expiredAt = Instant.now().minus(1, ChronoUnit.HOURS)

    val test = for {
      userId <- userRepo.createPasswordUser(Email.fromStringUnsafe("test@example.com"), "hash", "Test", "User").orError
      result <- passwordResetRepo.create(userId, userId, expiredAt)
      (_, tok) = result.value
      token <- passwordResetRepo.getByToken(tok)
    } yield token

    test.transact(transactor).asserting { token =>
      token shouldBe defined
      token.value.isExpired(Instant.now()) shouldBe true
      token.value.isValid(Instant.now()) shouldBe false
    }
  }

  it should "identify valid token" in {
    val expiresAt = Instant.now().plus(24, ChronoUnit.HOURS)

    val test = for {
      userId <- userRepo.createPasswordUser(Email.fromStringUnsafe("test@example.com"), "hash", "Test", "User").orError
      result <- passwordResetRepo.create(userId, userId, expiresAt)
      (_, tok) = result.value
      token <- passwordResetRepo.getByToken(tok)
    } yield token

    test.transact(transactor).asserting { token =>
      token shouldBe defined
      token.value.isExpired(Instant.now()) shouldBe false
      token.value.isUsed shouldBe false
      token.value.isValid(Instant.now()) shouldBe true
    }
  }
}
