import { get } from './client';
import type { Id, ProjectTelemetry } from './types';

/**
 * Get SDK telemetry data for a project.
 */
export async function getProjectTelemetry(orgId: Id, projectId: Id): Promise<ProjectTelemetry> {
  return get<ProjectTelemetry>(`/orgs/${orgId}/projects/${projectId}/telemetry`);
}
