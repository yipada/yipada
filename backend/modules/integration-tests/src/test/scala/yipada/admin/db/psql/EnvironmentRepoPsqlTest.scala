package yipada.admin.db.psql

import org.scalatest.flatspec.AsyncFlatSpec
import org.typelevel.doobie.implicits.*
import yipada.admin.model.{Environment, EnvironmentData}

//noinspection TypeAnnotation
class EnvironmentRepoPsqlTest extends RepoTest {

  val orgRepo     = OrganizationRepoPsql()
  val projectRepo = ProjectRepoPsql()
  val repo        = EnvironmentRepoPsql()

  case class SetupResult(orgId: Int, projectId: Int)

  def setupProject = for {
    oId <- orgRepo.insert(org1).orError
    pId <- projectRepo.insert(oId, project1).orRepoError
  } yield SetupResult(oId.value, pId.value)

  it should "insert an environment" in {
    val test = for {
      ids <- setupProject
      id  <- repo.insert(orgId(ids.orgId), projectId(ids.projectId), env1).orRepoError
    } yield id

    test.transact(transactor).asserting { result =>
      result shouldBe envId(1)
    }
  }

  it should "update an environment" in {
    val test = for {
      ids         <- setupProject
      id          <- repo.insert(orgId(ids.orgId), projectId(ids.projectId), env1).orRepoError
      _           <- repo.update(orgId(ids.orgId), projectId(ids.projectId), id, env2).orRepoError
      environment <- repo.getById(orgId(ids.orgId), projectId(ids.projectId), id)
    } yield environment

    test.transact(transactor).asserting { environment =>
      // env2 with sortOrder updated after update
      environment.value.data shouldBe env2.copy(sortOrder = 0)
    }
  }

  it should "list environments by project id" in {
    val test = for {
      ids <- setupProject
      id1 <- repo.insert(orgId(ids.orgId), projectId(ids.projectId), env1).orRepoError
      id2 <- repo.insert(orgId(ids.orgId), projectId(ids.projectId), env2).orRepoError
      e1  <- repo.listByProjectId(orgId(ids.orgId), projectId(ids.projectId))
      e2  <- repo.listByProjectId(orgId(ids.orgId), projectId(ids.projectId + 1))
    } yield (id1, id2, e1, e2)

    test.transact(transactor).asserting { (id1, id2, e1, e2) =>
      // Database assigns sortOrder 0 to first insert, 1 to second
      // Results ordered by sort_order
      e1 shouldBe List(
        Environment(id1, env1.copy(sortOrder = 0)),
        Environment(id2, env2.copy(sortOrder = 1)),
      )
      e2 shouldBe empty
    }
  }

  it should "get environment by id" in {
    val test = for {
      ids      <- setupProject
      eId      <- repo.insert(orgId(ids.orgId), projectId(ids.projectId), env1).orRepoError
      found    <- repo.getById(orgId(ids.orgId), projectId(ids.projectId), eId)
      notFound <- repo.getById(orgId(ids.orgId), projectId(ids.projectId), envId(999))
    } yield (eId, found, notFound)

    test.transact(transactor).asserting { (eId, found, notFound) =>
      found shouldBe defined
      found.value.id shouldBe eId
      found.value.data.name shouldBe env1.name
      notFound shouldBe empty
    }
  }

  it should "delete an environment" in {
    val test = for {
      ids     <- setupProject
      eId     <- repo.insert(orgId(ids.orgId), projectId(ids.projectId), env1).orRepoError
      before  <- repo.getById(orgId(ids.orgId), projectId(ids.projectId), eId)
      deleted <- repo.delete(orgId(ids.orgId), projectId(ids.projectId), eId)
      after   <- repo.getById(orgId(ids.orgId), projectId(ids.projectId), eId)
    } yield (before, deleted, after)

    test.transact(transactor).asserting { (before, deleted, after) =>
      before shouldBe defined
      deleted shouldBe true
      after shouldBe empty
    }
  }

  it should "return false when deleting non-existent environment" in {
    val test = for {
      ids     <- setupProject
      deleted <- repo.delete(orgId(ids.orgId), projectId(ids.projectId), envId(999))
    } yield deleted

    test.transact(transactor).asserting { deleted =>
      deleted shouldBe false
    }
  }

  it should "reorder environments" in {
    val test = for {
      ids <- setupProject
      id1 <- repo.insert(orgId(ids.orgId), projectId(ids.projectId), env1).orRepoError
      id2 <- repo.insert(orgId(ids.orgId), projectId(ids.projectId), env2).orRepoError
      // Initially: id1 has sort_order 0, id2 has sort_order 1
      before <- repo.listByProjectId(orgId(ids.orgId), projectId(ids.projectId))
      // Reorder: id2 first, id1 second
      _     <- repo.reorder(orgId(ids.orgId), projectId(ids.projectId), List(id2, id1))
      after <- repo.listByProjectId(orgId(ids.orgId), projectId(ids.projectId))
    } yield (id1, id2, before, after)

    test.transact(transactor).asserting { (id1, id2, before, after) =>
      before.map(_.id) shouldBe List(id1, id2)
      after.map(_.id) shouldBe List(id2, id1)
    }
  }
}
