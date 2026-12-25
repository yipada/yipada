import { get, put } from './client';
import type { FlagEnabledStatus, FlagRules, Id } from './types';

export async function getFlagRules(
  orgId: Id,
  projectId: Id,
  flagId: Id,
  envId: Id
): Promise<FlagRules | null> {
  const result = await get<FlagRules | null>(
    `/orgs/${orgId}/projects/${projectId}/flags/${flagId}/environments/${envId}/rules`
  );
  return result;
}

export async function updateFlagRules(
  orgId: Id,
  projectId: Id,
  flagId: Id,
  envId: Id,
  rules: FlagRules
): Promise<void> {
  return put<void>(
    `/orgs/${orgId}/projects/${projectId}/flags/${flagId}/environments/${envId}/rules`,
    rules
  );
}

export async function getFlagEnabledStatus(
  orgId: Id,
  projectId: Id
): Promise<FlagEnabledStatus[]> {
  return get<FlagEnabledStatus[]>(
    `/orgs/${orgId}/projects/${projectId}/flags/enabled-status`
  );
}
