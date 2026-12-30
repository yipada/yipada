package yipada.admin.db.psql

import yipada.admin.model.{Project, ProjectData}
import org.scalatest.flatspec.AsyncFlatSpec
import org.typelevel.doobie.implicits.*

//noinspection TypeAnnotation
class ProjectRepoPsqlTest extends RepoTest {
  val userRepo = UserRepoPsql()
  val orgRepo  = OrganizationRepoPsql()
  val repo     = ProjectRepoPsql()

  it should "insert a project" in {
    val test = for {
      oId <- orgRepo.insert(org1).orError
      id  <- repo.insert(oId, project1).orRepoError
    } yield id

    test.transact(transactor).asserting { result =>
      result shouldBe projectId(1)
    }
  }

  it should "update a project" in {
    val test = for {
      oId     <- orgRepo.insert(org1).orError
      id      <- repo.insert(oId, project1).orRepoError
      _       <- repo.update(oId, id, project2).orRepoError
      project <- repo.getById(oId, id)
    } yield project

    test.transact(transactor).asserting { project =>
      project.value.data shouldBe project2
    }
  }

  it should "list projects by org" in {
    val test = for {
      oId1      <- orgRepo.insert(org1).orError
      oId2      <- orgRepo.insert(org2).orError
      id1       <- repo.insert(oId1, project1).orRepoError
      _         <- repo.insert(oId2, project2).orRepoError
      projects  <- repo.list(oId1)
      projects2 <- repo.list(orgId(42))
    } yield (id1, projects, projects2)

    test.transact(transactor).asserting { case (id1, projects, projects2) =>
      projects shouldBe List(Project(id1, project1))
      projects2 shouldBe empty
    }
  }

  it should "get project by id" in {
    val test = for {
      oId      <- orgRepo.insert(org1).orError
      projId   <- repo.insert(oId, project1).orRepoError
      found    <- repo.getById(oId, projId)
      notFound <- repo.getById(oId, projectId(999))
    } yield (projId, found, notFound)

    test.transact(transactor).asserting { case (projId, found, notFound) =>
      found shouldBe defined
      found.value shouldBe Project(projId, project1)
      notFound shouldBe empty
    }
  }

  it should "delete a project" in {
    val test = for {
      oId     <- orgRepo.insert(org1).orError
      projId  <- repo.insert(oId, project1).orRepoError
      before  <- repo.getById(oId, projId)
      deleted <- repo.delete(oId, projId)
      after   <- repo.getById(oId, projId)
    } yield (before, deleted, after)

    test.transact(transactor).asserting { case (before, deleted, after) =>
      before shouldBe defined
      deleted shouldBe true
      after shouldBe empty
    }
  }

  it should "return false when deleting non-existent project" in {
    val test = for {
      oId     <- orgRepo.insert(org1).orError
      deleted <- repo.delete(oId, projectId(999))
    } yield deleted

    test.transact(transactor).asserting { deleted =>
      deleted shouldBe false
    }
  }
}
