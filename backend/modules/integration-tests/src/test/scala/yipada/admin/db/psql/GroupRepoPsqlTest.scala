package yipada.admin.db.psql

import cats.syntax.option.*
import org.typelevel.doobie.implicits.*
import yipada.admin.model.GroupData
import yipada.core.model.Email

class GroupRepoPsqlTest extends RepoTest {

  val orgRepo       = OrganizationRepoPsql()
  val userRepo      = UserRepoPsql()
  val groupRepo     = GroupRepoPsql()
  val orgMemberRepo = OrgMemberRepoPsql()

  val group1 = GroupData("Developers", "Development team".some)
  val group2 = GroupData("Admins", None)

  // Insert tests

  it should "insert a group" in {
    val test = for {
      oId   <- orgRepo.insert(org1).orError
      gId   <- groupRepo.insert(oId, group1).orError
      group <- groupRepo.getById(oId, gId)
    } yield (gId, group)

    test.transact(transactor).asserting { (_, group) =>
      group shouldBe defined
      group.value.name shouldBe group1.name
      group.value.description shouldBe group1.description
      group.value.isProtected shouldBe false
    }
  }

  it should "insert a protected group" in {
    val test = for {
      oId   <- orgRepo.insert(org1).orError
      gId   <- groupRepo.insert(oId, group1, isProtected = true).orError
      group <- groupRepo.getById(oId, gId)
    } yield group

    test.transact(transactor).asserting { group =>
      group.value.isProtected shouldBe true
    }
  }

  it should "reject duplicate group name in same org" in {
    val test = for {
      oId     <- orgRepo.insert(org1).orError
      result1 <- groupRepo.insert(oId, group1)
      result2 <- groupRepo.insert(oId, group1)
    } yield (result1, result2)

    test.transact(transactor).asserting { (result1, result2) =>
      result1.isRight shouldBe true
      result2.isLeft shouldBe true
      result2.left.value should include("already exists")
    }
  }

  it should "allow same group name in different orgs" in {
    val test = for {
      oId1    <- orgRepo.insert(org1).orError
      oId2    <- orgRepo.insert(org2).orError
      result1 <- groupRepo.insert(oId1, group1)
      result2 <- groupRepo.insert(oId2, group1)
    } yield (result1, result2)

    test.transact(transactor).asserting { (result1, result2) =>
      result1.isRight shouldBe true
      result2.isRight shouldBe true
    }
  }

  // Update tests

  it should "update a group" in {
    val updated = GroupData("Updated Name", "Updated description".some)

    val test = for {
      oId    <- orgRepo.insert(org1).orError
      gId    <- groupRepo.insert(oId, group1).orError
      result <- groupRepo.update(oId, gId, updated)
      group  <- groupRepo.getById(oId, gId)
    } yield (result, group)

    test.transact(transactor).asserting { (result, group) =>
      result shouldBe Right(true)
      group.value.name shouldBe updated.name
      group.value.description shouldBe updated.description
    }
  }

  it should "reject update to duplicate name" in {
    val test = for {
      oId    <- orgRepo.insert(org1).orError
      _      <- groupRepo.insert(oId, group1).orError
      gId2   <- groupRepo.insert(oId, group2).orError
      result <- groupRepo.update(oId, gId2, group1) // Try to rename to existing name
    } yield result

    test.transact(transactor).asserting { result =>
      result.isLeft shouldBe true
    }
  }

  // Delete tests

  it should "delete a group" in {
    val test = for {
      oId     <- orgRepo.insert(org1).orError
      gId     <- groupRepo.insert(oId, group1).orError
      before  <- groupRepo.getById(oId, gId)
      deleted <- groupRepo.delete(oId, gId)
      after   <- groupRepo.getById(oId, gId)
    } yield (before, deleted, after)

    test.transact(transactor).asserting { (before, deleted, after) =>
      before shouldBe defined
      deleted shouldBe true
      after shouldBe empty
    }
  }

  it should "return false when deleting non-existent group" in {
    val test = for {
      oId     <- orgRepo.insert(org1).orError
      deleted <- groupRepo.delete(oId, groupId(999))
    } yield deleted

    test.transact(transactor).asserting { deleted =>
      deleted shouldBe false
    }
  }

