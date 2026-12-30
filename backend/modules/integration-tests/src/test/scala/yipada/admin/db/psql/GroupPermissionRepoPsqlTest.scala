package yipada.admin.db.psql

import cats.syntax.option.*
import org.typelevel.doobie.implicits.*
import yipada.admin.auth.{Action, PermissionScope}
import yipada.admin.model.GroupData
import yipada.core.model.Email

class GroupPermissionRepoPsqlTest extends RepoTest {

  val orgRepo        = OrganizationRepoPsql()
  val projectRepo    = ProjectRepoPsql()
  val envRepo        = EnvironmentRepoPsql()
  val userRepo       = UserRepoPsql()
  val groupRepo      = GroupRepoPsql()
  val orgMemberRepo  = OrgMemberRepoPsql()
  val permissionRepo = GroupPermissionRepoPsql()

  val group1 = GroupData("Developers", "Development team".some)

  // Assign/Remove action tests

  it should "assign and list actions at org scope" in {
    val test = for {
      oId     <- orgRepo.insert(org1).orError
      gId     <- groupRepo.insert(oId, group1).orError
      _       <- permissionRepo.assignAction(oId, gId, Action.Org.Read, PermissionScope.Organization(oId))
      _       <- permissionRepo.assignAction(oId, gId, Action.Org.Manage, PermissionScope.Organization(oId))
      actions <- permissionRepo.listGroupActions(oId, gId)
    } yield actions

    test.transact(transactor).asserting { actions =>
      actions should have size 2
      actions.map(_._1).toSet shouldBe Set(Action.Org.Read, Action.Org.Manage)
      all(actions.map(_._2)) shouldBe a[PermissionScope.Organization]
    }
  }

  it should "assign and list actions at project scope" in {
    val test = for {
      oId       <- orgRepo.insert(org1).orError
      projectId <- projectRepo.insert(oId, project1).orRepoError
      gId       <- groupRepo.insert(oId, group1).orError
      scope = PermissionScope.Project(oId, projectId)
      _       <- permissionRepo.assignAction(oId, gId, Action.Project.Read, scope)
      _       <- permissionRepo.assignAction(oId, gId, Action.Project.FlagManage, scope)
      actions <- permissionRepo.listGroupActions(oId, gId)
    } yield (projectId, actions)

    test.transact(transactor).asserting { (projectId, actions) =>
      actions should have size 2
      actions.map(_._1).toSet shouldBe Set(Action.Project.Read, Action.Project.FlagManage)
      all(actions.map(_._2)) shouldBe a[PermissionScope.Project]
      actions.collect { case (_, PermissionScope.Project(_, pid)) => pid }.toSet shouldBe Set(projectId)
    }
  }

  it should "assign and list actions at environment scope" in {
    val test = for {
      oId       <- orgRepo.insert(org1).orError
      projectId <- projectRepo.insert(oId, project1).orRepoError
      eId       <- envRepo.insert(oId, projectId, env1).orRepoError
      gId       <- groupRepo.insert(oId, group1).orError
      scope = PermissionScope.Environment(oId, projectId, eId)
      _       <- permissionRepo.assignAction(oId, gId, Action.Env.Manage, scope)
      actions <- permissionRepo.listGroupActions(oId, gId)
    } yield (eId, actions)

    test.transact(transactor).asserting { (eId, actions) =>
      actions should have size 1
      val (action, scope) = actions.head
      action shouldBe Action.Env.Manage
      scope match {
        case PermissionScope.Environment(_, _, eid) => eid shouldBe eId
        case _                                      => fail("Expected environment scope")
      }
    }
  }

  it should "handle assigning same action twice at org scope (idempotent)" in {
    val test = for {
      oId <- orgRepo.insert(org1).orError
      gId <- groupRepo.insert(oId, group1).orError
      scope = PermissionScope.Organization(oId)
      _       <- permissionRepo.assignAction(oId, gId, Action.Org.Read, scope)
      _       <- permissionRepo.assignAction(oId, gId, Action.Org.Read, scope)
      actions <- permissionRepo.listGroupActions(oId, gId)
    } yield actions

    test.transact(transactor).asserting { actions =>
      actions should have size 1
    }
  }

