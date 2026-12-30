package yipada.admin.db.psql

import org.typelevel.doobie.implicits.*

//noinspection TypeAnnotation
class ApiKeyRepoPsqlTest extends RepoTest {

  val orgRepo     = OrganizationRepoPsql()
  val projectRepo = ProjectRepoPsql()
  val envRepo     = EnvironmentRepoPsql()
  val repo        = ApiKeyRepoPsql(testEncryptionService)

  case class SetupResult(orgId: Int, projectId: Int, envId: Int)

  def setupProject =
    for {
      oId <- orgRepo.insert(org1).orError
      pId <- projectRepo.insert(oId, project1).orRepoError
      eId <- envRepo.insert(oId, pId, env1).orRepoError
    } yield SetupResult(oId.value, pId.value, eId.value)

  it should "create initial api key" in {
    val test = for {
      ids <- setupProject
      id  <- repo.createInitialKey(orgId(ids.orgId), projectId(ids.projectId), envId(ids.envId), apiKey1).orError
    } yield id

    test.transact(transactor).asserting { result =>
      result shouldBe apiKeyId(1)
    }
  }

  it should "get primary key" in {
    val test = for {
      ids     <- setupProject
      _       <- repo.createInitialKey(orgId(ids.orgId), projectId(ids.projectId), envId(ids.envId), apiKey1).orError
      primary <- repo.getPrimaryKey(orgId(ids.orgId), projectId(ids.projectId), envId(ids.envId))
    } yield primary

    test.transact(transactor).asserting { primary =>
      primary shouldBe defined
      primary.get.data.tokenPrefix shouldBe apiKey1.tokenPrefix
      primary.get.data.isPrimary shouldBe true
    }
  }

  it should "list api keys" in {
    val test = for {
      ids <- setupProject
      _   <- repo.createInitialKey(orgId(ids.orgId), projectId(ids.projectId), envId(ids.envId), apiKey1).orError
      res <- repo.list(orgId(ids.orgId), projectId(ids.projectId), envId(ids.envId))
    } yield res

    test.transact(transactor).asserting { res =>
      res should have size 1
      res.head.data.tokenPrefix shouldBe apiKey1.tokenPrefix
      res.head.data.isPrimary shouldBe true
    }
  }

  it should "rotate api key" in {
    val test = for {
      ids       <- setupProject
      _         <- repo.createInitialKey(orgId(ids.orgId), projectId(ids.projectId), envId(ids.envId), apiKey1).orError
      rotateRes <- repo
        .rotate(orgId(ids.orgId), projectId(ids.projectId), envId(ids.envId), "newtoken123", "newt", 24)
        .orError
      keys        <- repo.list(orgId(ids.orgId), projectId(ids.projectId), envId(ids.envId))
      primaryKey  <- repo.getPrimaryKey(orgId(ids.orgId), projectId(ids.projectId), envId(ids.envId))
      rotatingOut <- repo.getRotatingOutKey(orgId(ids.orgId), projectId(ids.projectId), envId(ids.envId))
    } yield (rotateRes, keys, primaryKey, rotatingOut)

    test.transact(transactor).asserting { (rotateRes, keys, primaryKey, rotatingOut) =>
      rotateRes.newTokenPrefix shouldBe "newt"
      keys should have size 2
      primaryKey shouldBe defined
      primaryKey.get.data.tokenPrefix shouldBe "newt"
      primaryKey.get.data.isPrimary shouldBe true
      rotatingOut shouldBe defined
      rotatingOut.get.data.tokenPrefix shouldBe apiKey1.tokenPrefix
      rotatingOut.get.data.isPrimary shouldBe false
    }
  }

  it should "abort rotation" in {
    val test = for {
      ids <- setupProject
      _   <- repo.createInitialKey(orgId(ids.orgId), projectId(ids.projectId), envId(ids.envId), apiKey1).orError
      _ <- repo.rotate(orgId(ids.orgId), projectId(ids.projectId), envId(ids.envId), "newtoken123", "newt", 24).orError
      abortRes   <- repo.abortRotation(orgId(ids.orgId), projectId(ids.projectId), envId(ids.envId)).orError
      keys       <- repo.list(orgId(ids.orgId), projectId(ids.projectId), envId(ids.envId))
      primaryKey <- repo.getPrimaryKey(orgId(ids.orgId), projectId(ids.projectId), envId(ids.envId))
    } yield (abortRes, keys, primaryKey)

    test.transact(transactor).asserting { (abortRes, keys, primaryKey) =>
      abortRes.success shouldBe true
      keys should have size 1
      primaryKey shouldBe defined
      primaryKey.get.data.tokenPrefix shouldBe apiKey1.tokenPrefix
      primaryKey.get.data.isPrimary shouldBe true
    }
  }

  it should "complete rotation" in {
    val test = for {
      ids <- setupProject
      _   <- repo.createInitialKey(orgId(ids.orgId), projectId(ids.projectId), envId(ids.envId), apiKey1).orError
      _ <- repo.rotate(orgId(ids.orgId), projectId(ids.projectId), envId(ids.envId), "newtoken123", "newt", 24).orError
      _ <- repo.completeRotation(orgId(ids.orgId), projectId(ids.projectId), envId(ids.envId)).orError
      keys        <- repo.list(orgId(ids.orgId), projectId(ids.projectId), envId(ids.envId))
      rotatingOut <- repo.getRotatingOutKey(orgId(ids.orgId), projectId(ids.projectId), envId(ids.envId))
    } yield (keys, rotatingOut)

    test.transact(transactor).asserting { (keys, rotatingOut) =>
      keys should have size 1
      keys.head.data.tokenPrefix shouldBe "newt"
      rotatingOut shouldBe empty
    }
  }

  it should "refuse a second rotation while one is in progress" in {
    val test = for {
      ids <- setupProject
      _   <- repo.createInitialKey(orgId(ids.orgId), projectId(ids.projectId), envId(ids.envId), apiKey1).orError
      _ <- repo.rotate(orgId(ids.orgId), projectId(ids.projectId), envId(ids.envId), "newtoken123", "newt", 24).orError
      second <- repo.rotate(orgId(ids.orgId), projectId(ids.projectId), envId(ids.envId), "other456", "othe", 24)
      keys   <- repo.list(orgId(ids.orgId), projectId(ids.projectId), envId(ids.envId))
      // would throw if two rotating-out keys existed
      rotatingOut <- repo.getRotatingOutKey(orgId(ids.orgId), projectId(ids.projectId), envId(ids.envId))
    } yield (second, keys, rotatingOut)

    test.transact(transactor).asserting { (second, keys, rotatingOut) =>
      second.isLeft shouldBe true
      keys should have size 2
      rotatingOut shouldBe defined
    }
  }
}
