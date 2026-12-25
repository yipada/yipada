import { type APIRequestContext } from '@playwright/test';

const API_BASE = 'http://localhost:5173/api/v1';

/**
 * Get an access token for the given user credentials.
 */
export async function getAccessToken(
  request: APIRequestContext,
  email: string,
  password: string,
): Promise<string> {
  const res = await request.post(`${API_BASE}/auth/login`, {
    data: { email, password },
  });
  if (!res.ok()) {
    throw new Error(`Login failed: ${res.status()} ${await res.text()}`);
  }
  const body = (await res.json()) as { accessToken: string };
  return body.accessToken;
}

/**
 * Create an organization and return its ID.
 */
export async function createOrganization(
  request: APIRequestContext,
  token: string,
  name: string,
): Promise<number> {
  const res = await request.post(`${API_BASE}/orgs`, {
    headers: { Authorization: `Bearer ${token}` },
    data: { name },
  });
  if (!res.ok()) {
    throw new Error(`Create org failed: ${res.status()} ${await res.text()}`);
  }
  return (await res.json()) as number;
}

/**
 * Create a project and return its ID.
 */
export async function createProject(
  request: APIRequestContext,
  token: string,
  orgId: number,
  name: string,
): Promise<number> {
  const res = await request.post(`${API_BASE}/orgs/${orgId}/projects`, {
    headers: { Authorization: `Bearer ${token}` },
    data: { name, color: '#3b82f6' },
  });
  if (!res.ok()) {
    throw new Error(
      `Create project failed: ${res.status()} ${await res.text()}`,
    );
  }
  return (await res.json()) as number;
}

/**
 * Create an environment and return its ID.
 */
export async function createEnvironment(
  request: APIRequestContext,
  token: string,
  orgId: number,
  projectId: number,
  name: string,
  color: string,
  sortOrder: number,
): Promise<number> {
  const res = await request.post(
    `${API_BASE}/orgs/${orgId}/projects/${projectId}/environments`,
    {
      headers: { Authorization: `Bearer ${token}` },
      data: { name, color, sortOrder },
    },
  );
  if (!res.ok()) {
    throw new Error(
      `Create environment failed: ${res.status()} ${await res.text()}`,
    );
  }
  return (await res.json()) as number;
}

/**
 * Create a feature flag and return its ID.
 */
export async function createFlag(
  request: APIRequestContext,
  token: string,
  orgId: number,
  projectId: number,
  key: string,
  name: string,
  flagValueType: 'Boolean' | 'Object' = 'Boolean',
): Promise<number> {
  const res = await request.post(
    `${API_BASE}/orgs/${orgId}/projects/${projectId}/flags`,
    {
      headers: { Authorization: `Bearer ${token}` },
      data: { key, name, flagValueType },
    },
  );
  if (!res.ok()) {
    throw new Error(
      `Create flag failed: ${res.status()} ${await res.text()}`,
    );
  }
  return (await res.json()) as number;
}

/**
 * Create an invitation and return the invitation details.
 */
export async function createInvitation(
  request: APIRequestContext,
  token: string,
  orgId: number,
  email: string,
  groupIds: number[],
): Promise<{ id: number; token: string; inviteUrl: string }> {
  const res = await request.post(`${API_BASE}/orgs/${orgId}/invitations`, {
    headers: { Authorization: `Bearer ${token}` },
    data: { email, groupIds },
  });
  if (!res.ok()) {
    throw new Error(
      `Create invitation failed: ${res.status()} ${await res.text()}`,
    );
  }
  return (await res.json()) as { id: number; token: string; inviteUrl: string };
}

/**
 * Enable or disable a flag in a specific environment.
 */
export async function setFlagRules(
  request: APIRequestContext,
  token: string,
  orgId: number,
  projectId: number,
  flagId: number,
  envId: number,
  enabled: boolean,
): Promise<void> {
  const res = await request.put(
    `${API_BASE}/orgs/${orgId}/projects/${projectId}/flags/${flagId}/environments/${envId}/rules`,
    {
      headers: { Authorization: `Bearer ${token}` },
      data: { enabled, defaultValue: 'true', matchRules: [] },
    },
  );
  if (!res.ok()) {
    throw new Error(
      `Set flag rules failed: ${res.status()} ${await res.text()}`,
    );
  }
}
