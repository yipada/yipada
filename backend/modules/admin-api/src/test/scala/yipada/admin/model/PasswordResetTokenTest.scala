package yipada.admin.model

import org.scalatest.flatspec.AnyFlatSpec
import org.scalatest.matchers.should.Matchers
import yipada.core.model.{PasswordResetTokenId, UserId}

class PasswordResetTokenTest extends AnyFlatSpec with Matchers {
  val token = PasswordResetToken(
    PasswordResetTokenId.applyUnsafe(12),
    UserId.applyUnsafe(34),
    "reset-token",
    UserId.applyUnsafe(42),
    java.time.Instant.now().minusSeconds(3600), // 1 hour ago
    java.time.Instant.now().plusSeconds(3600),  // in 1 hour
    None,
  )

  it should "show expiration state" in {
    val time = java.time.Instant.now()
    val t    = token.copy(expiresAt = time)

    t.isExpired(time) shouldBe false
    t.isExpired(time.plusMillis(1)) shouldBe true
  }

  it should "show used state" in {
    val t1 = token.copy(usedAt = None)
    val t2 = token.copy(usedAt = Some(java.time.Instant.now()))

    t1.isUsed shouldBe false
    t2.isUsed shouldBe true
  }

  it should "show valid state" in {
    val now = java.time.Instant.now()
    val t1  = token.copy(expiresAt = now.plusMillis(1), usedAt = None)      // not expired, not used
    val t2  = token.copy(expiresAt = now.minusMillis(1), usedAt = None)     // expired, not used
    val t3  = token.copy(expiresAt = now.plusMillis(1), usedAt = Some(now)) // not expired, used

    t1.isValid(now) shouldBe true
    t2.isValid(now) shouldBe false
    t3.isValid(now) shouldBe false
  }
}
