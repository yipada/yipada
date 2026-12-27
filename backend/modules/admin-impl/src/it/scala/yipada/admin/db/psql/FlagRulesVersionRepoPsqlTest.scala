package yipada.admin.db.psql

import org.typelevel.doobie.implicits.*
import yipada.core.model.Email

//noinspection TypeAnnotation
class FlagRulesVersionRepoPsqlTest extends RepoTest {

  val orgRepo     = OrganizationRepoPsql()
  val projectRepo = ProjectRepoPsql()
  val envRepo     = EnvironmentRepoPsql()
  val flagRepo    = FeatureFlagRepoPsql()
  val userRepo    = UserRepoPsql()
  val repo        = FlagRulesVersionRepoPsql()

  val email = "editor@example.com"

  /** A flag with two saved rule versions */
  def setupVersions =
    for {
      oId    <- orgRepo.insert(org1).orError
      pId    <- projectRepo.insert(oId, project1).orRepoError
      flagId <- flagRepo.insert(oId, pId, flag1).orRepoError
      eId    <- envRepo.insert(oId, pId, env1).orRepoError
      uId    <- userRepo.createPasswordUser(Email.fromStringUnsafe(email), "hash", "Test", "User").orError
      _      <- repo.insert(flagId, eId, flagRules1, uId)
      _      <- repo.insert(flagId, eId, flagRules2, uId)
    } yield (oId, pId, eId, flagId)

  it should "list versions newest first with the total count" in {
    val test = for {
      (oId, pId, eId, flagId) <- setupVersions
      all                     <- repo.list(oId, pId, eId, flagId, 20, 0)
      secondPage              <- repo.list(oId, pId, eId, flagId, 1, 1)
    } yield (all, secondPage)

    test.transact(transactor).asserting { case ((all, total), (secondPage, pagedTotal)) =>
      all.map(_.version) shouldBe List(2, 1)
      all.map(_.snapshot) shouldBe List(flagRules2, flagRules1)
      all.flatMap(_.user).map(_.email) shouldBe List(email, email)
      total shouldBe 2
      secondPage.map(_.version) shouldBe List(1)
      pagedTotal shouldBe 2
    }
  }

  it should "get a specific version" in {
    val test = for {
      (oId, pId, eId, flagId) <- setupVersions
      version                 <- repo.get(oId, pId, eId, flagId, 1)
      missing                 <- repo.get(oId, pId, eId, flagId, 99)
    } yield (version, missing)

    test.transact(transactor).asserting { case (version, missing) =>
      version.value.snapshot shouldBe flagRules1
      missing shouldBe empty
    }
  }

  it should "return nothing when the project does not match" in {
    val test = for {
      (oId, pId, eId, flagId) <- setupVersions
      siblingProject          <- projectRepo.insert(oId, project2).orRepoError
      otherOrg                <- orgRepo.insert(org2).orError
      otherProject            <- projectRepo.insert(otherOrg, project1).orRepoError
      viaSibling              <- repo.list(oId, siblingProject, eId, flagId, 20, 0)
      viaOtherOrg             <- repo.list(otherOrg, otherProject, eId, flagId, 20, 0)
      viaMixedIds             <- repo.list(otherOrg, pId, eId, flagId, 20, 0)
      getViaSibling           <- repo.get(oId, siblingProject, eId, flagId, 1)
      getViaOtherOrg          <- repo.get(otherOrg, otherProject, eId, flagId, 1)
    } yield (List(viaSibling, viaOtherOrg, viaMixedIds), List(getViaSibling, getViaOtherOrg))

    test.transact(transactor).asserting { case (lists, gets) =>
      all(lists) shouldBe ((Nil, 0))
      all(gets) shouldBe empty
    }
  }
}
