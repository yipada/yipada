package yipada.admin.db.psql

import yipada.admin.model.{GroupData, OrganizationData}
import yipada.core.model.Email
import org.scalatest.flatspec.AsyncFlatSpec
import org.typelevel.doobie.implicits.*

//noinspection TypeAnnotation
class OrganizationRepoPsqlTest extends RepoTest {
  val userRepo = UserRepoPsql()
  val repo     = OrganizationRepoPsql()

  it should "insert an organization" in
    repo.insert(org1).transact(transactor).asserting { result =>
      result shouldBe Right(orgId(1))
    }

  it should "update an organization" in {
    val updated = OrganizationData("Updated Name")

    val test = for {
      id     <- repo.insert(org1).orError
      _      <- repo.update(id, updated).orError
      result <- repo.getById(id)
    } yield result

    test.transact(transactor).asserting { org =>
      org.get.data.name shouldBe "Updated Name"
    }
  }

  it should "get organization by id" in {
    val test = for {
      id  <- repo.insert(org1).orError
      org <- repo.getById(id)
    } yield (id, org)

    test.transact(transactor).asserting { case (id, org) =>
      org shouldBe defined
      org.get.id shouldBe id
      org.get.data shouldBe org1
    }
  }

  it should "list all organizations" in {
    val test = for {
      _    <- repo.insert(org1).orError
      _    <- repo.insert(org2).orError
      orgs <- repo.list
    } yield orgs

    test.transact(transactor).asserting { orgs =>
      orgs should have size 2
    }
  }

  it should "list organizations by ids" in {
    val test = for {
      id1  <- repo.insert(org1).orError
      id2  <- repo.insert(org2).orError
      orgs <- repo.listByIds(List(id1))
    } yield (id2, orgs)

    test.transact(transactor).asserting { case (_, orgs) =>
      orgs should have size 1
      orgs.head.data shouldBe org1
    }
  }

  it should "delete an organization" in {
    val test = for {
      id      <- repo.insert(org1).orError
      before  <- repo.getById(id)
      deleted <- repo.delete(id)
      after   <- repo.getById(id)
    } yield (before, deleted, after)

    test.transact(transactor).asserting { case (before, deleted, after) =>
      before shouldBe defined
      deleted shouldBe true
      after shouldBe empty
    }
  }

  it should "list organizations by user id" in {
    val groupRepo     = GroupRepoPsql()
    val orgMemberRepo = OrgMemberRepoPsql()

    val test = for {
      userId <- userRepo.createPasswordUser(Email.fromStringUnsafe("test@example.com"), "hash", "Test", "User").orError
      oId1   <- repo.insert(org1).orError
      _      <- repo.insert(org2).orError
      // User has access to org1 via org membership + group membership
      _       <- orgMemberRepo.addMember(oId1, userId)
      groupId <- groupRepo.insert(oId1, GroupData("Test Group", None)).orError
      _       <- groupRepo.addMember(oId1, groupId, userId)
      orgs    <- repo.listByUserId(userId)
    } yield (oId1, orgs)

    test.transact(transactor).asserting { case (oId1, orgs) =>
      orgs should have size 1
      orgs.head.id shouldBe oId1
    }
  }

  it should "list members with groups" in {
    val groupRepo     = GroupRepoPsql()
    val orgMemberRepo = OrgMemberRepoPsql()

    val test = for {
      oId    <- repo.insert(org1).orError
      userId <- userRepo.createPasswordUser(Email.fromStringUnsafe("test@example.com"), "hash", "Test", "User").orError
      _      <- orgMemberRepo.addMember(oId, userId)
      group1Id <- groupRepo.insert(oId, GroupData("Developers", None)).orError
      group2Id <- groupRepo.insert(oId, GroupData("Admins", None)).orError
      _        <- groupRepo.addMember(oId, group1Id, userId)
      _        <- groupRepo.addMember(oId, group2Id, userId)
      members  <- repo.listMembersWithGroups(oId)
    } yield members

    test.transact(transactor).asserting { members =>
      members should have size 1
      val member = members.head
      member.email shouldBe "test@example.com"
      member.groups should have size 2
      member.groups.map(_.name).toSet shouldBe Set("Developers", "Admins")
    }
  }
}
