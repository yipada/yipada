import { get } from './client';
import type { VersionResponse } from './types';

/** Backend version (git commit) and build time. Available to any authenticated user. */
export async function getVersion(): Promise<VersionResponse> {
  return get<VersionResponse>('/version');
}
