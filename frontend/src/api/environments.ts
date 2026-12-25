import { get, post, put, del } from './client';
import type { Environment, EnvironmentData, Id } from './types';

export async function getEnvironments(orgId: Id, projectId: Id): Promise<Environment[]> {
  return get<Environment[]>(`/orgs/${orgId}/projects/${projectId}/environments`);
}

export async function getEnvironment(orgId: Id, projectId: Id, envId: Id): Promise<Environment> {
  return get<Environment>(`/orgs/${orgId}/projects/${projectId}/environments/${envId}`);
}

export async function createEnvironment(orgId: Id, projectId: Id, data: EnvironmentData): Promise<Id> {
  return post<Id>(`/orgs/${orgId}/projects/${projectId}/environments`, data);
}

export async function updateEnvironment(orgId: Id, projectId: Id, envId: Id, data: EnvironmentData): Promise<void> {
  return put<void>(`/orgs/${orgId}/projects/${projectId}/environments/${envId}`, data);
}

export async function deleteEnvironment(orgId: Id, projectId: Id, envId: Id): Promise<void> {
  return del(`/orgs/${orgId}/projects/${projectId}/environments/${envId}`);
}

export async function reorderEnvironments(orgId: Id, projectId: Id, envIds: Id[]): Promise<void> {
  return put<void>(`/orgs/${orgId}/projects/${projectId}/environments/reorder`, envIds);
}
