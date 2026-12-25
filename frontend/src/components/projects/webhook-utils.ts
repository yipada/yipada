import type { ProjectWebhook, WebhookEventType } from '@/api/types';
import { WEBHOOK_EVENT_TYPES } from './webhook-event-types';

export interface WebhookFormState {
  name: string;
  url: string;
  headersInput: string;
  eventTypes: WebhookEventType[];
  environmentIdValue: string;
  enabled: boolean;
  timeoutMsInput: string;
  maxAttemptsInput: string;
}

export function formatHeadersForInput(headers: Record<string, string>): string {
  return Object.entries(headers)
    .map(([key, value]) => `${key}: ${value}`)
    .join('\n');
}

export function parseHeadersInput(input: string): { headers: Record<string, string> | undefined; error?: string } {
  const trimmed = input.trim();
  if (!trimmed) return { headers: undefined };

  const headers: Record<string, string> = {};
  const lines = trimmed.split('\n');
  for (let index = 0; index < lines.length; index += 1) {
    const line = lines[index]?.trim() ?? '';
    if (!line) continue;

    const separatorIndex = line.indexOf(':');
    if (separatorIndex <= 0) {
      return { headers: undefined, error: `Invalid header format on line ${index + 1}. Use "Header-Name: value".` };
    }

    const key = line.slice(0, separatorIndex).trim();
    const value = line.slice(separatorIndex + 1).trim();
    if (!key) {
      return { headers: undefined, error: `Header name cannot be empty (line ${index + 1}).` };
    }
    headers[key] = value;
  }

  return { headers: Object.keys(headers).length > 0 ? headers : undefined };
}

export function parsePositiveInt(value: string, fieldName: string): { value?: number; error?: string } {
  const trimmed = value.trim();
  if (!trimmed) return { value: undefined };

  const parsed = Number.parseInt(trimmed, 10);
  if (!Number.isFinite(parsed) || parsed <= 0) {
    return { error: `${fieldName} must be a positive number.` };
  }
  return { value: parsed };
}

export function maskSecret(secret: string): string {
  if (!secret) return '';
  const prefixLength = Math.min(6, secret.length);
  return `${secret.slice(0, prefixLength)}${'*'.repeat(secret.length - prefixLength)}`;
}

export function getInitialFormState(mode: 'create' | 'edit', initialWebhook: ProjectWebhook | null): WebhookFormState {
  if (mode === 'edit' && initialWebhook) {
    return {
      name: initialWebhook.name,
      url: initialWebhook.url,
      headersInput: formatHeadersForInput(initialWebhook.headers),
      eventTypes: initialWebhook.eventTypes ?? [],
      environmentIdValue: initialWebhook.environmentId != null ? String(initialWebhook.environmentId) : 'all',
      enabled: initialWebhook.enabled,
      timeoutMsInput: String(initialWebhook.timeoutMs),
      maxAttemptsInput: initialWebhook.maxAttempts != null ? String(initialWebhook.maxAttempts) : '',
    };
  }

  return {
    name: '',
    url: '',
    headersInput: '',
    eventTypes: WEBHOOK_EVENT_TYPES.map((eventType) => eventType.value),
    environmentIdValue: 'all',
    enabled: true,
    timeoutMsInput: '5000',
    maxAttemptsInput: '',
  };
}

export function formatAutoDisableReason(reason?: string, defaultMessage?: string): string {
  if (!reason) return defaultMessage ?? 'Auto-disabled by system.';
  if (reason.startsWith('auto_disabled.permanent_client_error.http_')) {
    const code = reason.slice('auto_disabled.permanent_client_error.http_'.length);
    return `Auto-disabled after repeated permanent HTTP ${code} failures.`;
  }
  if (reason === 'auto_disabled.sustained_terminal_failures') {
    return 'Auto-disabled after sustained terminal delivery failures.';
  }
  return reason;
}