  // Query tests

  it should "get group by id" in {
    val test = for {
      oId     <- orgRepo.insert(org1).orError
      gId     <- groupRepo.insert(oId, group1).orError
      group   <- groupRepo.getById(oId, gId)
      missing <- groupRepo.getById(oId, groupId(999))
    } yield (group, missing)

    test.transact(transactor).asserting { (group, missing) =>
      group shouldBe defined
      group.value.name shouldBe group1.name
      missing shouldBe empty
    }
  }

  it should "get group by name" in {
    val test = for {
      oId     <- orgRepo.insert(org1).orError
      _       <- groupRepo.insert(oId, group1).orError
      group   <- groupRepo.getByName(oId, group1.name)
      missing <- groupRepo.getByName(oId, "Unknown")
    } yield (group, missing)

    test.transact(transactor).asserting { (group, missing) =>
      group shouldBe defined
      group.value.name shouldBe group1.name
      missing shouldBe empty
    }
  }

  it should "list groups by org" in {
    val test = for {
      oId1   <- orgRepo.insert(org1).orError
      oId2   <- orgRepo.insert(org2).orError
      _      <- groupRepo.insert(oId1, group1).orError
      _      <- groupRepo.insert(oId1, group2).orError
      _      <- groupRepo.insert(oId2, GroupData("Other Org Group", None)).orError
      groups <- groupRepo.listByOrg(oId1)
    } yield groups

    test.transact(transactor).asserting { groups =>
      groups should have size 2
      groups.map(_.name) should contain allOf (group1.name, group2.name)
    }
  }

  // Membership tests

  it should "add and list members" in {
    val test = for {
      oId     <- orgRepo.insert(org1).orError
      uId     <- userRepo.createPasswordUser(Email.fromStringUnsafe("test@example.com"), "hash", "Test", "User").orError
      gId     <- groupRepo.insert(oId, group1).orError
      _       <- orgMemberRepo.addMember(oId, uId)
      _       <- groupRepo.addMember(oId, gId, uId)
      members <- groupRepo.listMembers(oId, gId)
    } yield members

    test.transact(transactor).asserting { members =>
      members should have size 1
      members.head.email shouldBe "test@example.com"
    }
  }

  it should "handle adding same member twice" in {
    val test = for {
      oId     <- orgRepo.insert(org1).orError
      uId     <- userRepo.createPasswordUser(Email.fromStringUnsafe("test@example.com"), "hash", "Test", "User").orError
      gId     <- groupRepo.insert(oId, group1).orError
      _       <- orgMemberRepo.addMember(oId, uId)
      _       <- groupRepo.addMember(oId, gId, uId)
      _       <- groupRepo.addMember(oId, gId, uId) // Should not throw
      members <- groupRepo.listMembers(oId, gId)
    } yield members

    test.transact(transactor).asserting { members =>
      members should have size 1
    }
  }

  it should "not add users who are not members of the organization" in {
    val test = for {
      oId      <- orgRepo.insert(org1).orError
      otherOrg <- orgRepo.insert(org2).orError
      member   <- userRepo.createPasswordUser(Email.fromStringUnsafe("in@example.com"), "hash", "In", "User").orError
      outsider <- userRepo.createPasswordUser(Email.fromStringUnsafe("out@example.com"), "hash", "Out", "User").orError
      _        <- orgMemberRepo.addMember(oId, member)
      _        <- orgMemberRepo.addMember(otherOrg, outsider)
      gId      <- groupRepo.insert(oId, group1).orError
      _        <- groupRepo.addMember(oId, gId, outsider)
      afterOne <- groupRepo.listMembers(oId, gId)
      added    <- groupRepo.addMembers(oId, gId, List(member, outsider, userId(999)))
      rows     <- sql"SELECT user_id FROM group_members WHERE group_id = ${gId.value: Int}".query[Int].to[List]
    } yield (afterOne, added, rows, member)

    test.transact(transactor).asserting { case (afterOne, added, rows, member) =>
      afterOne shouldBe empty
      added shouldBe 1
      rows shouldBe List(member.value)
    }
  }

