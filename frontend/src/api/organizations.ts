import { get, post, put, del } from './client';
import type { Organization, OrganizationData, Id, PaginatedMembersResponse, Invitation, InvitationCreateRequest, InvitationCreateResponse } from './types';

export async function getOrganizations(): Promise<Organization[]> {
  return get<Organization[]>('/orgs');
}

export async function getOrganization(orgId: Id): Promise<Organization> {
  return get<Organization>(`/orgs/${orgId}`);
}

export async function createOrganization(data: OrganizationData): Promise<Id> {
  return post<Id>('/orgs', data);
}

export async function updateOrganization(orgId: Id, data: OrganizationData): Promise<void> {
  return put<void>(`/orgs/${orgId}`, data);
}

export async function deleteOrganization(orgId: Id): Promise<void> {
  return del(`/orgs/${orgId}`);
}

// Organization Members
export async function getOrgMembers(
  orgId: Id,
  params: { search?: string; limit?: number; offset?: number } = {}
): Promise<PaginatedMembersResponse> {
  const searchParams = new URLSearchParams();
  if (params.search) searchParams.set('search', params.search);
  if (params.limit !== undefined) searchParams.set('limit', String(params.limit));
  if (params.offset !== undefined) searchParams.set('offset', String(params.offset));
  const qs = searchParams.toString();
  return get<PaginatedMembersResponse>(`/orgs/${orgId}/members${qs ? `?${qs}` : ''}`);
}

export async function updateMemberGroups(orgId: Id, userId: Id, groupIds: Id[]): Promise<void> {
  return put<void>(`/orgs/${orgId}/members/${userId}/groups`, { groupIds });
}

export async function removeMember(orgId: Id, userId: Id): Promise<void> {
  return del(`/orgs/${orgId}/members/${userId}`);
}

// Organization Invitations
export async function getInvitations(orgId: Id): Promise<Invitation[]> {
  return get<Invitation[]>(`/orgs/${orgId}/invitations`);
}

export async function createInvitation(orgId: Id, data: InvitationCreateRequest): Promise<InvitationCreateResponse> {
  return post<InvitationCreateResponse>(`/orgs/${orgId}/invitations`, data);
}

export async function revokeInvitation(orgId: Id, invitationId: Id): Promise<void> {
  return del(`/orgs/${orgId}/invitations/${invitationId}`);
}

export async function resendInvitation(orgId: Id, invitationId: Id): Promise<void> {
  return post<void>(`/orgs/${orgId}/invitations/${invitationId}/resend`, {});
}