  it should "handle assigning same action twice at project scope (idempotent)" in {
    val test = for {
      oId       <- orgRepo.insert(org1).orError
      projectId <- projectRepo.insert(oId, project1).orRepoError
      gId       <- groupRepo.insert(oId, group1).orError
      scope = PermissionScope.Project(oId, projectId)
      _       <- permissionRepo.assignAction(oId, gId, Action.Project.Read, scope)
      _       <- permissionRepo.assignAction(oId, gId, Action.Project.Read, scope)
      actions <- permissionRepo.listGroupActions(oId, gId)
    } yield actions

    test.transact(transactor).asserting { actions =>
      actions should have size 1
    }
  }

  it should "handle assigning same action twice at environment scope (idempotent)" in {
    val test = for {
      oId       <- orgRepo.insert(org1).orError
      projectId <- projectRepo.insert(oId, project1).orRepoError
      eId       <- envRepo.insert(oId, projectId, env1).orRepoError
      gId       <- groupRepo.insert(oId, group1).orError
      scope = PermissionScope.Environment(oId, projectId, eId)
      _       <- permissionRepo.assignAction(oId, gId, Action.Env.Manage, scope)
      _       <- permissionRepo.assignAction(oId, gId, Action.Env.Manage, scope)
      actions <- permissionRepo.listGroupActions(oId, gId)
    } yield actions

    test.transact(transactor).asserting { actions =>
      actions should have size 1
    }
  }

  it should "remove an action" in {
    val test = for {
      oId <- orgRepo.insert(org1).orError
      gId <- groupRepo.insert(oId, group1).orError
      scope = PermissionScope.Organization(oId)
      _       <- permissionRepo.assignAction(oId, gId, Action.Org.Read, scope)
      _       <- permissionRepo.assignAction(oId, gId, Action.Org.Manage, scope)
      before  <- permissionRepo.listGroupActions(oId, gId)
      removed <- permissionRepo.removeAction(oId, gId, Action.Org.Read, scope)
      after   <- permissionRepo.listGroupActions(oId, gId)
    } yield (before, removed, after)

    test.transact(transactor).asserting { case (before, removed, after) =>
      before should have size 2
      removed shouldBe true
      after should have size 1
      after.head._1 shouldBe Action.Org.Manage
    }
  }

  it should "return false when removing non-existent action" in {
    val test = for {
      oId <- orgRepo.insert(org1).orError
      gId <- groupRepo.insert(oId, group1).orError
      scope = PermissionScope.Organization(oId)
      removed <- permissionRepo.removeAction(oId, gId, Action.Org.Read, scope)
    } yield removed

    test.transact(transactor).asserting { removed =>
      removed shouldBe false
    }
  }

  // Bulk operations tests

  it should "assign multiple actions at once" in {
    val test = for {
      oId <- orgRepo.insert(org1).orError
      gId <- groupRepo.insert(oId, group1).orError
      scope = PermissionScope.Organization(oId)
      _       <- permissionRepo.assignActions(oId, gId, Set(Action.Org.Read, Action.Org.Manage), scope)
      actions <- permissionRepo.listGroupActions(oId, gId)
    } yield actions

    test.transact(transactor).asserting { actions =>
      actions should have size 2
      actions.map(_._1).toSet shouldBe Set(Action.Org.Read, Action.Org.Manage)
    }
  }

  it should "remove all actions at scope" in {
    val test = for {
      oId       <- orgRepo.insert(org1).orError
      projectId <- projectRepo.insert(oId, project1).orRepoError
      gId       <- groupRepo.insert(oId, group1).orError
      orgScope  = PermissionScope.Organization(oId)
      projScope = PermissionScope.Project(oId, projectId)
      // Add actions at both scopes
      _       <- permissionRepo.assignAction(oId, gId, Action.Org.Read, orgScope)
      _       <- permissionRepo.assignAction(oId, gId, Action.Project.Read, projScope)
      before  <- permissionRepo.listGroupActions(oId, gId)
      removed <- permissionRepo.removeAllActionsAtScope(oId, gId, projScope)
      after   <- permissionRepo.listGroupActions(oId, gId)
    } yield (before, removed, after)

    test.transact(transactor).asserting { case (before, removed, after) =>
      before should have size 2
      removed shouldBe 1
      after should have size 1
      after.head._1 shouldBe Action.Org.Read
    }
  }

