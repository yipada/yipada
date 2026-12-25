package yipada.flag.cache

import yipada.flag.model.Environment

trait FlagCache[F[_]] {

  /** Get environment by API key if already cached */
  def getEnvironmentByApiKey(apiKey: String): F[Option[Environment]]

  /**
   * Get environment by API key, loading from database if not cached.
   * This is the primary method for lazy loading.
   */
  def getOrLoadByApiKey(apiKey: String, loader: String => F[Option[Environment]]): F[Option[Environment]]

  /** Store a single environment in the cache */
  def storeEnvironment(environment: Environment): F[Unit]

  /** Invalidate a specific environment by its ID (removes from cache) */
  def invalidateEnvironment(envId: Int): F[Unit]

  /** Get ETag for an environment by API key (if cached) */
  def getETag(apiKey: String): F[Option[String]]

  /** Store all environments, replacing existing data */
  def storeAll(environments: List[Environment]): F[Unit]

  /** Clear all cached data */
  def clear: F[Unit]
}
