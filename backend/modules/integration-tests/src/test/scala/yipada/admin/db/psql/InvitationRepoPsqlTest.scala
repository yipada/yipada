package yipada.admin.db.psql

import yipada.admin.model.Invitation
import yipada.core.model.Email
import org.scalatest.flatspec.AsyncFlatSpec
import org.typelevel.doobie.implicits.*

import java.time.Instant
import java.time.temporal.ChronoUnit

//noinspection TypeAnnotation
class InvitationRepoPsqlTest extends RepoTest {
  val userRepo = UserRepoPsql()
  val orgRepo  = OrganizationRepoPsql()
  val repo     = InvitationRepoPsql()

  val futureExpiry: Instant = Instant.now().plus(7, ChronoUnit.DAYS)
  val pastExpiry: Instant   = Instant.now().minus(1, ChronoUnit.DAYS)

  it should "create an invitation" in {
    val test = for {
      userId <- userRepo.upsertFromOidc(externalId, user.details.email, user.details.firstName, user.details.lastName)
      orgId  <- orgRepo.insert(org1).orError
      result <- repo.create(orgId, Email.fromStringUnsafe("invited@test.com"), List.empty, userId, futureExpiry)
    } yield result

    test.transact(transactor).asserting { result =>
      result.isRight shouldBe true
      val (resultId, token) = result.toOption.get
      resultId.value should be > 0
      token should not be empty
    }
  }

  it should "reject duplicate invitation for same email in same org" in {
    val test = for {
      userId  <- userRepo.upsertFromOidc(externalId, user.details.email, user.details.firstName, user.details.lastName)
      orgId   <- orgRepo.insert(org1).orError
      result1 <- repo.create(orgId, Email.fromStringUnsafe("invited@test.com"), List.empty, userId, futureExpiry)
      result2 <- repo.create(orgId, Email.fromStringUnsafe("invited@test.com"), List.empty, userId, futureExpiry)
    } yield (result1, result2)

    test.transact(transactor).asserting { case (result1, result2) =>
      result1.isRight shouldBe true
      result2.isLeft shouldBe true
      result2.left.toOption.get should include("already exists")
    }
  }

  it should "replace an accepted or expired invitation for the same email" in {
    val email = Email.fromStringUnsafe("invited@test.com")
    val test  = for {
      userId   <- userRepo.upsertFromOidc(externalId, user.details.email, user.details.firstName, user.details.lastName)
      orgId    <- orgRepo.insert(org1).orError
      otherOrg <- orgRepo.insert(org2).orError
      other    <- repo.create(otherOrg, email, List.empty, userId, pastExpiry).orError
      expired  <- repo.create(orgId, email, List.empty, userId, pastExpiry).orError
      accepted <- repo.create(orgId, email, List.empty, userId, futureExpiry).orError
      _        <- repo.markAccepted(accepted._1, userId)
      pending  <- repo.create(orgId, email, List.empty, userId, futureExpiry).orError
      inOrg    <- repo.listByOrg(orgId)
      inOther  <- repo.listByOrg(otherOrg)
    } yield (expired, other, pending, inOrg, inOther)

    test.transact(transactor).asserting { case (expired, other, pending, inOrg, inOther) =>
      pending._1 should not be expired._1
      inOrg.map(_.id) shouldBe List(pending._1)
      inOrg.head.isAccepted shouldBe false
      inOther.map(_.id) shouldBe List(other._1)
    }
  }

  it should "allow same email in different orgs" in {
    val test = for {
      userId  <- userRepo.upsertFromOidc(externalId, user.details.email, user.details.firstName, user.details.lastName)
      orgId1  <- orgRepo.insert(org1).orError
      orgId2  <- orgRepo.insert(org2).orError
      result1 <- repo.create(orgId1, Email.fromStringUnsafe("invited@test.com"), List.empty, userId, futureExpiry)
      result2 <- repo.create(orgId2, Email.fromStringUnsafe("invited@test.com"), List.empty, userId, futureExpiry)
    } yield (result1, result2)

    test.transact(transactor).asserting { case (result1, result2) =>
      result1.isRight shouldBe true
      result2.isRight shouldBe true
    }
  }

