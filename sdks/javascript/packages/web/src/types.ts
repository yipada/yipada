import type { YipadaBaseOptions } from '@yipada/core';

/**
 * Configuration options for the Yipada web provider.
 */
export interface YipadaWebOptions extends YipadaBaseOptions {
  /**
   * Enable offline mode support.
   * When enabled, the provider will detect offline state and serve
   * the last known values without attempting network requests.
   * @default true (in browser environments)
   */
  offlineMode?: boolean;

  /**
   * Enable visibility API integration (browser only).
   * When enabled, SSE connection is paused when the tab is hidden
   * and resumed when it becomes visible, saving resources.
   * @default true (in browser environments)
   */
  enableVisibilityHandling?: boolean;

  /**
   * Enable polling fallback when SSE fails.
   * After maxSseRetries, the provider will fall back to polling.
   * @default true
   */
  enablePollingFallback?: boolean;

  /**
   * Polling interval in milliseconds for fallback mode.
   * Only used when SSE connection fails and polling fallback is enabled.
   * @default 30000 (30 seconds)
   */
  pollingInterval?: number;

  /**
   * Maximum SSE retry attempts before falling back to polling.
   * @default 5
   */
  maxSseRetries?: number;
}
