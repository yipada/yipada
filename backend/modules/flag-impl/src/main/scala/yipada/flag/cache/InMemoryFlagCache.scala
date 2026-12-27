package yipada.flag.cache

import cats.effect.{Ref, Sync}
import cats.syntax.flatMap.*
import cats.syntax.functor.*
import yipada.core.Crypto
import yipada.flag.model.Environment

// Note: Crypto is still used for ETag calculation (hashing environment data)

/** Combined cache state for atomic operations */
private[cache] case class CacheState(
    envById: Map[Int, Environment],
    apiKeyToEnvId: Map[String, Int],
    etagByEnvId: Map[Int, String],
)

private[cache] object CacheState {
  val empty: CacheState = CacheState(Map.empty, Map.empty, Map.empty)
}

class InMemoryFlagCache[F[_]: Sync](
    stateRef: Ref[F, CacheState]
) extends FlagCache[F] {

  override def getEnvironmentByApiKey(apiKey: String): F[Option[Environment]] =
    stateRef.get.map { state =>
      state.apiKeyToEnvId.get(apiKey).flatMap(state.envById.get)
    }

  override def getOrLoadByApiKey(apiKey: String, loader: String => F[Option[Environment]]): F[Option[Environment]] =
    getEnvironmentByApiKey(apiKey).flatMap {
      case Some(env) => Sync[F].pure(Some(env))
      case None      =>
        // Cache miss - load from database
        loader(apiKey).flatMap {
          case Some(env) =>
            storeEnvironment(env).map(_ => Some(env))
          case None =>
            Sync[F].pure(None)
        }
    }

  override def storeEnvironment(environment: Environment): F[Unit] = {
    val etag = calculateETag(environment)
    stateRef.update { state =>
      state.copy(
        envById = state.envById.updated(environment.id, environment),
        apiKeyToEnvId = environment.apiKeys.foldLeft(state.apiKeyToEnvId)((m, key) => m.updated(key, environment.id)),
        etagByEnvId = state.etagByEnvId.updated(environment.id, etag),
      )
    }
  }

  override def invalidateEnvironment(envId: Int): F[Unit] =
    stateRef.update { state =>
      state.envById.get(envId) match {
        case Some(env) =>
          state.copy(
            envById = state.envById.removed(envId),
            apiKeyToEnvId = env.apiKeys.foldLeft(state.apiKeyToEnvId)((m, key) => m.removed(key)),
            etagByEnvId = state.etagByEnvId.removed(envId),
          )
        case None =>
          // Environment not in cache, nothing to do
          state
      }
    }

  override def getETag(apiKey: String): F[Option[String]] =
    stateRef.get.map { state =>
      state.apiKeyToEnvId.get(apiKey).flatMap(state.etagByEnvId.get)
    }

  override def storeAll(environments: List[Environment]): F[Unit] = {
    val envMap    = environments.map(e => e.id -> e).toMap
    val apiKeyMap = environments.flatMap(e => e.apiKeys.map(_ -> e.id)).toMap
    val etagMap   = environments.map(e => e.id -> calculateETag(e)).toMap
    stateRef.set(CacheState(envMap, apiKeyMap, etagMap))
  }

  override def clear: F[Unit] =
    stateRef.set(CacheState.empty)

  /** Number of cached environments (for health/readiness checks). */
  def cachedEnvironmentCount: F[Int] =
    stateRef.get.map(_.envById.size)

  /** Whether at least one environment is cached. */
  def hasCachedData: F[Boolean] =
    cachedEnvironmentCount.map(_ > 0)

  private def calculateETag(environment: Environment): String =
    // Hash the environment data to create a stable ETag
    // Using toString as a simple deterministic representation
    Crypto.sha256(environment.toString)
}

object InMemoryFlagCache {
  def create[F[_]: Sync]: F[InMemoryFlagCache[F]] =
    Ref.of[F, CacheState](CacheState.empty).map(new InMemoryFlagCache[F](_))
}
