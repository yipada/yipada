import { useQuery } from '@tanstack/react-query';
import { getVersion } from '@/api/version';
import { formatDateTime } from '@/lib/date';

/**
 * Shows the running backend's version (git commit) and build time in the admin sidebar.
 * The endpoint is system-admin only; rendered nothing while loading or on error.
 */
export function AdminVersionInfo() {
  const { data } = useQuery({
    queryKey: ['backend-version'],
    queryFn: getVersion,
    staleTime: Infinity,
    retry: false,
  });

  if (!data) return null;

  const shortVersion = data.version.slice(0, 7);

  return (
    <div className="px-5 py-3 border-b border-border space-y-0.5">
      <p className="font-mono text-xs text-muted-foreground">
        <span className="font-medium text-foreground">Version</span>{' '}
        <span className="font-mono">{shortVersion}</span>
      </p>
      {data.buildTime && (
        <p className="font-mono text-xs text-muted-foreground">Built {formatDateTime(data.buildTime)}</p>
      )}
    </div>
  );
}
