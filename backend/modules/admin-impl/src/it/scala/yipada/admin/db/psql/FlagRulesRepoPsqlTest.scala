package yipada.admin.db.psql

import yipada.core.model.FlagEnabledStatus
import org.scalatest.flatspec.AsyncFlatSpec
import org.typelevel.doobie.implicits.*

//noinspection TypeAnnotation
class FlagRulesRepoPsqlTest extends RepoTest {

  val orgRepo     = OrganizationRepoPsql()
  val projectRepo = ProjectRepoPsql()
  val envRepo     = EnvironmentRepoPsql()
  val flagRepo    = FeatureFlagRepoPsql()
  val repo        = FlagRulesRepoPsql()

  case class SetupResult(orgId: Int, projectId: Int, flagId: Int, envId: Int)

  def setupProject =
    for {
      oId    <- orgRepo.insert(org1).orError
      pId    <- projectRepo.insert(oId, project1).orRepoError
      flagId <- flagRepo.insert(oId, pId, flag1).orRepoError
      envId  <- envRepo.insert(oId, pId, env1).orRepoError
    } yield SetupResult(oId.value, pId.value, flagId.value, envId.value)

  it should "insert flag rules" in {
    val test = for {
      ids <- setupProject
      id  <- repo.upsert(
        orgId(ids.orgId),
        projectId(ids.projectId),
        envId(ids.envId),
        featureFlagId(ids.flagId),
        flagRules1
      )
    } yield id

    test.transact(transactor).asserting { result =>
      result shouldBe 1
    }
  }

  it should "update flag rules" in {
    val test = for {
      ids <- setupProject
      _   <- repo.upsert(
        orgId(ids.orgId),
        projectId(ids.projectId),
        envId(ids.envId),
        featureFlagId(ids.flagId),
        flagRules1
      )
      _ <- repo.upsert(
        orgId(ids.orgId),
        projectId(ids.projectId),
        envId(ids.envId),
        featureFlagId(ids.flagId),
        flagRules2
      )
      res <- repo.getById(orgId(ids.orgId), projectId(ids.projectId), envId(ids.envId), featureFlagId(ids.flagId))
    } yield res

    test.transact(transactor).asserting { res =>
      res should contain(flagRules2)
    }
  }

  it should "return None for non-existent flag rules" in {
    val test = for {
      ids <- setupProject
      res <- repo.getById(orgId(ids.orgId), projectId(ids.projectId), envId(ids.envId), featureFlagId(999))
    } yield res

    test.transact(transactor).asserting { res =>
      res shouldBe empty
    }
  }

  it should "get enabled status by project" in {
    val test = for {
      ids    <- setupProject
      envId2 <- envRepo.insert(orgId(ids.orgId), projectId(ids.projectId), env2).orRepoError
      _      <- repo.upsert(
        orgId(ids.orgId),
        projectId(ids.projectId),
        envId(ids.envId),
        featureFlagId(ids.flagId),
        flagRules1.copy(enabled = true)
      )
      _ <- repo.upsert(
        orgId(ids.orgId),
        projectId(ids.projectId),
        envId2,
        featureFlagId(ids.flagId),
        flagRules3.copy(enabled = false)
      )
      status <- repo.getEnabledStatusByProject(orgId(ids.orgId), projectId(ids.projectId))
    } yield (ids, envId2, status)

    test.transact(transactor).asserting { case (ids, eId2, status) =>
      status should have size 2
      // Map with raw Int values for lookup
      val statusMap: Map[(Int, Int), FlagEnabledStatus] =
        status.map(s => (s.flagId.value, s.environmentId.value) -> s).toMap
      val env1Status = statusMap((ids.flagId, ids.envId))
      env1Status.enabled shouldBe true
      env1Status.hasTargetingRules shouldBe true
      env1Status.hasRollout shouldBe false
      val env2Status = statusMap((ids.flagId, eId2.value))
      env2Status.enabled shouldBe false
      env2Status.hasTargetingRules shouldBe false
      env2Status.hasRollout shouldBe false
    }
  }
}
