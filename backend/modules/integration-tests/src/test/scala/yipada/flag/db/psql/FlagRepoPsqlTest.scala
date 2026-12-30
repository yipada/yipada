package yipada.flag.db.psql

import yipada.admin.db.psql.{
  ApiKeyRepoPsql,
  EnvironmentRepoPsql,
  FeatureFlagRepoPsql,
  FlagRulesRepoPsql,
  OrganizationRepoPsql,
  ProjectRepoPsql,
  SegmentRepoPsql,
}
import yipada.admin.model.{EnvironmentData, FlagKeyStyle, OrganizationData, ProjectData}
import yipada.core.Crypto
import yipada.core.model.{
  FeatureFlagData,
  FlagRules,
  FlagValueType,
  Key,
  MatchCondition,
  MatchRule,
  MatchType,
  RuleCondition,
  SegmentId,
  Variant,
  Variants,
}
import yipada.flag.db.psql.FlagRepoPsql
import yipada.flag.model.*

extension (r: MatchRule) {
  def toReadModel: FlagRule = {
    val condition: FlagRuleCondition = r.condition match {
      case RuleCondition.MatchConditions(conditions) =>
        FlagRuleCondition.Conditions(conditions.toList.map(c => MatchCondition(c.key, c.value, c.matchType)))
      case RuleCondition.MatchSegment(segmentId) =>
        FlagRuleCondition.Segment(segmentId.value)
    }
    FlagRule(condition = condition, flagValue = r.flagValue)
  }
}

class FlagRepoPsqlTest extends RepoTest {

  val orgRepo     = OrganizationRepoPsql()
  val projectRepo = ProjectRepoPsql()
  val envRepo     = EnvironmentRepoPsql()
  val flagRepo    = FeatureFlagRepoPsql()
  val ruleRepo    = FlagRulesRepoPsql()
  val apiKeysRepo = ApiKeyRepoPsql(testEncryptionService)
  val segmentRepo = SegmentRepoPsql()
  val repo        = FlagRepoPsql()

  case class SetupResult(
      orgId: Int,
      envId11: Int,
      envId12: Int,
      envId21: Int,
      projectId1: Int,
      projectId2: Int,
      flagId11: Int,
      flagId12: Int,
      flagId21: Int,
      segmentId1: SegmentId,
      segmentId2: SegmentId,
  )

  def setup =
    for {
      oId  <- orgRepo.insert(org1).orError
      pId1 <- projectRepo.insert(oId, project1).orRepoError
      pId2 <- projectRepo.insert(oId, project2).orRepoError
      // Segments in project1 only (project-scoped)
      segmentId1 <- segmentRepo.insert(oId, pId1, segment1).orError
      segmentId2 <- segmentRepo.insert(oId, pId1, segment2).orError
      flagId11   <- flagRepo.insert(oId, pId1, flag1).orRepoError
      flagId12   <- flagRepo.insert(oId, pId1, flag2).orRepoError
      flagId21   <- flagRepo.insert(oId, pId2, flag1).orRepoError
      envId11    <- envRepo.insert(oId, pId1, env1).orRepoError
      envId12    <- envRepo.insert(oId, pId1, env2).orRepoError
      envId21    <- envRepo.insert(oId, pId2, env1).orRepoError
      _          <- apiKeysRepo.createInitialKey(oId, pId1, envId11, apiKey1).orError
      _          <- apiKeysRepo.createInitialKey(oId, pId1, envId12, apiKey2).orError
      _          <- apiKeysRepo.createInitialKey(oId, pId2, envId21, apiKey3).orError
      _          <- ruleRepo.upsert(oId, pId1, envId11, flagId11, flagRules1).orError
      // flag2 in env1 uses segment-based rule
      _ <- ruleRepo.upsert(oId, pId1, envId11, flagId12, flagRulesWithSegment(segmentId1)).orError
      _ <- ruleRepo.upsert(oId, pId1, envId12, flagId11, flagRules3).orError
      _ <- ruleRepo.upsert(oId, pId1, envId12, flagId12, flagRules1).orError
      _ <- ruleRepo.upsert(oId, pId2, envId21, flagId21, flagRules3).orError
    } yield SetupResult(
      oId.value,
      envId11.value,
      envId12.value,
      envId21.value,
      pId1.value,
      pId2.value,
      flagId11.value,
      flagId12.value,
      flagId21.value,
      segmentId1,
      segmentId2,
    )