  it should "get invitation by id" in {
    val test = for {
      userId <- userRepo.upsertFromOidc(externalId, user.details.email, user.details.firstName, user.details.lastName)
      orgId  <- orgRepo.insert(org1).orError
      idAndToken <- repo
        .create(orgId, Email.fromStringUnsafe("invited@test.com"), List.empty, userId, futureExpiry)
        .orError
      invitation <- repo.getById(idAndToken._1)
    } yield (idAndToken._1, orgId, userId, invitation)

    test.transact(transactor).asserting { case (id, orgId, userId, invOpt) =>
      val invitation: Invitation = invOpt.get
      invitation.id shouldBe id
      invitation.organizationId shouldBe orgId
      invitation.email.value shouldBe "invited@test.com"
      invitation.invitedBy shouldBe userId
      invitation.acceptedAt shouldBe empty
      invitation.acceptedBy shouldBe empty
    }
  }

  it should "get invitation by token" in {
    val test = for {
      userId <- userRepo.upsertFromOidc(externalId, user.details.email, user.details.firstName, user.details.lastName)
      orgId  <- orgRepo.insert(org1).orError
      idAndToken <- repo
        .create(orgId, Email.fromStringUnsafe("invited@test.com"), List.empty, userId, futureExpiry)
        .orError
      invitation <- repo.getByToken(idAndToken._2)
    } yield (idAndToken._1, invitation)

    test.transact(transactor).asserting { case (id, invOpt) =>
      val invitation: Invitation = invOpt.get
      invitation.id shouldBe id
    }
  }

  it should "return None for invalid token" in
    repo.getByToken("invalid-token").transact(transactor).asserting { invitation =>
      invitation shouldBe empty
    }

  it should "get invitation by email and org" in {
    val test = for {
      userId <- userRepo.upsertFromOidc(externalId, user.details.email, user.details.firstName, user.details.lastName)
      orgId  <- orgRepo.insert(org1).orError
      idAndToken <- repo
        .create(orgId, Email.fromStringUnsafe("Invited@Test.Com"), List.empty, userId, futureExpiry)
        .orError
      invitation <- repo.getByEmailAndOrg(Email.fromStringUnsafe("invited@test.com"), orgId) // case-insensitive
    } yield (idAndToken._1, invitation)

    test.transact(transactor).asserting { case (id, invOpt) =>
      val invitation: Invitation = invOpt.get
      invitation.id shouldBe id
    }
  }

  it should "list invitations by organization" in {
    val test = for {
      userId <- userRepo.upsertFromOidc(externalId, user.details.email, user.details.firstName, user.details.lastName)
      orgId  <- orgRepo.insert(org1).orError
      _      <- repo.create(orgId, Email.fromStringUnsafe("user1@test.com"), List.empty, userId, futureExpiry)
      _      <- repo.create(orgId, Email.fromStringUnsafe("user2@test.com"), List.empty, userId, futureExpiry)
      _      <- repo.create(orgId, Email.fromStringUnsafe("user3@test.com"), List.empty, userId, futureExpiry)
      invitations <- repo.listByOrg(orgId)
    } yield invitations

    test.transact(transactor).asserting { invitations =>
      invitations should have size 3
      invitations.map(_.email.value).toSet shouldBe Set("user1@test.com", "user2@test.com", "user3@test.com")
    }
  }

