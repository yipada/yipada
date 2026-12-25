import { get } from './client';
import type { OrgAnalyticsDashboardResponse } from './types';

export async function getOrgAnalytics(orgId: number): Promise<OrgAnalyticsDashboardResponse> {
  return get<OrgAnalyticsDashboardResponse>(`/orgs/${orgId}/analytics`);
}