  def toReadModel(f: FeatureFlagData, r: FlagRules): Flag =
    Flag(
      key = f.key.toString,
      valueType = f.flagValueType,
      defaultValue = r.defaultValue,
      rules = r.matchRules.map(_.toReadModel),
      variants =
        r.variants.map(v => Variants(v.variants.map(vv => Variant(vv.name, vv.value, vv.percentage)), v.attribute)),
      enabled = r.enabled,
    )

  it should "listAll with flags, rules, and segments" in {
    val result = for {
      ids <- setup
      r   <- repo.listAll
    } yield (ids, r)

    transact(result).asserting { case (ids, r) =>
      r should have size 3

      // Project1 environments should have both segments attached
      val proj1Envs = r.filter(_.projectName == project1.name)
      proj1Envs should have size 2
      proj1Envs.foreach { env =>
        env.segments should have size 2
        env.segments.map(_.id) should contain allOf (ids.segmentId1.value, ids.segmentId2.value)
      }

      // Verify segment1 structure (single rule, single condition)
      val seg1 = proj1Envs.head.segments.find(_.id == ids.segmentId1.value).get
      seg1.rules should have size 1
      seg1.rules.head.conditions should have size 1
      seg1.rules.head.conditions.head shouldBe MatchCondition("beta", "true", MatchType.Equals)

      // Verify segment2 structure (multiple rules)
      val seg2 = proj1Envs.head.segments.find(_.id == ids.segmentId2.value).get
      seg2.rules should have size 2

      // Project2 environment should have no segments (project-scoped)
      val proj2Env = r.find(_.projectName == project2.name).get
      proj2Env.segments shouldBe empty

      // Verify segment-based flag rule in env11
      val env11        = r.find(_.id == ids.envId11).get
      val flag2InEnv11 = env11.flags.find(_.key == flag2.key.toString).get
      flag2InEnv11.rules should have size 1
      flag2InEnv11.rules.head.condition shouldBe FlagRuleCondition.Segment(ids.segmentId1.value)
      flag2InEnv11.rules.head.flagValue shouldBe "segment-match-value"

      // Verify inline condition rules still work
      val flag1InEnv11 = env11.flags.find(_.key == flag1.key.toString).get
      flag1InEnv11 shouldBe toReadModel(flag1, flagRules1)

      // Verify other environments
      r should contain(
        Environment(
          id = ids.envId12,
          projectId = ids.projectId1,
          organizationId = ids.orgId,
          projectName = project1.name,
          name = env2.name,
          apiKeys = Seq(Crypto.sha256(apiKey2.token)),
          flags = Seq(
            toReadModel(flag1, flagRules3),
            toReadModel(flag2, flagRules1),
          ),
          segments = proj1Envs.head.segments, // Same segments as env11
        )
      )

      r should contain(
        Environment(
          id = ids.envId21,
          projectId = ids.projectId2,
          organizationId = ids.orgId,
          projectName = project2.name,
          name = env1.name,
          apiKeys = Seq(Crypto.sha256(apiKey3.token)),
          flags = Seq(toReadModel(flag1, flagRules3)),
          segments = Seq.empty,
        )
      )
    }
  }

