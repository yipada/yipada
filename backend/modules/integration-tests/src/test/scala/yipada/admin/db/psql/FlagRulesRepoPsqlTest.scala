package yipada.admin.db.psql

import org.scalatest.flatspec.AsyncFlatSpec
import org.typelevel.doobie.implicits.*
import yipada.core.model.{FlagEnabledStatus, MatchRule, RuleCondition, SegmentData, SegmentId}

//noinspection TypeAnnotation
class FlagRulesRepoPsqlTest extends RepoTest {

  val orgRepo     = OrganizationRepoPsql()
  val projectRepo = ProjectRepoPsql()
  val envRepo     = EnvironmentRepoPsql()
  val flagRepo    = FeatureFlagRepoPsql()
  val segmentRepo = SegmentRepoPsql()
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
      id  <- repo
        .upsert(
          orgId(ids.orgId),
          projectId(ids.projectId),
          envId(ids.envId),
          featureFlagId(ids.flagId),
          flagRules1,
        )
        .orError
    } yield id

    test.transact(transactor).asserting { result =>
      result shouldBe 1
    }
  }

  it should "update flag rules" in {
    val test = for {
      ids <- setupProject
      _   <- repo
        .upsert(
          orgId(ids.orgId),
          projectId(ids.projectId),
          envId(ids.envId),
          featureFlagId(ids.flagId),
          flagRules1,
        )
        .orError
      _ <- repo
        .upsert(
          orgId(ids.orgId),
          projectId(ids.projectId),
          envId(ids.envId),
          featureFlagId(ids.flagId),
          flagRules2,
        )
        .orError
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
      _      <- repo
        .upsert(
          orgId(ids.orgId),
          projectId(ids.projectId),
          envId(ids.envId),
          featureFlagId(ids.flagId),
          flagRules1.copy(enabled = true),
        )
        .orError
      _ <- repo
        .upsert(
          orgId(ids.orgId),
          projectId(ids.projectId),
          envId2,
          featureFlagId(ids.flagId),
          flagRules3.copy(enabled = false),
        )
        .orError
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

  private def rulesWithSegment(id: SegmentId) =
    flagRules1.copy(matchRules = Seq(MatchRule(RuleCondition.MatchSegment(id), "on")))

  it should "save rules that use a segment in the same project" in {
    val test = for {
      ids   <- setupProject
      segId <- segmentRepo.insert(orgId(ids.orgId), projectId(ids.projectId), SegmentData("own", None, Nil)).orError
      rules = rulesWithSegment(segId)
      _ <- repo
        .upsert(orgId(ids.orgId), projectId(ids.projectId), envId(ids.envId), featureFlagId(ids.flagId), rules)
        .orError
      saved <- repo.getById(orgId(ids.orgId), projectId(ids.projectId), envId(ids.envId), featureFlagId(ids.flagId))
    } yield (rules, saved)

    test.transact(transactor).asserting { case (rules, saved) => saved should contain(rules) }
  }

  it should "reject a segment from another project and keep the current rules" in {
    val test = for {
      ids   <- setupProject
      other <- projectRepo.insert(orgId(ids.orgId), project2).orRepoError
      segId <- segmentRepo.insert(orgId(ids.orgId), other, SegmentData("other", None, Nil)).orError
      _     <- repo
        .upsert(orgId(ids.orgId), projectId(ids.projectId), envId(ids.envId), featureFlagId(ids.flagId), flagRules1)
        .orError
      result <- repo.upsert(
        orgId(ids.orgId),
        projectId(ids.projectId),
        envId(ids.envId),
        featureFlagId(ids.flagId),
        rulesWithSegment(segId),
      )
      saved   <- repo.getById(orgId(ids.orgId), projectId(ids.projectId), envId(ids.envId), featureFlagId(ids.flagId))
      deleted <- segmentRepo.delete(orgId(ids.orgId), other, segId)
    } yield (result, saved, deleted)

    test.transact(transactor).asserting { case (result, saved, deleted) =>
      result shouldBe Left("Segment not found")
      saved should contain(flagRules1)
      deleted shouldBe 1
    }
  }
}
