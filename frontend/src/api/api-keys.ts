import { get, post } from './client';
import type {
  ApiKeyStatusResponse,
  RotateApiKeyRequest,
  RotateApiKeyResponse,
  AbortRotationResponse,
  Id
} from './types';

/** Get the API key status for an environment (current key + rotation status) */
export async function getApiKeyStatus(orgId: Id, projectId: Id, envId: Id): Promise<ApiKeyStatusResponse> {
  return get<ApiKeyStatusResponse>(`/orgs/${orgId}/projects/${projectId}/environments/${envId}/api-keys/status`);
}

/** Rotate the API key for an environment */
export async function rotateApiKey(
  orgId: Id,
  projectId: Id,
  envId: Id,
  request: RotateApiKeyRequest = {}
): Promise<RotateApiKeyResponse> {
  return post<RotateApiKeyResponse>(
    `/orgs/${orgId}/projects/${projectId}/environments/${envId}/api-keys/rotate`,
    request
  );
}

/** Abort an in-progress rotation */
export async function abortApiKeyRotation(
  orgId: Id,
  projectId: Id,
  envId: Id
): Promise<AbortRotationResponse> {
  return post<AbortRotationResponse>(
    `/orgs/${orgId}/projects/${projectId}/environments/${envId}/api-keys/abort-rotation`,
    {}
  );
}

/** Complete rotation immediately (revoke old key) */
export async function completeApiKeyRotation(
  orgId: Id,
  projectId: Id,
  envId: Id
): Promise<{ success: boolean }> {
  return post<{ success: boolean }>(
    `/orgs/${orgId}/projects/${projectId}/environments/${envId}/api-keys/complete-rotation`,
    {}
  );
}
