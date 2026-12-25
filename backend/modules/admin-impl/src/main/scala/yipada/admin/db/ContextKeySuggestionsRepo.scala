package yipada.admin.db

import yipada.admin.http.ContextKeySuggestion
import yipada.core.model.{OrgId, ProjectId}

trait ContextKeySuggestionsRepo[F[_]] {
  def getSuggestions(orgId: OrgId, projectId: ProjectId): F[List[ContextKeySuggestion]]
}