  it should "set actions at scope (replace existing)" in {
    val test = for {
      oId <- orgRepo.insert(org1).orError
      gId <- groupRepo.insert(oId, group1).orError
      scope = PermissionScope.Organization(oId)
      // Initial set
      _      <- permissionRepo.setActionsAtScope(oId, gId, Set(Action.Org.Read, Action.Org.Manage), scope)
      after1 <- permissionRepo.listGroupActions(oId, gId)
      // Replace with different set
      _      <- permissionRepo.setActionsAtScope(oId, gId, Set(Action.Org.MemberManage), scope)
      after2 <- permissionRepo.listGroupActions(oId, gId)
    } yield (after1, after2)

    test.transact(transactor).asserting { case (after1, after2) =>
      after1 should have size 2
      after2 should have size 1
      after2.head._1 shouldBe Action.Org.MemberManage
    }
  }

  it should "clear all permissions for a group" in {
    val test = for {
      oId       <- orgRepo.insert(org1).orError
      projectId <- projectRepo.insert(oId, project1).orRepoError
      gId       <- groupRepo.insert(oId, group1).orError
      orgScope  = PermissionScope.Organization(oId)
      projScope = PermissionScope.Project(oId, projectId)
      _       <- permissionRepo.assignAction(oId, gId, Action.Org.Read, orgScope)
      _       <- permissionRepo.assignAction(oId, gId, Action.Project.Read, projScope)
      before  <- permissionRepo.listGroupActions(oId, gId)
      cleared <- permissionRepo.clearAllPermissions(oId, gId)
      after   <- permissionRepo.listGroupActions(oId, gId)
    } yield (before, cleared, after)

    test.transact(transactor).asserting { case (before, cleared, after) =>
      before should have size 2
      cleared shouldBe 2
      after shouldBe empty
    }
  }

  // User permissions via groups tests

  it should "get user actions via group membership" in {
    val test = for {
      oId <- orgRepo.insert(org1).orError
      uId <- userRepo.createPasswordUser(Email.fromStringUnsafe("test@example.com"), "hash", "Test", "User").orError
      gId <- groupRepo.insert(oId, group1).orError
      _   <- orgMemberRepo.addMember(oId, uId)
      _   <- groupRepo.addMember(oId, gId, uId)
      scope = PermissionScope.Organization(oId)
      _       <- permissionRepo.assignAction(oId, gId, Action.Org.Read, scope)
      _       <- permissionRepo.assignAction(oId, gId, Action.Org.Manage, scope)
      actions <- permissionRepo.getUserActionsViaGroups(uId)
    } yield actions

    test.transact(transactor).asserting { actions =>
      actions should have size 2
      actions.map(_._1).toSet shouldBe Set(Action.Org.Read, Action.Org.Manage)
    }
  }

  it should "aggregate user actions from multiple groups" in {
    val group2 = GroupData("Admins", None)

    val test = for {
      oId <- orgRepo.insert(org1).orError
      uId <- userRepo.createPasswordUser(Email.fromStringUnsafe("test@example.com"), "hash", "Test", "User").orError
      group1Id <- groupRepo.insert(oId, group1).orError
      group2Id <- groupRepo.insert(oId, group2).orError
      _        <- orgMemberRepo.addMember(oId, uId)
      _        <- groupRepo.addMember(oId, group1Id, uId)
      _        <- groupRepo.addMember(oId, group2Id, uId)
      scope = PermissionScope.Organization(oId)
      _       <- permissionRepo.assignAction(oId, group1Id, Action.Org.Read, scope)
      _       <- permissionRepo.assignAction(oId, group2Id, Action.Org.Manage, scope)
      actions <- permissionRepo.getUserActionsViaGroups(uId)
    } yield actions

    test.transact(transactor).asserting { actions =>
      actions should have size 2
      actions.map(_._1).toSet shouldBe Set(Action.Org.Read, Action.Org.Manage)
    }
  }

  it should "return empty list for user with no group memberships" in {
    val test = for {
      uId     <- userRepo.createPasswordUser(Email.fromStringUnsafe("test@example.com"), "hash", "Test", "User").orError
      actions <- permissionRepo.getUserActionsViaGroups(uId)
    } yield actions

    test.transact(transactor).asserting { actions =>
      actions shouldBe empty
    }
  }
}
