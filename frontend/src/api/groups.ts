import { get, post, put, del } from './client';
import type { Id, Group, GroupPermission, CreateGroupRequest, UpdateGroupRequest, UpdateGroupPermissionsRequest, PaginatedGroupMembersResponse } from './types';

// Group CRUD
export async function getGroups(orgId: Id): Promise<Group[]> {
  return get<Group[]>(`/orgs/${orgId}/groups`);
}

export async function createGroup(orgId: Id, data: CreateGroupRequest): Promise<Id> {
  return post<Id>(`/orgs/${orgId}/groups`, data);
}

export async function getGroup(orgId: Id, groupId: Id): Promise<Group> {
  return get<Group>(`/orgs/${orgId}/groups/${groupId}`);
}

export async function updateGroup(orgId: Id, groupId: Id, data: UpdateGroupRequest): Promise<void> {
  return put<void>(`/orgs/${orgId}/groups/${groupId}`, data);
}

export async function deleteGroup(orgId: Id, groupId: Id): Promise<void> {
  return del(`/orgs/${orgId}/groups/${groupId}`);
}

// Group membership
export async function getGroupMembers(
  orgId: Id,
  groupId: Id,
  params: { search?: string; limit?: number; offset?: number } = {}
): Promise<PaginatedGroupMembersResponse> {
  const searchParams = new URLSearchParams();
  if (params.search) searchParams.set('search', params.search);
  if (params.limit !== undefined) searchParams.set('limit', String(params.limit));
  if (params.offset !== undefined) searchParams.set('offset', String(params.offset));
  const qs = searchParams.toString();
  return get<PaginatedGroupMembersResponse>(`/orgs/${orgId}/groups/${groupId}/members${qs ? `?${qs}` : ''}`);
}

export async function addGroupMember(orgId: Id, groupId: Id, userId: Id): Promise<void> {
  return post<void>(`/orgs/${orgId}/groups/${groupId}/members`, { userId });
}

export async function addGroupMembers(orgId: Id, groupId: Id, userIds: Id[]): Promise<{ addedCount: number }> {
  return post<{ addedCount: number }>(`/orgs/${orgId}/groups/${groupId}/members/batch`, { userIds });
}

export async function removeGroupMember(orgId: Id, groupId: Id, userId: Id): Promise<void> {
  return del(`/orgs/${orgId}/groups/${groupId}/members/${userId}`);
}

// Group permissions
export async function getGroupPermissions(orgId: Id, groupId: Id): Promise<GroupPermission[]> {
  return get<GroupPermission[]>(`/orgs/${orgId}/groups/${groupId}/permissions`);
}

export async function updateGroupPermissions(orgId: Id, groupId: Id, request: UpdateGroupPermissionsRequest): Promise<void> {
  return put<void>(`/orgs/${orgId}/groups/${groupId}/permissions`, request);
}
