package yipada.admin.db.psql

import yipada.core.model.Email
import org.typelevel.doobie.implicits.*

import java.time.Instant
import java.time.temporal.ChronoUnit

class RefreshTokenRepoPsqlTest extends RepoTest {

  val userRepo         = UserRepoPsql()
  val refreshTokenRepo = RefreshTokenRepoPsql()

  it should "store a refresh token" in {
    val expiresAt = Instant.now().plus(7, ChronoUnit.DAYS)
    val tokenHash = "hashed-token-value-123"

    val test = for {
      userId  <- userRepo.createPasswordUser(Email.fromStringUnsafe("test@example.com"), "hash", "Test", "User").orError
      tokenId <- refreshTokenRepo.store(userId, tokenHash, expiresAt)
    } yield tokenId

    test.transact(transactor).asserting { tokenId =>
      tokenId shouldBe refreshTokenId(1)
    }
  }

  it should "find valid token" in {
    val expiresAt = Instant.now().plus(7, ChronoUnit.DAYS)
    val tokenHash = "hashed-token-value-123"

    val test = for {
      userId  <- userRepo.createPasswordUser(Email.fromStringUnsafe("test@example.com"), "hash", "Test", "User").orError
      tokenId <- refreshTokenRepo.store(userId, tokenHash, expiresAt)
      found   <- refreshTokenRepo.findValid(tokenHash)
    } yield (tokenId, userId, found)

    test.transact(transactor).asserting { (tokenId, userId, found) =>
      found shouldBe defined
      val (foundTokenId, foundUserId) = found.value
      foundTokenId shouldBe tokenId
      foundUserId shouldBe userId
    }
  }

  it should "not find expired token" in {
    val expiredAt = Instant.now().minus(1, ChronoUnit.HOURS)
    val tokenHash = "expired-token-hash"

    val test = for {
      userId <- userRepo.createPasswordUser(Email.fromStringUnsafe("test@example.com"), "hash", "Test", "User").orError
      _      <- refreshTokenRepo.store(userId, tokenHash, expiredAt)
      found  <- refreshTokenRepo.findValid(tokenHash)
    } yield found

    test.transact(transactor).asserting { found =>
      found shouldBe None
    }
  }

  it should "not find revoked token" in {
    val expiresAt = Instant.now().plus(7, ChronoUnit.DAYS)
    val tokenHash = "revoked-token-hash"

    val test = for {
      userId  <- userRepo.createPasswordUser(Email.fromStringUnsafe("test@example.com"), "hash", "Test", "User").orError
      tokenId <- refreshTokenRepo.store(userId, tokenHash, expiresAt)
      before  <- refreshTokenRepo.findValid(tokenHash)
      _       <- refreshTokenRepo.revoke(tokenId)
      after   <- refreshTokenRepo.findValid(tokenHash)
    } yield (before, after)

    test.transact(transactor).asserting { (before, after) =>
      before shouldBe defined
      after shouldBe None
    }
  }

  it should "not find non-existent token" in {
    val test = refreshTokenRepo.findValid("non-existent-token")

    test.transact(transactor).asserting { found =>
      found shouldBe None
    }
  }

  it should "revoke a token" in {
    val expiresAt = Instant.now().plus(7, ChronoUnit.DAYS)
    val tokenHash = "token-to-revoke"

    val test = for {
      userId  <- userRepo.createPasswordUser(Email.fromStringUnsafe("test@example.com"), "hash", "Test", "User").orError
      tokenId <- refreshTokenRepo.store(userId, tokenHash, expiresAt)
      before  <- refreshTokenRepo.findValid(tokenHash)
      revoked <- refreshTokenRepo.revoke(tokenId)
      after   <- refreshTokenRepo.findValid(tokenHash)
    } yield (before, revoked, after)

    test.transact(transactor).asserting { (before, revoked, after) =>
      before shouldBe defined
      revoked shouldBe true
      after shouldBe None
    }
  }

