import { del, get, post, put } from './client';
import type {
  WebhookAbortRotationResponse,
  WebhookCompleteRotationResponse,
  CreateProjectWebhookRequest,
  DeliveryAttemptResponse,
  Id,
  PaginatedDeliveryLogResponse,
  ProjectWebhook,
  RotateWebhookSecretRequest,
  WebhookDraftTestRequest,
  UpdateProjectWebhookRequest,
  WebhookSecretResponse,
  WebhookTestResponse,
} from './types';

export async function listProjectWebhooks(orgId: Id, projectId: Id): Promise<ProjectWebhook[]> {
  return get<ProjectWebhook[]>(`/orgs/${orgId}/projects/${projectId}/webhooks`);
}

export async function getProjectWebhook(orgId: Id, projectId: Id, webhookId: Id): Promise<ProjectWebhook> {
  return get<ProjectWebhook>(`/orgs/${orgId}/projects/${projectId}/webhooks/${webhookId}`);
}

export async function createProjectWebhook(
  orgId: Id,
  projectId: Id,
  data: CreateProjectWebhookRequest
): Promise<ProjectWebhook> {
  return post<ProjectWebhook>(`/orgs/${orgId}/projects/${projectId}/webhooks`, data);
}

export async function updateProjectWebhook(
  orgId: Id,
  projectId: Id,
  webhookId: Id,
  data: UpdateProjectWebhookRequest
): Promise<void> {
  return put<void>(`/orgs/${orgId}/projects/${projectId}/webhooks/${webhookId}`, data);
}

export async function deleteProjectWebhook(orgId: Id, projectId: Id, webhookId: Id): Promise<void> {
  return del(`/orgs/${orgId}/projects/${projectId}/webhooks/${webhookId}`);
}

export async function rotateProjectWebhookSecret(
  orgId: Id,
  projectId: Id,
  webhookId: Id,
  data: RotateWebhookSecretRequest
): Promise<WebhookSecretResponse> {
  return post<WebhookSecretResponse>(`/orgs/${orgId}/projects/${projectId}/webhooks/${webhookId}/signing-secret/rotate`, data);
}

export async function getProjectWebhookSecret(
  orgId: Id,
  projectId: Id,
  webhookId: Id
): Promise<WebhookSecretResponse> {
  return get<WebhookSecretResponse>(`/orgs/${orgId}/projects/${projectId}/webhooks/${webhookId}/signing-secret`);
}

export async function abortProjectWebhookSecretRotation(
  orgId: Id,
  projectId: Id,
  webhookId: Id
): Promise<WebhookAbortRotationResponse> {
  return post<WebhookAbortRotationResponse>(`/orgs/${orgId}/projects/${projectId}/webhooks/${webhookId}/signing-secret/abort-rotation`);
}

export async function completeProjectWebhookSecretRotation(
  orgId: Id,
  projectId: Id,
  webhookId: Id
): Promise<WebhookCompleteRotationResponse> {
  return post<WebhookCompleteRotationResponse>(`/orgs/${orgId}/projects/${projectId}/webhooks/${webhookId}/signing-secret/complete-rotation`);
}

export async function testProjectWebhook(
  orgId: Id,
  projectId: Id,
  webhookId: Id
): Promise<WebhookTestResponse> {
  return post<WebhookTestResponse>(`/orgs/${orgId}/projects/${projectId}/webhooks/${webhookId}/test`);
}

export async function testProjectWebhookDraft(
  orgId: Id,
  projectId: Id,
  data: WebhookDraftTestRequest
): Promise<WebhookTestResponse> {
  return post<WebhookTestResponse>(`/orgs/${orgId}/projects/${projectId}/webhooks/test`, data);
}

export async function listWebhookDeliveries(
  orgId: Id,
  projectId: Id,
  webhookId: Id,
  limit?: number,
  offset?: number
): Promise<PaginatedDeliveryLogResponse> {
  const params = new URLSearchParams();
  if (limit != null) params.set('limit', String(limit));
  if (offset != null) params.set('offset', String(offset));
  const qs = params.toString();
  return get<PaginatedDeliveryLogResponse>(
    `/orgs/${orgId}/projects/${projectId}/webhooks/${webhookId}/deliveries${qs ? `?${qs}` : ''}`
  );
}

export async function listWebhookDeliveryAttempts(
  orgId: Id,
  projectId: Id,
  webhookId: Id,
  deliveryId: number
): Promise<DeliveryAttemptResponse[]> {
  return get<DeliveryAttemptResponse[]>(
    `/orgs/${orgId}/projects/${projectId}/webhooks/${webhookId}/deliveries/${deliveryId}/attempts`
  );
}