  // Regression test for a bug where FlagRepoPsql.listAll grouped flags, variants, rules,
  // api keys, and segments by (projectName, envName) instead of IDs. Two envs in different
  // orgs sharing the same project/env name had their flags merged, returning duplicates.
  it should "scope flags to the correct environment when project/env names collide across orgs" in {
    val sharedProject = ProjectData("shared-project-name", "#000000", FlagKeyStyle.Kebab)
    val sharedEnv     = EnvironmentData("Development", None, "#000000", 0)
    val sharedFlagKey = Key.applyUnsafe("new-feature")
    val sharedFlag    = FeatureFlagData(sharedFlagKey, "new feature", None, FlagValueType.Boolean)

    // Two distinct orgs each with an identically-named project/env/flag. Names collide,
    // IDs do not. Pre-fix this caused listAll to return 2 flags per env; post-fix it returns 1.
    val result = for {
      orgA <- orgRepo.insert(OrganizationData("Org A")).orError
      orgB <- orgRepo.insert(OrganizationData("Org B")).orError
      pA   <- projectRepo.insert(orgA, sharedProject).orRepoError
      pB   <- projectRepo.insert(orgB, sharedProject).orRepoError
      fA   <- flagRepo.insert(orgA, pA, sharedFlag).orRepoError
      fB   <- flagRepo.insert(orgB, pB, sharedFlag).orRepoError
      eA   <- envRepo.insert(orgA, pA, sharedEnv).orRepoError
      eB   <- envRepo.insert(orgB, pB, sharedEnv).orRepoError
      _    <- apiKeysRepo.createInitialKey(orgA, pA, eA, apiKey1).orError
      _    <- apiKeysRepo.createInitialKey(orgB, pB, eB, apiKey2).orError
      all  <- repo.listAll
    } yield (eA.value, eB.value, fA.value, fB.value, all)

    transact(result).asserting { case (envAId, envBId, flagAId, flagBId, all) =>
      val envA = all.find(_.id == envAId).value
      val envB = all.find(_.id == envBId).value

      // Each env must have exactly one flag — its own — not a merged duplicate pair.
      envA.flags should have size 1
      envB.flags should have size 1
      envA.flags.head.key shouldBe sharedFlagKey.toString
      envB.flags.head.key shouldBe sharedFlagKey.toString

      // IDs are distinct even though names are identical.
      flagAId should not equal flagBId
      envA.id should not equal envB.id

      // API keys don't bleed across envs either.
      envA.apiKeys shouldBe Seq(Crypto.sha256(apiKey1.token))
      envB.apiKeys shouldBe Seq(Crypto.sha256(apiKey2.token))
    }
  }

  // Defense-in-depth: getByApiKey also used to assemble rows keyed by projectName/envName
  // inside buildEnvironment, which could in theory misattribute rules/variants to a
  // sibling flag with the same key in a different env. This test nails the scoped path.
  it should "scope flags to the correct environment via getByApiKey when names collide" in {
    val sharedProject = ProjectData("shared-project-name-2", "#000000", FlagKeyStyle.Kebab)
    val sharedEnv     = EnvironmentData("Development", None, "#000000", 0)
    val sharedFlag    = FeatureFlagData(Key.applyUnsafe("new-feature"), "new feature", None, FlagValueType.Boolean)

    val result = for {
      orgA <- orgRepo.insert(OrganizationData("Org A 2")).orError
      orgB <- orgRepo.insert(OrganizationData("Org B 2")).orError
      pA   <- projectRepo.insert(orgA, sharedProject).orRepoError
      pB   <- projectRepo.insert(orgB, sharedProject).orRepoError
      _    <- flagRepo.insert(orgA, pA, sharedFlag).orRepoError
      _    <- flagRepo.insert(orgB, pB, sharedFlag).orRepoError
      eA   <- envRepo.insert(orgA, pA, sharedEnv).orRepoError
      eB   <- envRepo.insert(orgB, pB, sharedEnv).orRepoError
      _    <- apiKeysRepo.createInitialKey(orgA, pA, eA, apiKey3).orError
      _    <- apiKeysRepo.createInitialKey(orgB, pB, eB, apiKey4).orError
      envA <- repo.getByApiKey(apiKey3.token)
      envB <- repo.getByApiKey(apiKey4.token)
    } yield (eA.value, eB.value, envA, envB)

    transact(result).asserting { case (envAId, envBId, envAOpt, envBOpt) =>
      val envA = envAOpt.value
      val envB = envBOpt.value

      envA.id shouldBe envAId
      envB.id shouldBe envBId
      envA.flags should have size 1
      envB.flags should have size 1
    }
  }
}
