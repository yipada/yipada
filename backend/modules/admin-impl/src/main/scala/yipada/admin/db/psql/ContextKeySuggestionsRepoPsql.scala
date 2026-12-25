package yipada.admin.db.psql

import org.typelevel.doobie.*
import org.typelevel.doobie.implicits.*
import yipada.admin.db.ContextKeySuggestionsRepo
import yipada.admin.http.ContextKeySuggestion
import yipada.core.model.{OrgId, ProjectId}

class ContextKeySuggestionsRepoPsql extends ContextKeySuggestionsRepo[ConnectionIO] with DoobieOps {

  override def getSuggestions(orgId: OrgId, projectId: ProjectId): ConnectionIO[List[ContextKeySuggestion]] =
    sql"""SELECT ock.key, ock.last_seen_at
         |FROM observed_context_keys ock
         |JOIN projects p ON ock.project_id = p.id
         |WHERE ock.project_id = $projectId
         |  AND p.organization_id = $orgId
         |ORDER BY ock.last_seen_at DESC
    """.stripMargin.query[ContextKeySuggestion].to[List]
}