  it should "return false when revoking an already revoked token" in {
    val expiresAt = Instant.now().plus(7, ChronoUnit.DAYS)
    val tokenHash = "token-revoke-twice"

    val test = for {
      userId  <- userRepo.createPasswordUser(Email.fromStringUnsafe("test@example.com"), "hash", "Test", "User").orError
      tokenId <- refreshTokenRepo.store(userId, tokenHash, expiresAt)
      firstRevoke  <- refreshTokenRepo.revoke(tokenId)
      secondRevoke <- refreshTokenRepo.revoke(tokenId)
    } yield (firstRevoke, secondRevoke)

    test.transact(transactor).asserting { (firstRevoke, secondRevoke) =>
      firstRevoke shouldBe true
      secondRevoke shouldBe false
    }
  }

  it should "revoke all tokens for a user" in {
    val expiresAt  = Instant.now().plus(7, ChronoUnit.DAYS)
    val tokenHash1 = "token-1"
    val tokenHash2 = "token-2"

    val test = for {
      userId  <- userRepo.createPasswordUser(Email.fromStringUnsafe("test@example.com"), "hash", "Test", "User").orError
      _       <- refreshTokenRepo.store(userId, tokenHash1, expiresAt)
      _       <- refreshTokenRepo.store(userId, tokenHash2, expiresAt)
      before1 <- refreshTokenRepo.findValid(tokenHash1)
      before2 <- refreshTokenRepo.findValid(tokenHash2)
      _       <- refreshTokenRepo.revokeAllForUser(userId)
      after1  <- refreshTokenRepo.findValid(tokenHash1)
      after2  <- refreshTokenRepo.findValid(tokenHash2)
    } yield (before1, before2, after1, after2)

    test.transact(transactor).asserting { (before1, before2, after1, after2) =>
      before1 shouldBe defined
      before2 shouldBe defined
      after1 shouldBe None
      after2 shouldBe None
    }
  }

  it should "delete all tokens for a user" in {
    val expiresAt = Instant.now().plus(7, ChronoUnit.DAYS)

    def createUser(email: String) =
      userRepo.createPasswordUser(Email.fromStringUnsafe(email), "hash", "Test", "User").orError

    val test = for {
      userId    <- createUser("test@example.com")
      otherUser <- createUser("other@example.com")
      _         <- refreshTokenRepo.store(userId, "token-1", expiresAt)
      revoked   <- refreshTokenRepo.store(userId, "token-2", expiresAt)
      _         <- refreshTokenRepo.revoke(revoked)
      _         <- refreshTokenRepo.store(otherUser, "other-token", expiresAt)
      _         <- refreshTokenRepo.deleteAllForUser(userId)
      active    <- refreshTokenRepo.findByHash("token-1")
      revoked   <- refreshTokenRepo.findByHash("token-2")
      other     <- refreshTokenRepo.findValid("other-token")
    } yield (active, revoked, other)

    test.transact(transactor).asserting { (active, revoked, other) =>
      active shouldBe None
      revoked shouldBe None
      other shouldBe defined
    }
  }

  it should "delete expired tokens" in {
    val expiredAt = Instant.now().minus(1, ChronoUnit.HOURS)
    val validAt   = Instant.now().plus(7, ChronoUnit.DAYS)

    val test = for {
      userId  <- userRepo.createPasswordUser(Email.fromStringUnsafe("test@example.com"), "hash", "Test", "User").orError
      _       <- refreshTokenRepo.store(userId, "expired-token", expiredAt)
      _       <- refreshTokenRepo.store(userId, "valid-token", validAt)
      deleted <- refreshTokenRepo.deleteExpired()
      expired <- refreshTokenRepo.findValid("expired-token")
      valid   <- refreshTokenRepo.findValid("valid-token")
    } yield (deleted, expired, valid)

    test.transact(transactor).asserting { (deleted, expired, valid) =>
      deleted should be >= 1
      expired shouldBe None
      valid shouldBe defined
    }
  }

  it should "delete revoked tokens when deleting expired" in {
    val expiresAt = Instant.now().plus(7, ChronoUnit.DAYS)

    val test = for {
      userId  <- userRepo.createPasswordUser(Email.fromStringUnsafe("test@example.com"), "hash", "Test", "User").orError
      tokenId <- refreshTokenRepo.store(userId, "revoked-token", expiresAt)
      _       <- refreshTokenRepo.revoke(tokenId)
      deleted <- refreshTokenRepo.deleteExpired()
    } yield deleted

    test.transact(transactor).asserting { deleted =>
      deleted should be >= 1
    }
  }
}
