package yipada.flag.db

import yipada.flag.model.Environment

trait FlagRepo[F[_]] {
  def listAll: F[List[Environment]]

  /** Get a single environment by API key (clear text) */
  def getByApiKey(apiKey: String): F[Option[Environment]]

  /** Update last_used_at timestamp for an API key */
  def updateApiKeyLastUsed(apiKey: String): F[Unit]

  /** Record observed context keys for a project (upserts with last_seen_at) */
  def recordObservedKeys(projectId: Int, keys: Set[String]): F[Unit]
}