  it should "list pending invitations by email" in {
    val test = for {
      userId <- userRepo.upsertFromOidc(externalId, user.details.email, user.details.firstName, user.details.lastName)
      _      <- userRepo.upsertFromOidc("ext-2", Email.fromStringUnsafe("user2@test.com"), "User", "Two")
      orgId1 <- orgRepo.insert(org1).orError
      orgId2 <- orgRepo.insert(org2).orError
      _      <- repo.create(orgId1, Email.fromStringUnsafe("invited@test.com"), List.empty, userId, futureExpiry)
      _      <- repo.create(orgId2, Email.fromStringUnsafe("invited@test.com"), List.empty, userId, futureExpiry)
      // Create an expired invitation - should not be included
      _       <- repo.create(orgId1, Email.fromStringUnsafe("expired@test.com"), List.empty, userId, pastExpiry)
      pending <- repo.listPendingByEmail(Email.fromStringUnsafe("invited@test.com"))
    } yield pending

    test.transact(transactor).asserting { pending =>
      pending should have size 2
    }
  }

  it should "mark invitation as accepted" in {
    val test = for {
      userId  <- userRepo.upsertFromOidc(externalId, user.details.email, user.details.firstName, user.details.lastName)
      userId2 <- userRepo.upsertFromOidc("ext-2", Email.fromStringUnsafe("invited@test.com"), "Invited", "User")
      orgId   <- orgRepo.insert(org1).orError
      idAndToken <- repo
        .create(orgId, Email.fromStringUnsafe("invited@test.com"), List.empty, userId, futureExpiry)
        .orError
      accepted   <- repo.markAccepted(idAndToken._1, userId2)
      invitation <- repo.getById(idAndToken._1)
    } yield (accepted, userId2, invitation)

    test.transact(transactor).asserting { case (accepted, userId2, invOpt) =>
      accepted shouldBe true
      val invitation: Invitation = invOpt.get
      invitation.acceptedAt shouldBe defined
      invitation.acceptedBy shouldBe Some(userId2)
      invitation.isAccepted shouldBe true
      invitation.isPending(Instant.now()) shouldBe false
    }
  }

  it should "not mark already accepted invitation" in {
    val test = for {
      userId  <- userRepo.upsertFromOidc(externalId, user.details.email, user.details.firstName, user.details.lastName)
      userId2 <- userRepo.upsertFromOidc("ext-2", Email.fromStringUnsafe("invited@test.com"), "Invited", "User")
      orgId   <- orgRepo.insert(org1).orError
      idAndToken <- repo
        .create(orgId, Email.fromStringUnsafe("invited@test.com"), List.empty, userId, futureExpiry)
        .orError
      _         <- repo.markAccepted(idAndToken._1, userId2)
      accepted2 <- repo.markAccepted(idAndToken._1, userId2)
    } yield accepted2

    test.transact(transactor).asserting { accepted2 =>
      accepted2 shouldBe false
    }
  }

  it should "delete invitation" in {
    val test = for {
      userId <- userRepo.upsertFromOidc(externalId, user.details.email, user.details.firstName, user.details.lastName)
      orgId  <- orgRepo.insert(org1).orError
      idAndToken <- repo
        .create(orgId, Email.fromStringUnsafe("invited@test.com"), List.empty, userId, futureExpiry)
        .orError
      before  <- repo.getById(idAndToken._1)
      deleted <- repo.delete(idAndToken._1)
      after   <- repo.getById(idAndToken._1)
    } yield (before, deleted, after)

    test.transact(transactor).asserting { case (before, deleted, after) =>
      before shouldBe defined
      deleted shouldBe true
      after shouldBe empty
    }
  }

  it should "identify expired invitation" in {
    val test = for {
      userId <- userRepo.upsertFromOidc(externalId, user.details.email, user.details.firstName, user.details.lastName)
      orgId  <- orgRepo.insert(org1).orError
      idAndToken <- repo
        .create(orgId, Email.fromStringUnsafe("invited@test.com"), List.empty, userId, pastExpiry)
        .orError
      invitation <- repo.getById(idAndToken._1)
    } yield invitation

    test.transact(transactor).asserting { invOpt =>
      val invitation: Invitation = invOpt.get
      invitation.isExpired(Instant.now()) shouldBe true
      invitation.isPending(Instant.now()) shouldBe false
    }
  }
}
