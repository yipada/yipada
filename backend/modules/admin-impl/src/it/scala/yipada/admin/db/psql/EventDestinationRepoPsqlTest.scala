package yipada.admin.db.psql

import cats.syntax.all.*
import org.typelevel.doobie.ConnectionIO
import org.typelevel.doobie.free.connection.raiseError
import org.typelevel.doobie.implicits.*

class EventDestinationRepoPsqlTest extends RepoTest {
  private val orgRepo         = OrganizationRepoPsql()
  private val projectRepo     = ProjectRepoPsql()
  private val destinationRepo = EventDestinationRepoPsql(testEncryptionService)

  private def insertProject(orgId: yipada.core.model.OrgId): ConnectionIO[yipada.core.model.ProjectId] =
    projectRepo.insert(orgId, project1).flatMap {
      case Right(id) => id.pure[ConnectionIO]
      case Left(err) => raiseError(new RuntimeException(err.userMessage))
    }

  "countIntegrationsByOrg" should "return 0 when no integrations exist" in {
    val test = for {
      orgId <- orgRepo.insert(org1).orError
      _     <- insertProject(orgId)
      count <- destinationRepo.countIntegrationsByOrg(orgId)
    } yield count

    test.transact(transactor).asserting { count =>
      count shouldBe 0
    }
  }
}
