/* eslint-disable react-refresh/only-export-components */
import { createContext, use, useCallback, useMemo, type ReactNode } from 'react';
import { useQuery, useQueryClient } from '@tanstack/react-query';
import { getMyPermissions } from '@/api/auth';
import type { UserPermission } from '@/api/types';

interface PermissionsContextType {
  permissions: UserPermission[];
  isLoading: boolean;
  error: string | null;

  // Check if user has a specific permission
  can: (action: string, projectId?: number, envId?: number) => boolean;

  // Check if user has any of the given permissions
  canAny: (actions: string[], projectId?: number, envId?: number) => boolean;

  // Check if user has all of the given permissions
  canAll: (actions: string[], projectId?: number, envId?: number) => boolean;

  // Convenience shortcuts for common checks
  canManageOrg: boolean;
  canCreateProject: boolean;
  canManageMembers: boolean;
  canManageGroups: boolean;

  // Refresh permissions (e.g., after permission changes)
  refresh: () => Promise<void>;
}

const PermissionsContext = createContext<PermissionsContextType | null>(null);

interface PermissionsProviderProps {
  orgId: number;
  children: ReactNode;
}

export function PermissionsProvider({ orgId, children }: PermissionsProviderProps) {
  const queryClient = useQueryClient();

  const { data, isLoading, error: queryError } = useQuery({
    queryKey: ['permissions', orgId],
    queryFn: () => getMyPermissions(orgId),
  });

  const permissions = useMemo(() => data?.permissions ?? [], [data?.permissions]);
  const error = queryError instanceof Error ? queryError.message : null;

  const refresh = useCallback(async () => {
    await queryClient.invalidateQueries({ queryKey: ['permissions', orgId] });
  }, [queryClient, orgId]);

  // Check if user has a specific permission
  const can = useCallback((action: string, projectId?: number, envId?: number): boolean => {
    return permissions.some(p => {
      // Action must match
      if (p.action !== action) return false;

      // Check scope hierarchy
      if (p.scope === 'organization') {
        // Org-level permission covers everything in the org
        return true;
      }

      if (p.scope === 'project') {
        // Project-level permission - must match projectId if specified
        if (projectId !== undefined && p.projectId !== projectId) return false;
        // Project permission covers all environments in that project
        return true;
      }

      if (p.scope === 'environment') {
        // Environment-level permission - must match both projectId and envId
        if (projectId !== undefined && p.projectId !== projectId) return false;
        if (envId !== undefined && p.environmentId !== envId) return false;
        return true;
      }

      return false;
    });
  }, [permissions]);

  // Check if user has any of the given permissions
  const canAny = useCallback((actions: string[], projectId?: number, envId?: number): boolean => {
    return actions.some(action => can(action, projectId, envId));
  }, [can]);

  // Check if user has all of the given permissions
  const canAll = useCallback((actions: string[], projectId?: number, envId?: number): boolean => {
    return actions.every(action => can(action, projectId, envId));
  }, [can]);

  // Convenience shortcuts
  const canManageOrg = useMemo(() => can('org:manage'), [can]);
  const canCreateProject = useMemo(() => can('org:project_create'), [can]);
  const canManageMembers = useMemo(() => can('org:member_manage'), [can]);
  const canManageGroups = useMemo(() => can('org:member_manage'), [can]);

  const value: PermissionsContextType = {
    permissions,
    isLoading,
    error,
    can,
    canAny,
    canAll,
    canManageOrg,
    canCreateProject,
    canManageMembers,
    canManageGroups,
    refresh,
  };

  return (
    <PermissionsContext value={value}>
      {children}
    </PermissionsContext>
  );
}

export function usePermissions() {
  const context = use(PermissionsContext);
  if (!context) {
    throw new Error('usePermissions must be used within a PermissionsProvider');
  }
  return context;
}

// Optional hook that returns null if not in a PermissionsProvider
// Useful for components that may or may not be in an org context
export function usePermissionsOptional() {
  return use(PermissionsContext);
}
