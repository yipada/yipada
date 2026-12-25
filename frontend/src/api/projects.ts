import { get, post, put, del } from './client';
import type { Project, ProjectData, EnvironmentData, Id } from './types';

export async function getProjects(orgId: Id): Promise<Project[]> {
  return get<Project[]>(`/orgs/${orgId}/projects`);
}

export async function getProject(orgId: Id, projectId: Id): Promise<Project> {
  return get<Project>(`/orgs/${orgId}/projects/${projectId}`);
}

export async function createProject(
  orgId: Id,
  data: ProjectData & { environments?: EnvironmentData[] },
): Promise<Id> {
  return post<Id>(`/orgs/${orgId}/projects`, data);
}

export async function updateProject(orgId: Id, projectId: Id, data: ProjectData): Promise<void> {
  return put<void>(`/orgs/${orgId}/projects/${projectId}`, data);
}

export async function deleteProject(orgId: Id, projectId: Id): Promise<void> {
  return del(`/orgs/${orgId}/projects/${projectId}`);
}
