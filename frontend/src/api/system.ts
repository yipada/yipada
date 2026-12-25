import { del, get, post } from './client';
import type {
  SystemStatsResponse,
  PaginatedUsersResponse,
  PaginatedOrganizationsResponse,
  PaginatedConnectionsResponse,
  PaginationParams,
  OrgUsageResponse,
  OrgTelemetryResponse,
  SystemDashboardResponse,
  DeletionPreviewResponse,
  PasswordResetLinkResponse,
} from './types';

export async function getSystemStats(): Promise<SystemStatsResponse> {
  return get<SystemStatsResponse>('/system/stats');
}

export async function getSystemUsers(params: PaginationParams = {}): Promise<PaginatedUsersResponse> {
  const searchParams = new URLSearchParams();
  if (params.limit !== undefined) searchParams.set('limit', params.limit.toString());
  if (params.offset !== undefined) searchParams.set('offset', params.offset.toString());
  const query = searchParams.toString();
  return get<PaginatedUsersResponse>(`/system/users${query ? `?${query}` : ''}`);
}

export async function getSystemOrganizations(params: PaginationParams = {}): Promise<PaginatedOrganizationsResponse> {
  const searchParams = new URLSearchParams();
  if (params.limit !== undefined) searchParams.set('limit', params.limit.toString());
  if (params.offset !== undefined) searchParams.set('offset', params.offset.toString());
  const query = searchParams.toString();
  return get<PaginatedOrganizationsResponse>(`/system/organizations${query ? `?${query}` : ''}`);
}

export interface ConnectionsFilterParams extends PaginationParams {
  organizationId?: number;
}

export async function getSystemConnections(params: ConnectionsFilterParams = {}): Promise<PaginatedConnectionsResponse> {
  const searchParams = new URLSearchParams();
  if (params.limit !== undefined) searchParams.set('limit', params.limit.toString());
  if (params.offset !== undefined) searchParams.set('offset', params.offset.toString());
  if (params.organizationId !== undefined) searchParams.set('organizationId', params.organizationId.toString());
  const query = searchParams.toString();
  return get<PaginatedConnectionsResponse>(`/system/connections${query ? `?${query}` : ''}`);
}

export async function getOrganizationUsage(orgId: number): Promise<OrgUsageResponse> {
  return get<OrgUsageResponse>(`/system/organizations/${orgId}/usage`);
}

export async function getOrganizationTelemetry(orgId: number): Promise<OrgTelemetryResponse> {
  return get<OrgTelemetryResponse>(`/system/organizations/${orgId}/telemetry`);
}

export async function getSystemDashboard(): Promise<SystemDashboardResponse> {
  return get<SystemDashboardResponse>('/system/dashboard');
}

export async function deleteSystemUser(userId: number): Promise<void> {
  return del(`/system/users/${userId}`);
}

export async function getSystemUserDeletionPreview(userId: number): Promise<DeletionPreviewResponse> {
  return get<DeletionPreviewResponse>(`/system/users/${userId}/deletion-preview`);
}

export async function createPasswordResetLink(userId: number): Promise<PasswordResetLinkResponse> {
  return post<PasswordResetLinkResponse>(`/system/users/${userId}/password-reset-link`, {});
}
