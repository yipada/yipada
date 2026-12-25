import { get, post, put, del } from './client';
import type { FeatureFlag, FeatureFlagData, Id, PaginatedFlagsResponse } from './types';

export async function getFlags(
  orgId: Id,
  projectId: Id,
  params: { search?: string; limit?: number; offset?: number } = {}
): Promise<PaginatedFlagsResponse> {
  const searchParams = new URLSearchParams();
  if (params.search) searchParams.set('search', params.search);
  if (params.limit !== undefined) searchParams.set('limit', String(params.limit));
  if (params.offset !== undefined) searchParams.set('offset', String(params.offset));
  const qs = searchParams.toString();
  return get<PaginatedFlagsResponse>(
    `/orgs/${orgId}/projects/${projectId}/flags${qs ? `?${qs}` : ''}`
  );
}

export async function getFlag(orgId: Id, projectId: Id, flagId: Id): Promise<FeatureFlag> {
  return get<FeatureFlag>(`/orgs/${orgId}/projects/${projectId}/flags/${flagId}`);
}

export async function createFlag(orgId: Id, projectId: Id, data: FeatureFlagData): Promise<Id> {
  return post<Id>(`/orgs/${orgId}/projects/${projectId}/flags`, data);
}

export async function updateFlag(orgId: Id, projectId: Id, flagId: Id, data: FeatureFlagData): Promise<void> {
  return put<void>(`/orgs/${orgId}/projects/${projectId}/flags/${flagId}`, data);
}

export async function deleteFlag(orgId: Id, projectId: Id, flagId: Id): Promise<void> {
  return del(`/orgs/${orgId}/projects/${projectId}/flags/${flagId}`);
}
