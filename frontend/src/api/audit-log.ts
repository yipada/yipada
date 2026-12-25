import { get } from './client';
import type { AuditEntry, Id } from './types';

export async function getAuditLog(
  orgId: Id,
  projectId: Id,
  limit = 50,
  offset = 0
): Promise<AuditEntry[]> {
  return get<AuditEntry[]>(
    `/orgs/${orgId}/projects/${projectId}/audit-log?limit=${limit}&offset=${offset}`
  );
}
