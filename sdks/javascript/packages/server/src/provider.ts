import type {
  EvaluationContext,
  JsonValue,
  ProviderMetadata,
  ResolutionDetails,
} from '@openfeature/core';
import type { Provider } from '@openfeature/server-sdk';
import { OpenFeatureEventEmitter, ServerProviderEvents } from '@openfeature/server-sdk';
import { OFREPProvider } from '@openfeature/ofrep-provider';
import {
  SseClient,
  YipadaHttpClient,
  buildTelemetryHeaders,
  normalizeBaseUrl,
  formatValue,
  type FlagChangeEvent,
  type FlagEvaluation,
  type SseConnectionStatus,
  type FlagChangeHandler,
  type ConnectionStatusHandler,
  type Unsubscribe,
} from '@yipada/core';
import type { YipadaServerOptions } from './types';
import { version as SDK_VERSION } from '../package.json';


/**
 * Yipada OpenFeature server provider with real-time SSE support.
 *
 * This provider wraps the OFREP server provider for flag evaluation and adds
 * real-time flag change events via Server-Sent Events (SSE).
 *
 * Each flag evaluation is an async HTTP request with per-request context,
 * matching the OpenFeature server SDK contract.
 *
 * @example
 * ```typescript
 * import { YipadaServerProvider } from '@yipada/server-provider';
 * import { OpenFeature } from '@openfeature/server-sdk';
 *
 * const provider = new YipadaServerProvider({
 *   apiKey: 'your-api-key',
 *   baseUrl: 'https://yipada.example.com',
 * });
 *
 * await OpenFeature.setProviderAndWait(provider);
 * const client = OpenFeature.getClient();
 *
 * // Each evaluation hits the server with request-scoped context
 * const darkMode = await client.getBooleanValue('dark-mode', false, {
 *   targetingKey: 'user-123',
 * });
 * ```
 */
export class YipadaServerProvider implements Provider {
  readonly metadata: ProviderMetadata = {
    name: 'yipada-server',
  };

  readonly runsOn = 'server' as const;
  readonly events = new OpenFeatureEventEmitter();

  private readonly baseUrl: string;
  private readonly apiKey: string;
  private readonly enableRealtime: boolean;
  private readonly fetchImpl: typeof fetch;
  private readonly ofrepProvider: OFREPProvider;
  private readonly httpClient: YipadaHttpClient;
  private readonly telemetryHeaders: Record<string, string>;

  private sseClient: SseClient | null = null;

  // Event listener storage
  private globalFlagChangeListeners = new Set<FlagChangeHandler>();
  private keyFlagChangeListeners = new Map<string, Set<FlagChangeHandler>>();
  private connectionStatusListeners = new Set<ConnectionStatusHandler>();

  constructor(options: YipadaServerOptions) {
    this.baseUrl = normalizeBaseUrl(options.baseUrl);
    this.apiKey = options.apiKey;
    this.enableRealtime = options.enableRealtime ?? true;
    this.fetchImpl = options.fetchImplementation ?? fetch;

    // Build telemetry headers
    this.telemetryHeaders = buildTelemetryHeaders(SDK_VERSION, this.enableRealtime);

    // Create underlying OFREP server provider for flag evaluation
    this.ofrepProvider = new OFREPProvider({
      baseUrl: this.baseUrl,
      fetchImplementation: this.fetchImpl,
      headers: [
        ['X-API-Key', this.apiKey],
        ...Object.entries(this.telemetryHeaders) as [string, string][],
      ],
    });

    // Create HTTP client for direct flag evaluation
    this.httpClient = new YipadaHttpClient(
      this.baseUrl,
      this.apiKey,
      this.fetchImpl,
      this.telemetryHeaders,
    );
  }

  /**
   * Initialize the provider.
   * Validates the API key and starts SSE connection if real-time is enabled.
   */
  async initialize(context?: EvaluationContext): Promise<void> {
    // Validate API key by making a test request
    try {
      const response = await this.fetchImpl(`${this.baseUrl}/ofrep/v1/evaluate/flags`, {
        method: 'POST',
        headers: {
          'Content-Type': 'application/json',
          'X-API-Key': this.apiKey,
          ...this.telemetryHeaders,
        },
        body: JSON.stringify({
          context: { targetingKey: context?.targetingKey ?? '_init_' },
        }),
      });

      if (response.status === 401 || response.status === 403) {
        throw new Error('Invalid API key');
      }

      if (!response.ok && response.status !== 404) {
        throw new Error(`Failed to connect to Yipada: ${response.status}`);
      }
    } catch (error) {
      throw error;
    }

    // Start SSE connection for flag change events
    if (this.enableRealtime) {
      this.startSseConnection();
    }
  }

  /**
   * Called when the provider is shut down.
   */
  async onClose(): Promise<void> {
    this.sseClient?.close();
    this.sseClient = null;
  }

  // ===============================
  // Flag Resolution Methods - Async, per-request
  // ===============================

  async resolveBooleanEvaluation(
    flagKey: string,
    defaultValue: boolean,
    context: EvaluationContext
  ): Promise<ResolutionDetails<boolean>> {
    return this.ofrepProvider.resolveBooleanEvaluation(flagKey, defaultValue, context);
  }

  async resolveStringEvaluation(
    flagKey: string,
    defaultValue: string,
    context: EvaluationContext
  ): Promise<ResolutionDetails<string>> {
    return this.ofrepProvider.resolveStringEvaluation(flagKey, defaultValue, context);
  }

  async resolveNumberEvaluation(
    flagKey: string,
    defaultValue: number,
    context: EvaluationContext
  ): Promise<ResolutionDetails<number>> {
    return this.ofrepProvider.resolveNumberEvaluation(flagKey, defaultValue, context);
  }

