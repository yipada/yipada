package yipada.admin.db.psql

import yipada.core.model.Email
import org.typelevel.doobie.implicits.*

class OrgMemberRepoPsqlTest extends RepoTest {

  val orgRepo       = OrganizationRepoPsql()
  val userRepo      = UserRepoPsql()
  val orgMemberRepo = OrgMemberRepoPsql()

  // addMember / isMember tests

  it should "add a member and confirm membership" in {
    val test = for {
      oId <- orgRepo.insert(org1).orError
      uId <- userRepo.createPasswordUser(Email.fromStringUnsafe("test@example.com"), "hash", "Test", "User").orError
      _   <- orgMemberRepo.addMember(oId, uId)
      isMember <- orgMemberRepo.isMember(oId, uId)
    } yield isMember

    test.transact(transactor).asserting { isMember =>
      isMember shouldBe true
    }
  }

  it should "return false for non-member" in {
    val test = for {
      oId <- orgRepo.insert(org1).orError
      uId <- userRepo.createPasswordUser(Email.fromStringUnsafe("test@example.com"), "hash", "Test", "User").orError
      isMember <- orgMemberRepo.isMember(oId, uId)
    } yield isMember

    test.transact(transactor).asserting { isMember =>
      isMember shouldBe false
    }
  }

  it should "handle adding same member twice (ON CONFLICT DO NOTHING)" in {
    val test = for {
      oId   <- orgRepo.insert(org1).orError
      uId   <- userRepo.createPasswordUser(Email.fromStringUnsafe("test@example.com"), "hash", "Test", "User").orError
      _     <- orgMemberRepo.addMember(oId, uId)
      _     <- orgMemberRepo.addMember(oId, uId) // Should not throw
      count <- orgMemberRepo.countMembers(oId)
    } yield count

    test.transact(transactor).asserting { count =>
      count shouldBe 1
    }
  }

  // removeMember tests

  it should "remove a member" in {
    val test = for {
      oId     <- orgRepo.insert(org1).orError
      uId     <- userRepo.createPasswordUser(Email.fromStringUnsafe("test@example.com"), "hash", "Test", "User").orError
      _       <- orgMemberRepo.addMember(oId, uId)
      removed <- orgMemberRepo.removeMember(oId, uId)
      still   <- orgMemberRepo.isMember(oId, uId)
    } yield (removed, still)

    test.transact(transactor).asserting { (removed, still) =>
      removed shouldBe true
      still shouldBe false
    }
  }

  it should "return false when removing non-existent member" in {
    val test = for {
      oId     <- orgRepo.insert(org1).orError
      removed <- orgMemberRepo.removeMember(oId, userId(999))
    } yield removed

    test.transact(transactor).asserting { removed =>
      removed shouldBe false
    }
  }

  // listByUserId tests

  it should "list orgs by user id" in {
    val test = for {
      oId1 <- orgRepo.insert(org1).orError
      oId2 <- orgRepo.insert(org2).orError
      uId  <- userRepo.createPasswordUser(Email.fromStringUnsafe("test@example.com"), "hash", "Test", "User").orError
      _    <- orgMemberRepo.addMember(oId1, uId)
      _    <- orgMemberRepo.addMember(oId2, uId)
      orgs <- orgMemberRepo.listByUserId(uId)
    } yield (orgs, oId1, oId2)

    test.transact(transactor).asserting { (orgs, oId1, oId2) =>
      orgs should have size 2
      orgs.toSet shouldBe Set(oId1, oId2)
    }
  }

  it should "return empty list for user with no memberships" in {
    val test = for {
      _    <- orgRepo.insert(org1).orError
      uId  <- userRepo.createPasswordUser(Email.fromStringUnsafe("test@example.com"), "hash", "Test", "User").orError
      orgs <- orgMemberRepo.listByUserId(uId)
    } yield orgs

    test.transact(transactor).asserting { orgs =>
      orgs shouldBe empty
    }
  }

  // countMembers tests

  it should "count members in an org" in {
    val test = for {
      oId  <- orgRepo.insert(org1).orError
      uId1 <- userRepo.createPasswordUser(Email.fromStringUnsafe("user1@example.com"), "hash", "User", "One").orError
      uId2 <- userRepo.createPasswordUser(Email.fromStringUnsafe("user2@example.com"), "hash", "User", "Two").orError
      _    <- orgMemberRepo.addMember(oId, uId1)
      _    <- orgMemberRepo.addMember(oId, uId2)
      cnt  <- orgMemberRepo.countMembers(oId)
    } yield cnt

    test.transact(transactor).asserting { cnt =>
      cnt shouldBe 2
    }
  }

  it should "return 0 for org with no members" in {
    val test = for {
      oId <- orgRepo.insert(org1).orError
      cnt <- orgMemberRepo.countMembers(oId)
    } yield cnt

    test.transact(transactor).asserting { cnt =>
      cnt shouldBe 0
    }
  }
}
