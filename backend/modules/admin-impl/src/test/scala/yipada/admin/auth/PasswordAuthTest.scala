package yipada.admin.auth

import cats.effect.IO
import cats.effect.testing.scalatest.AsyncIOSpec
import org.scalatest.flatspec.AsyncFlatSpec
import org.scalatest.matchers.should.Matchers

class PasswordAuthTest extends AsyncFlatSpec with AsyncIOSpec with Matchers {

  private val passwordAuth = PasswordAuth[IO]

  // ==================== hashPassword tests ====================

  "hashPassword" should "return a non-empty hash" in
    passwordAuth.hashPassword("password123").asserting { hash =>
      hash should not be empty
    }

  it should "return a BCrypt-formatted hash" in
    passwordAuth.hashPassword("password123").asserting { hash =>
      // BCrypt hashes start with $2a$, $2b$, or $2y$ followed by cost factor
      hash should startWith("$2")
      hash should include("$")
    }

  it should "return different hashes for the same password (due to salt)" in {
    for {
      hash1 <- passwordAuth.hashPassword("password123")
      hash2 <- passwordAuth.hashPassword("password123")
    } yield hash1 should not equal hash2
  }

  it should "handle empty password" in
    passwordAuth.hashPassword("").asserting { hash =>
      hash should not be empty
    }

  it should "handle special characters in password" in
    passwordAuth.hashPassword("p@$$w0rd!#%&*()").asserting { hash =>
      hash should not be empty
    }

  it should "handle unicode characters in password" in
    passwordAuth.hashPassword("password\u00e9\u00e8\u00ea").asserting { hash =>
      hash should not be empty
    }

  // ==================== checkPassword tests ====================

  "checkPassword" should "return true for correct password/hash pair" in {
    for {
      hash   <- passwordAuth.hashPassword("correct-password")
      result <- passwordAuth.checkPassword("correct-password", hash)
    } yield result shouldBe true
  }

  it should "return false for incorrect password" in {
    for {
      hash   <- passwordAuth.hashPassword("correct-password")
      result <- passwordAuth.checkPassword("wrong-password", hash)
    } yield result shouldBe false
  }

  it should "return false for empty password when hash is not empty" in {
    for {
      hash   <- passwordAuth.hashPassword("some-password")
      result <- passwordAuth.checkPassword("", hash)
    } yield result shouldBe false
  }

  it should "verify password with special characters" in {
    val specialPassword = "p@$$w0rd!#%&*()"
    for {
      hash   <- passwordAuth.hashPassword(specialPassword)
      result <- passwordAuth.checkPassword(specialPassword, hash)
    } yield result shouldBe true
  }

  it should "verify password with unicode characters" in {
    val unicodePassword = "password\u00e9\u00e8\u00ea\u4e2d\u6587"
    for {
      hash   <- passwordAuth.hashPassword(unicodePassword)
      result <- passwordAuth.checkPassword(unicodePassword, hash)
    } yield result shouldBe true
  }

  it should "be case-sensitive" in {
    for {
      hash    <- passwordAuth.hashPassword("Password123")
      result1 <- passwordAuth.checkPassword("Password123", hash)
      result2 <- passwordAuth.checkPassword("password123", hash)
      result3 <- passwordAuth.checkPassword("PASSWORD123", hash)
    } yield {
      result1 shouldBe true
      result2 shouldBe false
      result3 shouldBe false
    }
  }

  // ==================== Round-trip tests ====================

  "round-trip" should "hash and verify minimum length password" in {
    val minPassword = "12345678" // 8 characters
    for {
      hash   <- passwordAuth.hashPassword(minPassword)
      result <- passwordAuth.checkPassword(minPassword, hash)
    } yield result shouldBe true
  }

  it should "hash and verify maximum length password for BCrypt (72 bytes)" in {
    // BCrypt truncates passwords at 72 bytes
    val maxPassword = "a" * 72
    for {
      hash   <- passwordAuth.hashPassword(maxPassword)
      result <- passwordAuth.checkPassword(maxPassword, hash)
    } yield result shouldBe true
  }

  it should "verify that BCrypt truncates passwords longer than 72 bytes" in {
    // BCrypt only considers the first 72 bytes
    val longPassword     = "a" * 100
    val truncatedVersion = "a" * 72 + "b" * 28 // Different after 72 chars
    for {
      hash   <- passwordAuth.hashPassword(longPassword)
      result <- passwordAuth.checkPassword(truncatedVersion, hash)
    } yield
      // Both should match because BCrypt only looks at first 72 bytes
      result shouldBe true
  }
}
