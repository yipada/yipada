package yipada.admin.db.psql

import org.scalatest.flatspec.AsyncFlatSpec
import org.typelevel.doobie.implicits.*
import yipada.admin.model.{AuditAction, EntityType}

//noinspection TypeAnnotation
class AuditLogRepoPsqlTest extends RepoTest {
  val userRepo = UserRepoPsql()
  val orgRepo  = OrganizationRepoPsql()
  val projRepo = ProjectRepoPsql()
  val repo     = AuditLogRepoPsql()

  it should "insert an audit log entry" in {
    val test = for {
      userId <- userRepo.upsertFromOidc(externalId, user.details.email, user.details.firstName, user.details.lastName)
      oId    <- orgRepo.insert(org1).orError
      projId <- projRepo.insert(oId, project1).orRepoError
      id     <- repo.insert(
        organizationId = Some(oId),
        projectId = Some(projId),
        userId = userId,
        action = AuditAction.Create,
        entityType = EntityType.Project,
        entityId = projId.value,
        beforeValue = None,
        afterValue = Some("""{"key":"key","name":"name"}"""),
      )
    } yield id

    test.transact(transactor).asserting { result =>
      result shouldBe auditEntryId(1)
    }
  }

  it should "list audit logs by project" in {
    val test = for {
      userId <- userRepo.upsertFromOidc(externalId, user.details.email, user.details.firstName, user.details.lastName)
      oId    <- orgRepo.insert(org1).orError
      projId <- projRepo.insert(oId, project1).orRepoError
      _      <- repo.insert(
        organizationId = Some(oId),
        projectId = Some(projId),
        userId = userId,
        action = AuditAction.Create,
        entityType = EntityType.Project,
        entityId = projId.value,
        beforeValue = None,
        afterValue = Some("""{"key":"key"}"""),
      )
      _ <- repo.insert(
        organizationId = Some(oId),
        projectId = Some(projId),
        userId = userId,
        action = AuditAction.Update,
        entityType = EntityType.Project,
        entityId = projId.value,
        beforeValue = Some("""{"key":"key"}"""),
        afterValue = Some("""{"key":"key","name":"updated"}"""),
      )
      entries <- repo.listByProject(oId, projId, limit = 10, offset = 0)
    } yield entries

    test.transact(transactor).asserting { entries =>
      entries should have size 2
      entries.map(_.action).toSet shouldBe Set(AuditAction.Create, AuditAction.Update)
    }
  }

  it should "list audit logs by project with pagination" in {
    val test = for {
      userId <- userRepo.upsertFromOidc(externalId, user.details.email, user.details.firstName, user.details.lastName)
      oId    <- orgRepo.insert(org1).orError
      projId <- projRepo.insert(oId, project1).orRepoError
      _      <- repo.insert(
        Some(oId),
        Some(projId),
        userId,
        AuditAction.Create,
        EntityType.Project,
        projId.value,
        None,
        None,
      )
      _ <- repo.insert(
        Some(oId),
        Some(projId),
        userId,
        AuditAction.Update,
        EntityType.Project,
        projId.value,
        None,
        None,
      )
      _ <- repo.insert(
        Some(oId),
        Some(projId),
        userId,
        AuditAction.Delete,
        EntityType.Project,
        projId.value,
        None,
        None,
      )
      page1 <- repo.listByProject(oId, projId, limit = 2, offset = 0)
      page2 <- repo.listByProject(oId, projId, limit = 2, offset = 2)
    } yield (page1, page2)

    test.transact(transactor).asserting { case (page1, page2) =>
      page1 should have size 2
      page2 should have size 1
    }
  }

  it should "list audit logs by entity" in {
    val test = for {
      userId  <- userRepo.upsertFromOidc(externalId, user.details.email, user.details.firstName, user.details.lastName)
      oId     <- orgRepo.insert(org1).orError
      projId1 <- projRepo.insert(oId, project1).orRepoError
      projId2 <- projRepo.insert(oId, project2).orRepoError
      _       <- repo.insert(
        Some(oId),
        Some(projId1),
        userId,
        AuditAction.Create,
        EntityType.Project,
        projId1.value,
        None,
        None,
      )
      _ <- repo.insert(
        Some(oId),
        Some(projId1),
        userId,
        AuditAction.Update,
        EntityType.Project,
        projId1.value,
        None,
        None,
      )
      _ <- repo.insert(
        Some(oId),
        Some(projId2),
        userId,
        AuditAction.Create,
        EntityType.Project,
        projId2.value,
        None,
        None,
      )
      entries <- repo.listByEntity(EntityType.Project, projId1.value, limit = 10)
    } yield (projId1, entries)

    test.transact(transactor).asserting { case (projId1, entries) =>
      entries should have size 2
      entries.map(_.entityId) shouldBe List(projId1.value, projId1.value)
    }
  }

  it should "record flag rule changes" in {
    val test = for {
      userId <- userRepo.upsertFromOidc(externalId, user.details.email, user.details.firstName, user.details.lastName)
      oId    <- orgRepo.insert(org1).orError
      projId <- projRepo.insert(oId, project1).orRepoError
      _      <- repo.insert(
        organizationId = Some(oId),
        projectId = Some(projId),
        userId = userId,
        action = AuditAction.Update,
        entityType = EntityType.FlagRules,
        entityId = 1,
        beforeValue = Some("""{"defaultValue":"false"}"""),
        afterValue = Some("""{"defaultValue":"true"}"""),
      )
      entries <- repo.listByEntity(EntityType.FlagRules, 1, limit = 10)
    } yield entries

    test.transact(transactor).asserting { entries =>
      entries should have size 1
      // JSONB may reformat the JSON, so we check contains instead of exact match
      entries.head.beforeValue.value should include("defaultValue")
      entries.head.beforeValue.value should include("false")
      entries.head.afterValue.value should include("defaultValue")
      entries.head.afterValue.value should include("true")
    }
  }

  it should "record organization-level audit entries" in {
    val test = for {
      userId <- userRepo.upsertFromOidc(externalId, user.details.email, user.details.firstName, user.details.lastName)
      oId    <- orgRepo.insert(org1).orError
      _      <- repo.insert(
        organizationId = Some(oId),
        projectId = None,
        userId = userId,
        action = AuditAction.Create,
        entityType = EntityType.Organization,
        entityId = oId.value,
        beforeValue = None,
        afterValue = Some("""{"key":"org-1","name":"Organization 1"}"""),
      )
      entries <- repo.listByEntity(EntityType.Organization, oId.value, limit = 10)
    } yield (oId, entries)

    test.transact(transactor).asserting { case (oId, entries) =>
      entries should have size 1
      entries.head.entityType shouldBe EntityType.Organization
      entries.head.organizationId shouldBe Some(oId)
    }
  }
}
