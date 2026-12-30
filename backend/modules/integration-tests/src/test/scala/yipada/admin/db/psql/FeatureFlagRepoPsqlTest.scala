package yipada.admin.db.psql

import org.scalatest.flatspec.AsyncFlatSpec
import org.typelevel.doobie.implicits.*
import yipada.core.model.{Email, FeatureFlag, FeatureFlagData}

//noinspection TypeAnnotation
class FeatureFlagRepoPsqlTest extends RepoTest {

  val orgRepo     = OrganizationRepoPsql()
  val projectRepo = ProjectRepoPsql()
  val userRepo    = UserRepoPsql()
  val repo        = FeatureFlagRepoPsql()

  case class SetupResult(orgId: Int, projectId: Int, userId: Int)

  def setupProject = for {
    oId <- orgRepo.insert(org1).orError
    pId <- projectRepo.insert(oId, project1).orRepoError
    uId <- userRepo.createPasswordUser(Email.fromStringUnsafe("test@example.com"), "hash", "Test", "User").orError
  } yield SetupResult(oId.value, pId.value, uId.value)

  it should "insert a feature flag" in {
    val test = for {
      ids <- setupProject
      id  <- repo.insert(orgId(ids.orgId), projectId(ids.projectId), flag1).orRepoError
    } yield id

    test.transact(transactor).asserting { result =>
      result.value should be > 0
    }
  }

  it should "update a feature flag" in {
    val test = for {
      ids         <- setupProject
      id          <- repo.insert(orgId(ids.orgId), projectId(ids.projectId), flag1).orRepoError
      _           <- repo.update(orgId(ids.orgId), projectId(ids.projectId), id, flag2).orRepoError
      environment <- repo.getById(orgId(ids.orgId), projectId(ids.projectId), id)
    } yield environment

    test.transact(transactor).asserting { environment =>
      environment.value.data shouldBe flag2
    }
  }

  it should "list flags by project id" in {
    val test = for {
      ids <- setupProject
      id1 <- repo.insert(orgId(ids.orgId), projectId(ids.projectId), flag1).orRepoError
      id2 <- repo.insert(orgId(ids.orgId), projectId(ids.projectId), flag2).orRepoError
      e1  <- repo.listByProjectId(orgId(ids.orgId), projectId(ids.projectId))
      e2  <- repo.listByProjectId(orgId(ids.orgId), projectId(ids.projectId + 1))
    } yield (id1, id2, e1, e2)

    test.transact(transactor).asserting { (id1, id2, e1, e2) =>
      e1 should contain theSameElementsAs List(FeatureFlag(id2, flag2), FeatureFlag(id1, flag1))
      e2 shouldBe empty
    }
  }

  it should "get flag by id" in {
    val test = for {
      ids      <- setupProject
      flagId   <- repo.insert(orgId(ids.orgId), projectId(ids.projectId), flag1).orRepoError
      found    <- repo.getById(orgId(ids.orgId), projectId(ids.projectId), flagId)
      notFound <- repo.getById(orgId(ids.orgId), projectId(ids.projectId), featureFlagId(999))
    } yield (flagId, found, notFound)

    test.transact(transactor).asserting { (flagId, found, notFound) =>
      found shouldBe defined
      found.value shouldBe FeatureFlag(flagId, flag1)
      notFound shouldBe empty
    }
  }

  it should "delete a feature flag" in {
    val test = for {
      ids     <- setupProject
      flagId  <- repo.insert(orgId(ids.orgId), projectId(ids.projectId), flag1).orRepoError
      before  <- repo.getById(orgId(ids.orgId), projectId(ids.projectId), flagId)
      deleted <- repo.delete(orgId(ids.orgId), projectId(ids.projectId), flagId, userId(ids.userId))
      after   <- repo.getById(orgId(ids.orgId), projectId(ids.projectId), flagId)
    } yield (before, deleted, after)

    test.transact(transactor).asserting { case (before, deleted, after) =>
      before shouldBe defined
      deleted shouldBe true
      after shouldBe empty
    }
  }

  it should "return false when deleting non-existent flag" in {
    val test = for {
      ids     <- setupProject
      deleted <- repo.delete(orgId(ids.orgId), projectId(ids.projectId), featureFlagId(999), userId(ids.userId))
    } yield deleted

    test.transact(transactor).asserting { deleted =>
      deleted shouldBe false
    }
  }

  it should "list flags paginated" in {
    val test = for {
      ids <- setupProject
      _   <- repo.insert(orgId(ids.orgId), projectId(ids.projectId), flag1).orRepoError
      _   <- repo.insert(orgId(ids.orgId), projectId(ids.projectId), flag2).orRepoError
      all <- repo.listByProjectIdPaginated(orgId(ids.orgId), projectId(ids.projectId), None, 50, 0)
    } yield all

    test.transact(transactor).asserting { result =>
      result._2 shouldBe 2
      result._1 should have size 2
    }
  }

  it should "list flags paginated with offset" in {
    val test = for {
      ids   <- setupProject
      _     <- repo.insert(orgId(ids.orgId), projectId(ids.projectId), flag1).orRepoError
      _     <- repo.insert(orgId(ids.orgId), projectId(ids.projectId), flag2).orRepoError
      page1 <- repo.listByProjectIdPaginated(orgId(ids.orgId), projectId(ids.projectId), None, 1, 0)
      page2 <- repo.listByProjectIdPaginated(orgId(ids.orgId), projectId(ids.projectId), None, 1, 1)
    } yield (page1._1, page1._2, page2._1, page2._2)

    test.transact(transactor).asserting { (page1, page1Total, page2, page2Total) =>
      page1Total shouldBe 2
      page1 should have size 1
      page2Total shouldBe 2
      page2 should have size 1
      page1.head.id should not be page2.head.id
    }
  }

  it should "list flags paginated with search" in {
    val test = for {
      ids      <- setupProject
      _        <- repo.insert(orgId(ids.orgId), projectId(ids.projectId), flag1).orRepoError
      _        <- repo.insert(orgId(ids.orgId), projectId(ids.projectId), flag2).orRepoError
      searched <- repo.listByProjectIdPaginated(
        orgId(ids.orgId),
        projectId(ids.projectId),
        Some(flag2.key.toString),
        50,
        0,
      )
      noMatch <- repo.listByProjectIdPaginated(orgId(ids.orgId), projectId(ids.projectId), Some("nonexistent"), 50, 0)
    } yield (searched._1, searched._2, noMatch._1, noMatch._2)

    test.transact(transactor).asserting { (searched, searchTotal, noMatch, noMatchTotal) =>
      searchTotal shouldBe 1
      searched should have size 1
      searched.head.data.name shouldBe flag2.name
      noMatchTotal shouldBe 0
      noMatch shouldBe empty
    }
  }
}