  it should "hide and not count group members who are not in the organization" in {
    val test = for {
      oId      <- orgRepo.insert(org1).orError
      outsider <- userRepo.createPasswordUser(Email.fromStringUnsafe("out@example.com"), "hash", "Out", "User").orError
      gId      <- groupRepo.insert(oId, GroupData("Administrators", None)).orError
      _        <-
        sql"INSERT INTO group_members (group_id, user_id, created_at) VALUES (${gId.value: Int}, ${outsider.value: Int}, now())".update.run
      members   <- groupRepo.listMembers(oId, gId)
      paginated <- groupRepo.listMembersPaginated(oId, gId, None, 50, 0)
      admins    <- groupRepo.countOrgAdminGroupMembers(oId)
      count     <- groupRepo.countOrgMembers(oId)
    } yield (members, paginated, admins, count)

    test.transact(transactor).asserting { case (members, paginated, admins, count) =>
      members shouldBe empty
      paginated shouldBe ((Nil, 0))
      admins shouldBe 0
      count shouldBe 0
    }
  }

  it should "remove a member" in {
    val test = for {
      oId <- orgRepo.insert(org1).orError
      uId <- userRepo.createPasswordUser(Email.fromStringUnsafe("test@example.com"), "hash", "Test", "User").orError
      gId <- groupRepo.insert(oId, group1).orError
      _   <- orgMemberRepo.addMember(oId, uId)
      _   <- groupRepo.addMember(oId, gId, uId)
      beforeRemove <- groupRepo.listMembers(oId, gId)
      removed      <- groupRepo.removeMember(oId, gId, uId)
      afterRemove  <- groupRepo.listMembers(oId, gId)
    } yield (beforeRemove, removed, afterRemove)

    test.transact(transactor).asserting { (beforeRemove, removed, afterRemove) =>
      beforeRemove should have size 1
      removed shouldBe true
      afterRemove shouldBe empty
    }
  }

  it should "return false when removing non-existent member" in {
    val test = for {
      oId     <- orgRepo.insert(org1).orError
      gId     <- groupRepo.insert(oId, group1).orError
      removed <- groupRepo.removeMember(oId, gId, userId(999))
    } yield removed

    test.transact(transactor).asserting { removed =>
      removed shouldBe false
    }
  }

  it should "list user groups" in {
    val test = for {
      oId <- orgRepo.insert(org1).orError
      uId <- userRepo.createPasswordUser(Email.fromStringUnsafe("test@example.com"), "hash", "Test", "User").orError
      group1Id <- groupRepo.insert(oId, group1).orError
      group2Id <- groupRepo.insert(oId, group2).orError
      _        <- orgMemberRepo.addMember(oId, uId)
      _        <- groupRepo.addMember(oId, group1Id, uId)
      _        <- groupRepo.addMember(oId, group2Id, uId)
      groups   <- groupRepo.listUserGroups(oId, uId)
    } yield groups

    test.transact(transactor).asserting { groups =>
      groups should have size 2
      groups.map(_.name).toSet shouldBe Set(group1.name, group2.name)
    }
  }

  it should "count org admin group members" in {
    val orgAdminGroup = GroupData("Administrators", None)

    val test = for {
      oId   <- orgRepo.insert(org1).orError
      uId1  <- userRepo.createPasswordUser(Email.fromStringUnsafe("admin1@example.com"), "hash", "Admin", "One").orError
      uId2  <- userRepo.createPasswordUser(Email.fromStringUnsafe("admin2@example.com"), "hash", "Admin", "Two").orError
      gId   <- groupRepo.insert(oId, orgAdminGroup).orError
      _     <- orgMemberRepo.addMember(oId, uId1)
      _     <- groupRepo.addMember(oId, gId, uId1)
      _     <- orgMemberRepo.addMember(oId, uId2)
      _     <- groupRepo.addMember(oId, gId, uId2)
      count <- groupRepo.countOrgAdminGroupMembers(oId)
    } yield count

    test.transact(transactor).asserting { count =>
      count shouldBe 2
    }
  }
}
