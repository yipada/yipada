package yipada.flag.db

import yipada.flag.model.{SdkTelemetry, SdkTelemetryRecord}

trait TelemetryRepo[F[_]] {

  /** Record SDK telemetry - upserts based on unique combination of project, sdk, version, runtime, os, arch */
  def recordTelemetry(projectId: Int, telemetry: SdkTelemetry): F[Unit] =
    recordTelemetryCount(projectId, telemetry, count = 1L)

  /** Record SDK telemetry with an aggregated request count */
  def recordTelemetryCount(projectId: Int, telemetry: SdkTelemetry, count: Long): F[Unit]

  /** Get all telemetry records for a project */
  def getByProject(projectId: Int): F[List[SdkTelemetryRecord]]

  /** Get telemetry summary for a project (SDK names and their request counts) */
  def getSummaryByProject(projectId: Int): F[Map[String, Long]]
}