  async resolveObjectEvaluation<T extends JsonValue>(
    flagKey: string,
    defaultValue: T,
    context: EvaluationContext
  ): Promise<ResolutionDetails<T>> {
    return this.ofrepProvider.resolveObjectEvaluation(flagKey, defaultValue, context);
  }

  // ===============================
  // SSE Connection
  // ===============================

  private startSseConnection(): void {
    this.sseClient = new SseClient(
      this.baseUrl,
      this.apiKey,
      (event: FlagChangeEvent) => {
        this.handleFlagChange(event);
      },
      (status: SseConnectionStatus) => {
        for (const listener of this.connectionStatusListeners) {
          try {
            listener(status);
          } catch (e) {
            console.error('[Yipada] Error in connection status listener:', e);
          }
        }
      },
      this.telemetryHeaders,
    );

    this.sseClient.connect();
  }

  private handleFlagChange(event: FlagChangeEvent): void {
    this.events.emit(
      ServerProviderEvents.ConfigurationChanged,
      event.flagKey ? { flagsChanged: [event.flagKey] } : {},
    );

    // Notify global flag change listeners
    for (const listener of this.globalFlagChangeListeners) {
      try {
        listener(event);
      } catch (e) {
        console.error('[Yipada] Error in flag change listener:', e);
      }
    }

    // Notify key-specific listeners
    if (event.flagKey) {
      const listeners = this.keyFlagChangeListeners.get(event.flagKey);
      if (listeners) {
        for (const listener of listeners) {
          try {
            listener(event);
          } catch (e) {
            console.error('[Yipada] Error in flag change listener:', e);
          }
        }
      }
    } else {
      for (const listeners of this.keyFlagChangeListeners.values()) {
        for (const listener of listeners) {
          try {
            listener(event);
          } catch (e) {
            console.error('[Yipada] Error in flag change listener:', e);
          }
        }
      }
    }
  }

  // ===============================
  // Event Listener Methods
  // ===============================

  on(event: 'flagChange', handler: FlagChangeHandler): Unsubscribe;
  on(event: 'flagChange', flagKey: string, handler: FlagChangeHandler): Unsubscribe;
  on(event: 'connectionStatusChange', handler: ConnectionStatusHandler): Unsubscribe;
  on(
    event: 'flagChange' | 'connectionStatusChange',
    handlerOrFlagKey: FlagChangeHandler | ConnectionStatusHandler | string,
    maybeHandler?: FlagChangeHandler
  ): Unsubscribe {
    if (event === 'connectionStatusChange') {
      const handler = handlerOrFlagKey as ConnectionStatusHandler;
      this.connectionStatusListeners.add(handler);
      return () => {
        this.connectionStatusListeners.delete(handler);
      };
    }

    if (typeof handlerOrFlagKey === 'string') {
      const flagKey = handlerOrFlagKey;
      const handler = maybeHandler!;
      let listeners = this.keyFlagChangeListeners.get(flagKey);
      if (!listeners) {
        listeners = new Set();
        this.keyFlagChangeListeners.set(flagKey, listeners);
      }
      listeners.add(handler);
      return () => {
        listeners!.delete(handler);
        if (listeners!.size === 0) {
          this.keyFlagChangeListeners.delete(flagKey);
        }
      };
    }

    const handler = handlerOrFlagKey as FlagChangeHandler;
    this.globalFlagChangeListeners.add(handler);
    return () => {
      this.globalFlagChangeListeners.delete(handler);
    };
  }

  off(event: 'flagChange', handler: FlagChangeHandler): void;
  off(event: 'flagChange', flagKey: string, handler: FlagChangeHandler): void;
  off(event: 'connectionStatusChange', handler: ConnectionStatusHandler): void;
  off(
    event: 'flagChange' | 'connectionStatusChange',
    handlerOrFlagKey: FlagChangeHandler | ConnectionStatusHandler | string,
    maybeHandler?: FlagChangeHandler
  ): void {
    if (event === 'connectionStatusChange') {
      this.connectionStatusListeners.delete(handlerOrFlagKey as ConnectionStatusHandler);
      return;
    }

    if (typeof handlerOrFlagKey === 'string') {
      const flagKey = handlerOrFlagKey;
      const handler = maybeHandler!;
      const listeners = this.keyFlagChangeListeners.get(flagKey);
      if (listeners) {
        listeners.delete(handler);
        if (listeners.size === 0) {
          this.keyFlagChangeListeners.delete(flagKey);
        }
      }
      return;
    }

    this.globalFlagChangeListeners.delete(handlerOrFlagKey as FlagChangeHandler);
  }

  /**
   * Get SSE connection status.
   */
  getSseStatus(): SseConnectionStatus {
    return this.sseClient?.getStatus() ?? 'disconnected';
  }

  /**
   * Force reconnect SSE connection.
   */
  reconnectSse(): void {
    if (this.enableRealtime && this.sseClient) {
      this.sseClient.close();
      this.startSseConnection();
    }
  }

  // ===============================
  // Direct Flag Evaluation (HTTP)
  // ===============================

  /**
   * Evaluate all flags for the given context.
   */
  async evaluateAllFlags(context: EvaluationContext): Promise<FlagEvaluation[]> {
    return this.httpClient.evaluateAllFlags(context);
  }

  /**
   * Evaluate a single flag.
   */
  async evaluateFlag(flagKey: string, context: EvaluationContext): Promise<FlagEvaluation | null> {
    return this.httpClient.evaluateFlag(flagKey, context);
  }

  /**
   * Format a value for display.
   */
  formatValue(value: unknown): string {
    return formatValue(value);
  }
}
