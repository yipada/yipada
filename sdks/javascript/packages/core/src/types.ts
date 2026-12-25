/**
 * Base configuration options shared between web and server providers.
 */
export interface YipadaBaseOptions {
  /**
   * The API key for your environment.
   * Obtain this from your Yipada dashboard.
   */
  apiKey: string;

  /**
   * The URL of your Yipada server, for example 'https://yipada.example.com'.
   */
  baseUrl: string;

  /**
   * Enable real-time flag updates via SSE.
   * When enabled, the provider connects to the SSE endpoint and is told when flags change.
   * @default true
   */
  enableRealtime?: boolean;

  /**
   * Custom fetch function for making HTTP requests.
   * Useful for testing or custom networking needs.
   */
  fetchImplementation?: typeof fetch;
}

/**
 * Event emitted when a single flag is updated.
 */
export interface FlagUpdatedEvent {
  /**
   * The key of the flag that changed.
   */
  flagKey: string;

  /**
   * ISO timestamp of when the change occurred.
   */
  timestamp: string;
}

/**
 * Event emitted when configuration changes that may affect multiple flags.
 */
export interface ConfigUpdatedEvent {
  /**
   * ISO timestamp of when the change occurred.
   */
  timestamp: string;
}

/**
 * Event emitted when an API key has been rotated or rotation was aborted.
 */
export interface ApiKeyRotatedEvent {
  /**
   * ISO timestamp when the current key expires.
   * Null if the rotation was aborted.
   */
  validUntil: string | null;

  /**
   * ISO timestamp of when the event occurred.
   */
  timestamp: string;
}

/**
 * Union type for all flag events.
 * Used internally to handle event types.
 */
export type FlagEvent =
  | { type: 'flag-updated'; data: FlagUpdatedEvent }
  | { type: 'config-updated'; data: ConfigUpdatedEvent }
  | { type: 'api-key-rotated'; data: ApiKeyRotatedEvent };

/**
 * Event emitted when a flag changes.
 */
export interface FlagChangeEvent {
  /**
   * The key of the flag that changed, or null for bulk invalidation.
   */
  flagKey: string | null;

  /**
   * ISO timestamp of when the change occurred.
   */
  timestamp: string;
}

/**
 * SSE connection status.
 */
export type SseConnectionStatus = 'connecting' | 'connected' | 'disconnected' | 'error';

/**
 * Handler for flag change events.
 */
export type FlagChangeHandler = (event: FlagChangeEvent) => void;

/**
 * Handler for connection status changes.
 */
export type ConnectionStatusHandler = (status: SseConnectionStatus) => void;

/**
 * Function that unsubscribes a listener when called.
 */
export type Unsubscribe = () => void;

/**
 * Represents the result of evaluating a single flag.
 */
export interface FlagEvaluation {
  /**
   * The flag key.
   */
  key: string;

  /**
   * The evaluated value.
   */
  value: unknown;

  /**
   * The inferred type of the value.
   */
  valueType: 'boolean' | 'string' | 'number' | 'object' | 'array' | 'null' | 'unknown';

  /**
   * The reason for this evaluation result.
   */
  reason: string | null;

  /**
   * The variant that matched, if applicable.
   */
  variant: string | null;
}
