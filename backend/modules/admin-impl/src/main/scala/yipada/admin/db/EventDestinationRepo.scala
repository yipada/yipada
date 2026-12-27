package yipada.admin.db

import yipada.admin.events.EventType
import yipada.core.db.RepositoryError
import yipada.core.model.{EnvId, OrgId, ProjectId, UserId}

import java.time.Instant

case class EventDestination(
    id: Int,
    orgId: OrgId,
    projectId: ProjectId,
    environmentId: Option[EnvId],
    destinationType: DestinationType,
    name: String,
    configJson: String,
    enabled: Boolean,
    secretCurrent: String,
    secretPrevious: Option[String],
    timeoutMs: Int,
    maxAttempts: Option[Int],
)

case class ProjectWebhookWrite(
    name: String,
    projectId: ProjectId,
    environmentId: Option[EnvId],
    configJson: String,
    enabled: Boolean,
    secretCurrent: String,
    timeoutMs: Int,
    maxAttempts: Option[Int],
    eventTypes: List[EventType],
    createdBy: UserId,
)

case class ProjectWebhook(
    id: Int,
    orgId: OrgId,
    projectId: ProjectId,
    environmentId: Option[EnvId],
    name: String,
    configJson: String,
    enabled: Boolean,
    secretCurrent: String,
    secretPrevious: Option[String],
    oldSecretValidUntil: Option[Instant],
    disabledBySystem: Boolean,
    disabledReason: Option[String],
    disabledAt: Option[Instant],
    timeoutMs: Int,
    maxAttempts: Option[Int],
    eventTypes: List[EventType],
    createdAt: Instant,
    updatedAt: Instant,
)

case class SlackDestinationWrite(
    name: String,
    projectId: ProjectId,
    environmentId: Option[EnvId],
    webhookUrl: String,
    enabled: Boolean,
    eventTypes: List[EventType],
    createdBy: UserId,
    teamId: Option[String] = None,
    teamName: Option[String] = None,
    channelId: Option[String] = None,
    channelName: Option[String] = None,
)

case class SlackDestinationUpdate(
    name: String,
    projectId: ProjectId,
    environmentId: Option[EnvId],
    enabled: Boolean,
    eventTypes: List[EventType],
)

case class SlackDestination(
    id: Int,
    orgId: OrgId,
    projectId: ProjectId,
    environmentId: Option[EnvId],
    name: String,
    webhookUrl: String,
    enabled: Boolean,
    disabledBySystem: Boolean,
    disabledReason: Option[String],
    disabledAt: Option[Instant],
    eventTypes: List[EventType],
    createdAt: Instant,
    updatedAt: Instant,
    teamId: Option[String] = None,
    teamName: Option[String] = None,
    channelId: Option[String] = None,
    channelName: Option[String] = None,
)

trait EventDestinationRepo[F[_]] {
  def listSubscribed(
      orgId: OrgId,
      projectId: ProjectId,
      environmentId: Option[EnvId],
      eventType: EventType,
  ): F[List[EventDestination]]

  def listProjectWebhooks(orgId: OrgId, projectId: ProjectId): F[List[ProjectWebhook]]
  def getProjectWebhook(orgId: OrgId, projectId: ProjectId, destinationId: Int): F[Option[ProjectWebhook]]
  def createProjectWebhook(orgId: OrgId, write: ProjectWebhookWrite): F[Either[RepositoryError, Int]]
  def updateProjectWebhook(
      orgId: OrgId,
      projectId: ProjectId,
      destinationId: Int,
      write: ProjectWebhookWrite,
  ): F[Either[RepositoryError, Boolean]]
  def rotateProjectWebhookSecret(
      orgId: OrgId,
      projectId: ProjectId,
      destinationId: Int,
      newSecret: String,
      leewayHours: Int,
  ): F[Either[RepositoryError, Boolean]]
  def completeProjectWebhookSecretRotation(
      orgId: OrgId,
      projectId: ProjectId,
      destinationId: Int,
  ): F[Either[RepositoryError, Boolean]]
  def abortProjectWebhookSecretRotation(
      orgId: OrgId,
      projectId: ProjectId,
      destinationId: Int,
  ): F[Either[RepositoryError, Boolean]]
  def deleteProjectWebhook(orgId: OrgId, projectId: ProjectId, destinationId: Int): F[Boolean]

  def listSlackDestinations(orgId: OrgId, projectId: ProjectId): F[List[SlackDestination]]
  def getSlackDestination(orgId: OrgId, projectId: ProjectId, destinationId: Int): F[Option[SlackDestination]]
  def createSlackDestination(orgId: OrgId, write: SlackDestinationWrite): F[Either[RepositoryError, Int]]
  def updateSlackDestination(
      orgId: OrgId,
      projectId: ProjectId,
      destinationId: Int,
      update: SlackDestinationUpdate,
  ): F[Either[RepositoryError, Boolean]]
  def deleteSlackDestination(orgId: OrgId, projectId: ProjectId, destinationId: Int): F[Boolean]
  def countIntegrationsByOrg(orgId: OrgId): F[Int]
}
