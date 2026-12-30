package yipada.admin.db.psql

import org.scalatest.flatspec.AsyncFlatSpec
import org.typelevel.doobie.implicits.*
import yipada.core.model.{MatchCondition, MatchType, SegmentData, SegmentRule}

//noinspection TypeAnnotation
class SegmentRepoPsqlTest extends RepoTest {
  val orgRepo  = OrganizationRepoPsql()
  val projRepo = ProjectRepoPsql()
  val repo     = SegmentRepoPsql()

  val segment1 = SegmentData(
    name = "Beta Users",
    description = Some("Users in the beta program"),
    rules = Seq(
      SegmentRule(
        Seq(
          MatchCondition("beta", "true", MatchType.Equals),
          MatchCondition("tier", "premium", MatchType.Equals),
        )
      )
    ),
  )

  val segment2 = SegmentData(
    name = "Internal Users",
    description = None,
    rules = Seq(
      SegmentRule(Seq(MatchCondition("email", "@company.com", MatchType.EndsWith)))
    ),
  )

  case class SetupResult(orgId: Int, projectId: Int)

  def setupProject = for {
    oId <- orgRepo.insert(org1).orError
    pId <- projRepo.insert(oId, project1).orRepoError
  } yield SetupResult(oId.value, pId.value)

  it should "insert a segment with rules" in {
    val test = for {
      ids     <- setupProject
      result  <- repo.insert(orgId(ids.orgId), projectId(ids.projectId), segment1)
      segment <- repo.getById(orgId(ids.orgId), projectId(ids.projectId), result.value)
    } yield (result, segment)

    test.transact(transactor).asserting { case (result, segment) =>
      result.isRight shouldBe true
      segment shouldBe defined
      segment.value.data.name shouldBe "Beta Users"
      segment.value.data.description shouldBe Some("Users in the beta program")
      segment.value.data.rules should have size 1
      segment.value.data.rules.head.conditions should have size 2
    }
  }

  it should "reject duplicate segment key in same project" in {
    val test = for {
      ids     <- setupProject
      result1 <- repo.insert(orgId(ids.orgId), projectId(ids.projectId), segment1)
      result2 <- repo.insert(orgId(ids.orgId), projectId(ids.projectId), segment1)
    } yield (result1, result2)

    test.transact(transactor).asserting { case (result1, result2) =>
      result1.isRight shouldBe true
      result2.isLeft shouldBe true
    }
  }

  it should "allow same segment key in different projects" in {
    val test = for {
      oId     <- orgRepo.insert(org1).orError
      projId1 <- projRepo.insert(oId, project1).orRepoError
      projId2 <- projRepo.insert(oId, project2).orRepoError
      result1 <- repo.insert(oId, projId1, segment1)
      result2 <- repo.insert(oId, projId2, segment1)
    } yield (result1, result2)

    test.transact(transactor).asserting { case (result1, result2) =>
      result1.isRight shouldBe true
      result2.isRight shouldBe true
    }
  }

  it should "update a segment" in {
    val updated = segment1.copy(
      name = "Updated Beta Users",
      description = Some("Updated description"),
      rules = Seq(SegmentRule(Seq(MatchCondition("newkey", "newvalue", MatchType.Contains)))),
    )

    val test = for {
      ids     <- setupProject
      id      <- repo.insert(orgId(ids.orgId), projectId(ids.projectId), segment1).orError
      _       <- repo.update(orgId(ids.orgId), projectId(ids.projectId), id, updated).orError
      segment <- repo.getById(orgId(ids.orgId), projectId(ids.projectId), id)
    } yield segment

    test.transact(transactor).asserting { segment =>
      segment shouldBe defined
      segment.value.data.name shouldBe "Updated Beta Users"
      segment.value.data.description shouldBe Some("Updated description")
      segment.value.data.rules should have size 1
      segment.value.data.rules.head.conditions.head.key shouldBe "newkey"
    }
  }

  it should "return false when the segment to update is not in the project" in {
    val changed = segment1.copy(name = "Changed", rules = Seq.empty)

    val test = for {
      org          <- orgRepo.insert(org1).orError
      proj         <- projRepo.insert(org, project1).orRepoError
      siblingProj  <- projRepo.insert(org, project2).orRepoError
      otherOrg     <- orgRepo.insert(org2).orError
      otherOrgProj <- projRepo.insert(otherOrg, project1).orRepoError
      id           <- repo.insert(org, proj, segment1).orError
      inOtherOrg   <- repo.update(otherOrg, otherOrgProj, id, changed)
      inSibling    <- repo.update(org, siblingProj, id, changed)
      segment      <- repo.getById(org, proj, id)
    } yield (inOtherOrg, inSibling, segment)

    test.transact(transactor).asserting { case (inOtherOrg, inSibling, segment) =>
      inOtherOrg shouldBe Right(false)
      inSibling shouldBe Right(false)
      segment.value.data shouldBe segment1
    }
  }

