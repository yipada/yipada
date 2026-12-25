import { del, get, post, put } from './client';
import type {
  Id,
  SlackInstallUrlResponse,
  SlackIntegration,
  SlackTestResponse,
  UpdateSlackIntegrationRequest,
} from './types';

export async function listSlackIntegrations(orgId: Id, projectId: Id): Promise<SlackIntegration[]> {
  return get<SlackIntegration[]>(`/orgs/${orgId}/projects/${projectId}/slack-integrations`);
}

export async function getSlackIntegration(orgId: Id, projectId: Id, slackId: Id): Promise<SlackIntegration> {
  return get<SlackIntegration>(`/orgs/${orgId}/projects/${projectId}/slack-integrations/${slackId}`);
}

export async function getSlackInstallUrl(orgId: Id, projectId: Id): Promise<SlackInstallUrlResponse> {
  return post<SlackInstallUrlResponse>(`/orgs/${orgId}/projects/${projectId}/slack-integrations/install`);
}

export async function updateSlackIntegration(
  orgId: Id,
  projectId: Id,
  slackId: Id,
  data: UpdateSlackIntegrationRequest
): Promise<void> {
  return put<void>(`/orgs/${orgId}/projects/${projectId}/slack-integrations/${slackId}`, data);
}

export async function deleteSlackIntegration(orgId: Id, projectId: Id, slackId: Id): Promise<void> {
  return del(`/orgs/${orgId}/projects/${projectId}/slack-integrations/${slackId}`);
}

export async function testSlackIntegration(
  orgId: Id,
  projectId: Id,
  slackId: Id
): Promise<SlackTestResponse> {
  return post<SlackTestResponse>(`/orgs/${orgId}/projects/${projectId}/slack-integrations/${slackId}/test`);
}
