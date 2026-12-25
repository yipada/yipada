import { get } from './client';
import type { components } from './generated';

export type ContextKeySuggestion = components['schemas']['ContextKeySuggestion'];

export async function getContextKeySuggestions(
  orgId: number,
  projectId: number
): Promise<ContextKeySuggestion[]> {
  return get<ContextKeySuggestion[]>(`/orgs/${orgId}/projects/${projectId}/context-keys`);
}
