package yipada.admin.model

import org.scalatest.flatspec.AnyFlatSpec
import org.scalatest.matchers.should.Matchers
import yipada.core.model.{Email, GroupId, InvitationId, OrgId, UserId}

class InvitationTest extends AnyFlatSpec with Matchers {

  val invitation = Invitation(
    id = InvitationId.applyUnsafe(42),
    organizationId = OrgId.applyUnsafe(1),
    email = Email.fromStringUnsafe("hello@yipada.dev"),
    groupIds = List(GroupId.applyUnsafe(2), GroupId.applyUnsafe(3)),
    token = "token",
    invitedBy = UserId.applyUnsafe(32),
    createdAt = java.time.Instant.now().minusSeconds(3600), // 1 hour ago
    expiresAt = java.time.Instant.now().minusSeconds(1800), // 30 minutes ago
    acceptedAt = None,
    acceptedBy = None,
  )

  it should "show expiration state" in {
    val time = java.time.Instant.now()
    val i    = invitation.copy(expiresAt = time)

    i.isExpired(time) shouldBe false
    i.isExpired(time.plusMillis(1)) shouldBe true
  }

  it should "show accepted state" in {
    val i1 = invitation.copy(acceptedAt = None)
    val i2 = invitation.copy(acceptedAt = Some(java.time.Instant.now()))

    i1.isAccepted shouldBe false
    i2.isAccepted shouldBe true
  }

  it should "show pending state" in {
    val now = java.time.Instant.now()
    val i1  = invitation.copy(expiresAt = now.plusMillis(1), acceptedAt = None)      // not expired, not accepted
    val i2  = invitation.copy(expiresAt = now.minusMillis(1), acceptedAt = None)     // expired, not accepted
    val i3  = invitation.copy(expiresAt = now.plusMillis(1), acceptedAt = Some(now)) // not expired, accepted

    i1.isPending(now) shouldBe true
    i2.isPending(now) shouldBe false
    i3.isPending(now) shouldBe false
  }
}
