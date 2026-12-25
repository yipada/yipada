import { useEffect } from 'react';
import { useNavigate } from 'react-router-dom';
import { Skeleton } from '@/components/ui/skeleton';
import { getOrganizations } from '@/api/organizations';

/**
 * Redirects to the corresponding page under the user's first organization. Used by shortcut routes
 * like `/team` that need to expand to `/orgs/{orgId}/team` without requiring the caller (e.g. an
 * email link) to know the orgId. Falls back to `/` for signed-in users with no orgs, which lets
 * HomeRedirect handle the empty state.
 */
export function OrgShortcutRedirect({ to }: { to: string }) {
  const navigate = useNavigate();

  useEffect(() => {
    let cancelled = false;

    async function go() {
      try {
        const orgs = await getOrganizations();
        if (cancelled) return;
        if (orgs.length > 0) {
          void navigate(`/orgs/${orgs[0].id}/${to}`, { replace: true });
        } else {
          void navigate('/', { replace: true });
        }
      } catch {
        if (!cancelled) void navigate('/', { replace: true });
      }
    }

    void go();
    return () => { cancelled = true; };
  }, [navigate, to]);

  return (
    <div className="min-h-screen bg-background flex items-center justify-center">
      <div className="space-y-4 w-64">
        <Skeleton className="h-8 w-full" />
        <Skeleton className="h-4 w-3/4" />
      </div>
    </div>
  );
}