  it should "delete a segment" in {
    val test = for {
      ids     <- setupProject
      id      <- repo.insert(orgId(ids.orgId), projectId(ids.projectId), segment1).orError
      before  <- repo.getById(orgId(ids.orgId), projectId(ids.projectId), id)
      deleted <- repo.delete(orgId(ids.orgId), projectId(ids.projectId), id)
      after   <- repo.getById(orgId(ids.orgId), projectId(ids.projectId), id)
    } yield (before, deleted, after)

    test.transact(transactor).asserting { case (before, deleted, after) =>
      before shouldBe defined
      deleted shouldBe 1
      after shouldBe empty
    }
  }

  it should "get segment by id" in {
    val test = for {
      ids     <- setupProject
      id      <- repo.insert(orgId(ids.orgId), projectId(ids.projectId), segment1).orError
      segment <- repo.getById(orgId(ids.orgId), projectId(ids.projectId), id)
    } yield (id, segment)

    test.transact(transactor).asserting { case (id, segment) =>
      segment shouldBe defined
      segment.value.id shouldBe id
      segment.value.data shouldBe segment1
    }
  }

  it should "return None for non-existent segment" in {
    val test = for {
      ids     <- setupProject
      segment <- repo.getById(orgId(ids.orgId), projectId(ids.projectId), segmentId(999))
    } yield segment

    test.transact(transactor).asserting { segment =>
      segment shouldBe empty
    }
  }

  it should "list segments by project id" in {
    val test = for {
      ids      <- setupProject
      _        <- repo.insert(orgId(ids.orgId), projectId(ids.projectId), segment1).orError
      _        <- repo.insert(orgId(ids.orgId), projectId(ids.projectId), segment2).orError
      segments <- repo.listByProjectId(orgId(ids.orgId), projectId(ids.projectId))
    } yield segments

    test.transact(transactor).asserting { segments =>
      segments should have size 2
      segments.map(_.data.name) should contain allOf (segment1.name, segment2.name)
    }
  }

  it should "return empty list for project with no segments" in {
    val test = for {
      ids      <- setupProject
      segments <- repo.listByProjectId(orgId(ids.orgId), projectId(ids.projectId))
    } yield segments

    test.transact(transactor).asserting { segments =>
      segments shouldBe empty
    }
  }

  it should "not return segments from other projects" in {
    val test = for {
      oId      <- orgRepo.insert(org1).orError
      projId1  <- projRepo.insert(oId, project1).orRepoError
      projId2  <- projRepo.insert(oId, project2).orRepoError
      _        <- repo.insert(oId, projId1, segment1).orError
      _        <- repo.insert(oId, projId2, segment2).orError
      segments <- repo.listByProjectId(oId, projId1)
    } yield segments

    test.transact(transactor).asserting { segments =>
      segments should have size 1
      segments.head.data.name shouldBe segment1.name
    }
  }

  it should "persist segment rules correctly" in {
    // Create 2 rules, each with 2 conditions
    val segmentWithManyRules = SegmentData(
      name = "Complex Segment",
      description = None,
      rules = Seq(
        SegmentRule(
          Seq(
            MatchCondition("country", "SE", MatchType.Equals),
            MatchCondition("email", "@example.com", MatchType.EndsWith),
          )
        ),
        SegmentRule(
          Seq(
            MatchCondition("tier", "enterprise", MatchType.EqualsIgnoreCase),
            MatchCondition("version", "2\\..*", MatchType.MatchesRegex),
          )
        ),
      ),
    )

    val test = for {
      ids     <- setupProject
      id      <- repo.insert(orgId(ids.orgId), projectId(ids.projectId), segmentWithManyRules).orError
      segment <- repo.getById(orgId(ids.orgId), projectId(ids.projectId), id)
    } yield segment

    test.transact(transactor).asserting { segment =>
      segment shouldBe defined
      val rules = segment.value.data.rules
      rules should have size 2
      rules.flatMap(_.conditions).map(_.matchType).toSet shouldBe Set(
        MatchType.Equals,
        MatchType.EndsWith,
        MatchType.EqualsIgnoreCase,
        MatchType.MatchesRegex,
      )
    }
  }

  it should "order segments by name" in {
    val segmentA = segment1.copy(name = "Alpha Segment")
    val segmentZ = segment1.copy(name = "Zeta Segment")
    val segmentM = segment1.copy(name = "Mu Segment")

    val test = for {
      ids      <- setupProject
      _        <- repo.insert(orgId(ids.orgId), projectId(ids.projectId), segmentZ).orError
      _        <- repo.insert(orgId(ids.orgId), projectId(ids.projectId), segmentA).orError
      _        <- repo.insert(orgId(ids.orgId), projectId(ids.projectId), segmentM).orError
      segments <- repo.listByProjectId(orgId(ids.orgId), projectId(ids.projectId))
    } yield segments

    test.transact(transactor).asserting { segments =>
      segments.map(_.data.name) shouldBe List("Alpha Segment", "Mu Segment", "Zeta Segment")
    }
  }
}
