import { lazy } from 'react';
import type { ComponentType } from 'react';

const STORAGE_KEY = 'chunk-reload';

function isDynamicImportError(err: unknown): boolean {
  if (!(err instanceof Error)) return false;
  const msg = err.message;
  return (
    msg.includes('Failed to fetch dynamically imported module') ||
    msg.includes('Importing a module script failed') ||
    msg.toLowerCase().includes('error loading dynamically imported module')
  );
}

// Wraps React.lazy so that a stale-chunk failure (typically: a deploy happened
// while a tab was open, the old chunk hash is gone from the CDN) reloads the
// page instead of bubbling to the ErrorBoundary. The dangling promise on
// reload prevents Suspense from rendering an error fallback before the
// browser navigates away.
export function lazyWithRetry<T extends ComponentType<unknown>>(
  loader: () => Promise<{ default: T }>,
) {
  return lazy(() =>
    loader().catch((err: unknown) => {
      if (isDynamicImportError(err)) {
        const alreadyReloaded = sessionStorage.getItem(STORAGE_KEY);
        if (!alreadyReloaded) {
          sessionStorage.setItem(STORAGE_KEY, String(Date.now()));
          window.location.reload();
          // eslint-disable-next-line @typescript-eslint/no-empty-function -- intentional: never resolve while reload is in flight, so Suspense doesn't render an error fallback before the browser navigates away.
          return new Promise<{ default: T }>(() => {});
        }
      }
      throw err;
    }),
  );
}
