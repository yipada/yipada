package yipada.admin.db.psql

import cats.effect.Clock
import cats.syntax.all.*
import org.typelevel.doobie.*
import org.typelevel.doobie.implicits.*
import yipada.admin.db.{AbortRotationResult, ApiKeyRepo, RotationResult}
import yipada.admin.model.{ApiKey, ApiKeyData}
import yipada.core.model.{ApiKeyId, EnvId, OrgId, ProjectId}
import yipada.core.{Crypto, EncryptionService}

class ApiKeyRepoPsql(enc: EncryptionService, clock: Clock[ConnectionIO] = Clock[ConnectionIO])
    extends ApiKeyRepo[ConnectionIO]
    with DoobieOps {

  private case class ApiKeyRow(
      id: ApiKeyId,
      tokenPrefix: String,
      tokenHash: String,
      tokenEncrypted: String,
      isPrimary: Boolean,
      validUntil: Option[java.time.Instant],
      lastUsedAt: Option[java.time.Instant],
  )

  private def rowToApiKey(row: ApiKeyRow): ApiKey =
    ApiKey(
      row.id,
      ApiKeyData(
        tokenPrefix = row.tokenPrefix,
        token = enc.decrypt(row.tokenEncrypted),
        isPrimary = row.isPrimary,
        validUntil = row.validUntil,
        lastUsedAt = row.lastUsedAt,
      ),
    )

  override def createInitialKey(
      orgId: OrgId,
      projectId: ProjectId,
      envId: EnvId,
      apiKeyData: ApiKeyData,
  ): ConnectionIO[Either[String, ApiKeyId]] = {
    val tokenHash      = Crypto.sha256(apiKeyData.token)
    val tokenEncrypted = enc.encrypt(apiKeyData.token)
    clock.realTimeInstant.flatMap { ts =>
      sql"""INSERT INTO api_keys (environment_id, token_prefix, token_hash, token_encrypted, is_primary, valid_until, created_at)
           |SELECT $envId, ${apiKeyData.tokenPrefix}, $tokenHash, $tokenEncrypted, true, NULL, $ts
           |FROM environments e
           |JOIN projects p ON e.project_id = p.id
           |WHERE e.id = $envId
           |  AND e.project_id = $projectId
           |  AND p.organization_id = $orgId""".stripMargin.update
        .withUniqueGeneratedKeys[ApiKeyId]("id")
        .attemptSql
        .map(_.left.map(_.toString))
    }
  }

  override def getPrimaryKey(orgId: OrgId, projectId: ProjectId, envId: EnvId): ConnectionIO[Option[ApiKey]] =
    sql"""SELECT ak.id, ak.token_prefix, ak.token_hash, ak.token_encrypted, ak.is_primary, ak.valid_until, ak.last_used_at
         |FROM api_keys ak
         |JOIN environments e ON ak.environment_id = e.id
         |JOIN projects p ON e.project_id = p.id
         |WHERE ak.environment_id = $envId
         |  AND ak.is_primary = true
         |  AND e.project_id = $projectId
         |  AND p.organization_id = $orgId""".stripMargin.query[ApiKeyRow].option.map(_.map(rowToApiKey))

  override def getRotatingOutKey(orgId: OrgId, projectId: ProjectId, envId: EnvId): ConnectionIO[Option[ApiKey]] =
    sql"""SELECT ak.id, ak.token_prefix, ak.token_hash, ak.token_encrypted, ak.is_primary, ak.valid_until, ak.last_used_at
         |FROM api_keys ak
         |JOIN environments e ON ak.environment_id = e.id
         |JOIN projects p ON e.project_id = p.id
         |WHERE ak.environment_id = $envId
         |  AND ak.is_primary = false
         |  AND ak.valid_until IS NOT NULL
         |  AND ak.valid_until > now()
         |  AND e.project_id = $projectId
         |  AND p.organization_id = $orgId""".stripMargin.query[ApiKeyRow].option.map(_.map(rowToApiKey))

  override def rotate(
      orgId: OrgId,
      projectId: ProjectId,
      envId: EnvId,
      newToken: String,
      newTokenPrefix: String,
      leewayHours: Int,
  ): ConnectionIO[Either[String, RotationResult]] = {
    val newTokenHash      = Crypto.sha256(newToken)
    val newTokenEncrypted = enc.encrypt(newToken)
    clock.realTimeInstant.flatMap { ts =>
      val validUntil = ts.plusSeconds(leewayHours * 3600L)

      for {
        // First, clean up any expired keys
        _ <- cleanupExpiredKeys(envId)

        // A second rotation would leave two rotating-out keys and break status/abort/complete
        rotatingOutOpt <- getRotatingOutKey(orgId, projectId, envId)

        // Get the current primary key
        primaryKeyOpt <- getPrimaryKey(orgId, projectId, envId)

        result <- primaryKeyOpt match {
          case _ if rotatingOutOpt.isDefined =>
            Left("A rotation is already in progress; complete or abort it first").pure[ConnectionIO]
          case None             => Left("No primary key found for environment").pure[ConnectionIO]
          case Some(primaryKey) =>
            for {
              // Mark the current primary key as rotating-out
              _ <- sql"""UPDATE api_keys
                        |SET is_primary = false, valid_until = $validUntil
                        |WHERE id = ${primaryKey.id}""".stripMargin.update.run

              // Insert the new primary key
              newKeyId <-
                sql"""INSERT INTO api_keys (environment_id, token_prefix, token_hash, token_encrypted, is_primary, valid_until, created_at)
                               |SELECT $envId, $newTokenPrefix, $newTokenHash, $newTokenEncrypted, true, NULL, $ts
                               |FROM environments e
                               |JOIN projects p ON e.project_id = p.id
                               |WHERE e.id = $envId
                               |  AND e.project_id = $projectId
                               |  AND p.organization_id = $orgId""".stripMargin.update
                  .withUniqueGeneratedKeys[ApiKeyId]("id")
            } yield Right(RotationResult(newKeyId, newToken, newTokenPrefix, validUntil))
        }
      } yield result
    }
  }

  override def abortRotation(
      orgId: OrgId,
      projectId: ProjectId,
      envId: EnvId,
  ): ConnectionIO[Either[String, AbortRotationResult]] =
    for {
      // Get the rotating-out key (the old key that was demoted)
      rotatingOutKeyOpt <- getRotatingOutKey(orgId, projectId, envId)

      // Get the current primary key (the new key that was created during rotation)
      primaryKeyOpt <- getPrimaryKey(orgId, projectId, envId)

      result <- (rotatingOutKeyOpt, primaryKeyOpt) match {
        case (None, _) =>
          Left("No rotation in progress").pure[ConnectionIO]

        case (Some(rotatingOutKey), Some(primaryKey)) =>
          val newKeyWasUsed = primaryKey.data.lastUsedAt.isDefined
          for {
            // Delete the new key (current primary)
            _ <- sql"DELETE FROM api_keys WHERE id = ${primaryKey.id}".update.run

            // Restore the old key as primary
            _ <- sql"""UPDATE api_keys
                      |SET is_primary = true, valid_until = NULL
                      |WHERE id = ${rotatingOutKey.id}""".stripMargin.update.run
          } yield Right(AbortRotationResult(success = true, newKeyWasUsed = newKeyWasUsed))

        case (Some(_), None) =>
          // Edge case: rotating-out key exists but no primary - shouldn't happen
          Left("Invalid state: rotating-out key exists but no primary key").pure[ConnectionIO]
      }
    } yield result

  override def completeRotation(
      orgId: OrgId,
      projectId: ProjectId,
      envId: EnvId,
  ): ConnectionIO[Either[String, Unit]] =
    for {
      // Get the rotating-out key
      rotatingOutKeyOpt <- getRotatingOutKey(orgId, projectId, envId)

      result <- rotatingOutKeyOpt match {
        case None =>
          Left("No rotation in progress").pure[ConnectionIO]

        case Some(rotatingOutKey) =>
          // Delete the rotating-out key immediately
          sql"DELETE FROM api_keys WHERE id = ${rotatingOutKey.id}".update.run
            .as(Right(()))
      }
    } yield result

  override def cleanupExpiredKeys(envId: EnvId): ConnectionIO[Int] =
    sql"""DELETE FROM api_keys
         |WHERE environment_id = $envId
         |  AND is_primary = false
         |  AND valid_until IS NOT NULL
         |  AND valid_until <= now()""".stripMargin.update.run

  override def list(orgId: OrgId, projectId: ProjectId, envId: EnvId): ConnectionIO[List[ApiKey]] =
    sql"""SELECT ak.id, ak.token_prefix, ak.token_hash, ak.token_encrypted, ak.is_primary, ak.valid_until, ak.last_used_at
         |FROM api_keys ak
         |JOIN environments e ON ak.environment_id = e.id
         |JOIN projects p ON e.project_id = p.id
         |WHERE ak.environment_id = $envId
         |  AND e.project_id = $projectId
         |  AND p.organization_id = $orgId
         |  AND (ak.is_primary = true OR (ak.valid_until IS NOT NULL AND ak.valid_until > now()))
         |ORDER BY ak.is_primary DESC""".stripMargin.query[ApiKeyRow].to[List].map(_.map(rowToApiKey))
}
