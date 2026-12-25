import { get, post } from './client';
import type { Id, PaginatedDeletedFlagsResponse, PaginatedVersionsResponse } from './types';

export async function listRulesVersions(
  orgId: Id,
  projectId: Id,
  flagId: Id,
  envId: Id,
  params: { limit?: number; offset?: number } = {}
): Promise<PaginatedVersionsResponse> {
  const searchParams = new URLSearchParams();
  if (params.limit !== undefined) searchParams.set('limit', String(params.limit));
  if (params.offset !== undefined) searchParams.set('offset', String(params.offset));
  const qs = searchParams.toString();
  return get<PaginatedVersionsResponse>(
    `/orgs/${orgId}/projects/${projectId}/flags/${flagId}/environments/${envId}/rules/versions${qs ? `?${qs}` : ''}`
  );
}

export async function rollbackRules(
  orgId: Id,
  projectId: Id,
  flagId: Id,
  envId: Id,
  version: number
): Promise<void> {
  return post<void>(
    `/orgs/${orgId}/projects/${projectId}/flags/${flagId}/environments/${envId}/rules/versions/${version}/rollback`
  );
}

export async function listDeletedFlags(
  orgId: Id,
  projectId: Id,
  params: { search?: string; limit?: number; offset?: number } = {}
): Promise<PaginatedDeletedFlagsResponse> {
  const searchParams = new URLSearchParams();
  if (params.search) searchParams.set('search', params.search);
  if (params.limit !== undefined) searchParams.set('limit', String(params.limit));
  if (params.offset !== undefined) searchParams.set('offset', String(params.offset));
  const qs = searchParams.toString();
  return get<PaginatedDeletedFlagsResponse>(
    `/orgs/${orgId}/projects/${projectId}/flags/deleted${qs ? `?${qs}` : ''}`
  );
}

export async function restoreFlag(
  orgId: Id,
  projectId: Id,
  flagId: Id
): Promise<void> {
  return post<void>(`/orgs/${orgId}/projects/${projectId}/flags/${flagId}/restore`);
}
