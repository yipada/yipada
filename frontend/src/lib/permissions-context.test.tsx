import { renderHook, waitFor } from '@testing-library/react'
import { QueryClient, QueryClientProvider } from '@tanstack/react-query'
import { PermissionsProvider, usePermissions } from './permissions-context'
import type { UserPermission } from '@/api/types'

// Mock the auth API
vi.mock('@/api/auth', () => ({
  getMyPermissions: vi.fn(),
}))

import { getMyPermissions } from '@/api/auth'

const mockGetMyPermissions = vi.mocked(getMyPermissions)

function createWrapper(permissions: UserPermission[]) {
  mockGetMyPermissions.mockResolvedValue({ organizationId: 1, permissions })
  const queryClient = new QueryClient({
    defaultOptions: { queries: { retry: false, gcTime: 0 } },
  })
  return function Wrapper({ children }: { children: React.ReactNode }) {
    return (
      <QueryClientProvider client={queryClient}>
        <PermissionsProvider orgId={1}>{children}</PermissionsProvider>
      </QueryClientProvider>
    )
  }
}

describe('PermissionsProvider', () => {
  beforeEach(() => {
    mockGetMyPermissions.mockReset()
  })

  describe('can()', () => {
    it('org-scope permission covers all projects and environments', async () => {
      const { result } = renderHook(() => usePermissions(), {
        wrapper: createWrapper([
          { action: 'flag:manage', scope: 'organization' },
        ] as UserPermission[]),
      })

      await waitFor(() => expect(result.current.isLoading).toBe(false))
      expect(result.current.can('flag:manage')).toBe(true)
      expect(result.current.can('flag:manage', 5)).toBe(true)
      expect(result.current.can('flag:manage', 5, 10)).toBe(true)
    })

    it('project-scope covers all envs in that project', async () => {
      const { result } = renderHook(() => usePermissions(), {
        wrapper: createWrapper([
          { action: 'flag:manage', scope: 'project', projectId: 5 },
        ] as UserPermission[]),
      })

      await waitFor(() => expect(result.current.isLoading).toBe(false))
      expect(result.current.can('flag:manage', 5)).toBe(true)
      expect(result.current.can('flag:manage', 5, 99)).toBe(true)
      expect(result.current.can('flag:manage', 999)).toBe(false)
    })

    it('env-scope matches only exact env', async () => {
      const { result } = renderHook(() => usePermissions(), {
        wrapper: createWrapper([
          { action: 'flag:manage', scope: 'environment', projectId: 5, environmentId: 10 },
        ] as UserPermission[]),
      })

      await waitFor(() => expect(result.current.isLoading).toBe(false))
      expect(result.current.can('flag:manage', 5, 10)).toBe(true)
      expect(result.current.can('flag:manage', 5, 99)).toBe(false)
    })

    it('returns false for unmatched action', async () => {
      const { result } = renderHook(() => usePermissions(), {
        wrapper: createWrapper([
          { action: 'flag:manage', scope: 'organization' },
        ] as UserPermission[]),
      })

      await waitFor(() => expect(result.current.isLoading).toBe(false))
      expect(result.current.can('org:manage')).toBe(false)
    })
  })

  describe('canAny()', () => {
    it('returns true if any action matches', async () => {
      const { result } = renderHook(() => usePermissions(), {
        wrapper: createWrapper([
          { action: 'flag:manage', scope: 'organization' },
        ] as UserPermission[]),
      })

      await waitFor(() => expect(result.current.isLoading).toBe(false))
      expect(result.current.canAny(['org:manage', 'flag:manage'])).toBe(true)
    })

    it('returns false if none match', async () => {
      const { result } = renderHook(() => usePermissions(), {
        wrapper: createWrapper([
          { action: 'flag:manage', scope: 'organization' },
        ] as UserPermission[]),
      })

      await waitFor(() => expect(result.current.isLoading).toBe(false))
      expect(result.current.canAny(['org:manage', 'env:toggle'])).toBe(false)
    })
  })

  describe('canAll()', () => {
    it('returns true only if all actions match', async () => {
      const { result } = renderHook(() => usePermissions(), {
        wrapper: createWrapper([
          { action: 'flag:manage', scope: 'organization' },
          { action: 'org:manage', scope: 'organization' },
        ] as UserPermission[]),
      })

      await waitFor(() => expect(result.current.isLoading).toBe(false))
      expect(result.current.canAll(['flag:manage', 'org:manage'])).toBe(true)
    })

    it('returns false if any action is missing', async () => {
      const { result } = renderHook(() => usePermissions(), {
        wrapper: createWrapper([
          { action: 'flag:manage', scope: 'organization' },
        ] as UserPermission[]),
      })

      await waitFor(() => expect(result.current.isLoading).toBe(false))
      expect(result.current.canAll(['flag:manage', 'org:manage'])).toBe(false)
    })
  })

  describe('convenience flags', () => {
    it('canManageOrg reflects org:manage permission', async () => {
      const { result } = renderHook(() => usePermissions(), {
        wrapper: createWrapper([
          { action: 'org:manage', scope: 'organization' },
        ] as UserPermission[]),
      })

      await waitFor(() => expect(result.current.isLoading).toBe(false))
      expect(result.current.canManageOrg).toBe(true)
    })
  })

  describe('usePermissions()', () => {
    it('throws outside provider', () => {
      const spy = vi.spyOn(console, 'error').mockImplementation(() => {})
      expect(() => renderHook(() => usePermissions())).toThrow(
        'usePermissions must be used within a PermissionsProvider',
      )
      spy.mockRestore()
    })
  })
})
