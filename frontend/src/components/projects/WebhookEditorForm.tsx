import { useEffect, useMemo, useState, type SyntheticEvent } from 'react';
import { useNavigate } from 'react-router-dom';
import { ApiError } from '@/api/client';
import type {
  CreateProjectWebhookRequest,
  Environment,
  ProjectWebhook,
  UpdateProjectWebhookRequest,
  WebhookDraftTestRequest,
  WebhookEventType,
  WebhookTestResponse,
} from '@/api/types';
import { Alert, AlertDescription } from '@/components/ui/alert';
import { Button } from '@/components/ui/button';
import { Card, CardContent, CardDescription, CardHeader, CardTitle } from '@/components/ui/card';
import { ConfirmActionDialog } from '@/components/ui/confirm-action-dialog';
import { Input } from '@/components/ui/input';
import { Label } from '@/components/ui/label';
import { Select, SelectContent, SelectItem, SelectTrigger, SelectValue } from '@/components/ui/select';
import { Skeleton } from '@/components/ui/skeleton';
import { Switch } from '@/components/ui/switch';
import { Check, Copy, Eye, EyeOff, RefreshCw, Send } from 'lucide-react';
import { WEBHOOK_EVENT_TYPES } from './webhook-event-types';
import { WebhookEventTypeSelector } from './WebhookEventTypeSelector';
import {
  formatAutoDisableReason,
  getInitialFormState,
  maskSecret,
  parseHeadersInput,
  parsePositiveInt,
} from './webhook-utils';
import { copyText } from '@/lib/copy-text';
import { formatCountdown, formatDateTime } from '@/lib/date';

export interface SigningSecretState {
  secret: string | null;
  isLoading: boolean;
  errorMessage: string | null;
  rotationValidUntil: string | null;
  onRotate?: () => Promise<void>;
  isRotating: boolean;
  onAbortRotation?: () => Promise<void>;
  isAbortingRotation: boolean;
  onCompleteRotation?: () => Promise<void>;
  isCompletingRotation: boolean;
}

export interface WebhookEditorFormProps {
  mode: 'create' | 'edit';
  initialWebhook: ProjectWebhook | null;
  environments: Environment[];
  isSubmitting: boolean;
  cancelHref: string;
  signingSecretState: SigningSecretState;
  onSendTestEvent?: (payload?: WebhookDraftTestRequest) => Promise<WebhookTestResponse>;
  isSendingTestEvent: boolean;
  onSubmit: (payload: CreateProjectWebhookRequest | UpdateProjectWebhookRequest) => Promise<void>;
  onSaveForTestEvent?: (payload: UpdateProjectWebhookRequest) => Promise<void>;
}

export function WebhookEditorForm({
  mode,
  initialWebhook,
  environments,
  isSubmitting,
  cancelHref,
  signingSecretState,
  onSendTestEvent,
  isSendingTestEvent,
  onSubmit,
  onSaveForTestEvent,
}: WebhookEditorFormProps) {
  const navigate = useNavigate();
  const initialState = getInitialFormState(mode, initialWebhook);

  const {
    secret: signingSecret,
    isLoading: isSecretLoading,
    errorMessage: secretErrorMessage,
    rotationValidUntil: secretRotationValidUntil,
    onRotate: onRotateSecret,
    isRotating: isRotatingSecret,
    onAbortRotation: onAbortSecretRotation,
    isAbortingRotation: isAbortingSecretRotation,
    onCompleteRotation: onCompleteSecretRotation,
    isCompletingRotation: isCompletingSecretRotation,
  } = signingSecretState;

  const [name, setName] = useState(initialState.name);
  const [url, setUrl] = useState(initialState.url);
  const [headersInput] = useState(initialState.headersInput);
  const [eventTypes, setEventTypes] = useState<WebhookEventType[]>(initialState.eventTypes);
  const [environmentIdValue, setEnvironmentIdValue] = useState(initialState.environmentIdValue);
  const [enabled, setEnabled] = useState(initialState.enabled);
  const [timeoutMsInput] = useState(initialState.timeoutMsInput);
  const [maxAttemptsInput] = useState(initialState.maxAttemptsInput);
  const [error, setError] = useState<string | null>(null);
  const [fieldErrors, setFieldErrors] = useState<{
    name?: string;
    url?: string;
    eventTypes?: string;
    environmentIdValue?: string;
  }>({});
  const [secretCopied, setSecretCopied] = useState<boolean>(false);
  const [isSecretVisible, setIsSecretVisible] = useState<boolean>(false);
  const [showDiscardDialog, setShowDiscardDialog] = useState<boolean>(false);
  const [showSaveBeforeTestDialog, setShowSaveBeforeTestDialog] = useState<boolean>(false);
  const [showRotateConfirmDialog, setShowRotateConfirmDialog] = useState<boolean>(false);
  const [showRevokeConfirmDialog, setShowRevokeConfirmDialog] = useState<boolean>(false);
  const [showAbortConfirmDialog, setShowAbortConfirmDialog] = useState<boolean>(false);
  const [isSaveAndSendInProgress, setIsSaveAndSendInProgress] = useState<boolean>(false);
  const formatConsoleTimestamp = () => {
    const now = new Date();
    const hours = String(now.getHours()).padStart(2, '0');
    const minutes = String(now.getMinutes()).padStart(2, '0');
    const seconds = String(now.getSeconds()).padStart(2, '0');
    const millis = String(now.getMilliseconds()).padStart(3, '0');
    return `${hours}:${minutes}:${seconds}.${millis}`;
  };
  const consoleLine = (message: string) => `[${formatConsoleTimestamp()}] ${message}`;
  const formatHttpCode = (statusCode: number | null | undefined) => statusCode ?? 500;
  const formatFailConsoleMessage = (message: string, statusCode?: number | null) =>
    statusCode != null
      ? `FAIL (status=${statusCode}, msg="${quoteConsoleMessage(message)}")`
      : `FAIL (msg="${quoteConsoleMessage(message)}")`;
  const quoteConsoleMessage = (message: string) => message.replace(/"/g, '\\"');
  const extractErrorMessage = (error: unknown): string => {
    if (error instanceof ApiError) {
      return error.body?.message ?? error.message;
    }
    if (error instanceof Error) {
      return error.message;
    }
    if (typeof error === 'string') {
      return error;
    }
    return 'Failed to send ping.';
  };
  const [testConsoleLines, setTestConsoleLines] = useState<string[]>(() => ['>_ ']);

  const sendPingAndLog = async (send: () => Promise<WebhookTestResponse>) => {
    const startedAt = performance.now();
    const startLine = consoleLine('Sending ping...');
    setTestConsoleLines([startLine]);
    try {
      const response = await send();
      const durationMs = Math.max(1, Math.round(performance.now() - startedAt));
      if (response.success) {
        const status = formatHttpCode(response.statusCode);
        setTestConsoleLines([startLine, consoleLine(`OK (status=${status}, latency=${durationMs}ms)`)]);
      } else {
        setTestConsoleLines([startLine, consoleLine(formatFailConsoleMessage(response.message, response.statusCode))]);
      }
    } catch (sendError) {
      const message = extractErrorMessage(sendError);
      setTestConsoleLines([startLine, consoleLine(formatFailConsoleMessage(message))]);
    }
  };

  const eventTypeOptions = useMemo(() => {
    const known = new Set(WEBHOOK_EVENT_TYPES.map((eventType) => eventType.value));
    const custom = eventTypes
      .filter((eventType) => !known.has(eventType))
      .map((eventType) => ({ value: eventType, label: eventType, description: 'Custom event type', group: 'Other' }));
    return [...WEBHOOK_EVENT_TYPES, ...custom];
  }, [eventTypes]);

  const isDirty = useMemo(() => {
    const normalizeEvents = (items: string[]) => [...items].sort().join('|');
    return (
      name !== initialState.name ||
      url !== initialState.url ||
      headersInput !== initialState.headersInput ||
      normalizeEvents(eventTypes) !== normalizeEvents(initialState.eventTypes) ||
      environmentIdValue !== initialState.environmentIdValue ||
      enabled !== initialState.enabled ||
      timeoutMsInput !== initialState.timeoutMsInput ||
      maxAttemptsInput !== initialState.maxAttemptsInput
    );
  }, [enabled, environmentIdValue, eventTypes, headersInput, initialState, maxAttemptsInput, name, timeoutMsInput, url]);

  useEffect(() => {
    if (!isDirty || isSubmitting) return;

    const handleBeforeUnload = (event: BeforeUnloadEvent) => {
      event.preventDefault();
    };

    window.addEventListener('beforeunload', handleBeforeUnload);
    return () => {
      window.removeEventListener('beforeunload', handleBeforeUnload);
    };
  }, [isDirty, isSubmitting]);

  const clearFieldError = (
    field: 'name' | 'url' | 'eventTypes' | 'environmentIdValue'
  ) => {
    setFieldErrors((current) => {
      if (current[field] == null) return current;
      return { ...current, [field]: undefined };
    });
  };

  const handleEventTypesChange = (next: WebhookEventType[]) => {
    clearFieldError('eventTypes');
    setEventTypes(next);
  };

  const handleCopySecret = async () => {
    if (!signingSecret) return;
    if (!await copyText(signingSecret)) return;
    setSecretCopied(true);
    setTimeout(() => setSecretCopied(false), 1500);
  };

  const saveWebhook = async (forTestEvent = false): Promise<boolean> => {
    setError(null);
    setFieldErrors({});

    const nextFieldErrors: typeof fieldErrors = {};

    if (!name.trim()) nextFieldErrors.name = 'Name is required.';
    if (!url.trim()) nextFieldErrors.url = 'Destination URL is required.';
    if (eventTypes.length === 0) nextFieldErrors.eventTypes = 'Select at least one event type.';

    const timeoutParsed = parsePositiveInt(timeoutMsInput, 'Timeout');
    const maxAttemptsParsed = parsePositiveInt(maxAttemptsInput, 'Max attempts');
    const parsedHeaders = parseHeadersInput(headersInput);

    const environmentId =
      environmentIdValue === 'all'
        ? undefined
        : Number.parseInt(environmentIdValue, 10);

    if (environmentIdValue !== 'all' && Number.isNaN(environmentId)) {
      nextFieldErrors.environmentIdValue = 'Invalid environment selection.';
    }

    if (Object.keys(nextFieldErrors).length > 0) {
      setFieldErrors(nextFieldErrors);
      return false;
    }

    const payloadBase = {
      name: name.trim(),
      url: url.trim(),
      headers: parsedHeaders.headers,
      eventTypes,
      environmentId,
      enabled,
      timeoutMs: timeoutParsed.value ?? 5000,
      maxAttempts: maxAttemptsParsed.value,
    };

    const payload = payloadBase;

    try {
      if (forTestEvent && mode === 'edit' && onSaveForTestEvent) {
        await onSaveForTestEvent(payload);
      } else {
        await onSubmit(payload);
      }
      return true;
    } catch (submitError) {
      if (submitError instanceof ApiError) {
        setError(submitError.message);
      } else {
        setError('Failed to save webhook.');
      }
      return false;
    }
  };

  const handleSubmit = async (event: SyntheticEvent<HTMLFormElement>) => {
    event.preventDefault();
    await saveWebhook();
  };

  const handleSendTestEvent = async () => {
    if (!onSendTestEvent) return;

    setError(null);
    setFieldErrors({});

    if (mode === 'edit' && isDirty) {
      setShowSaveBeforeTestDialog(true);
      return;
    }

    if (mode === 'create') {
      const nextFieldErrors: typeof fieldErrors = {};

      if (!url.trim()) {
        nextFieldErrors.url = 'Destination URL is required to send a test event.';
      }

      const parsedHeaders = parseHeadersInput(headersInput);
      const timeoutParsed = parsePositiveInt(timeoutMsInput, 'Timeout');

      if (Object.keys(nextFieldErrors).length > 0) {
        setFieldErrors(nextFieldErrors);
        return;
      }

      await sendPingAndLog(() => onSendTestEvent({
        url: url.trim(),
        headers: parsedHeaders.headers,
        timeoutMs: timeoutParsed.value ?? 5000,
      }));
    } else {
      await sendPingAndLog(() => onSendTestEvent());
    }
  };

  const handleSaveAndSendTestEvent = async () => {
    if (!onSendTestEvent || mode !== 'edit' || isSaveAndSendInProgress) return;

    setIsSaveAndSendInProgress(true);
    const saved = await saveWebhook(true);
    if (!saved) {
      setShowSaveBeforeTestDialog(false);
      setIsSaveAndSendInProgress(false);
      return;
    }

    try {
      await sendPingAndLog(() => onSendTestEvent());
      setShowSaveBeforeTestDialog(false);
    } finally {
      setIsSaveAndSendInProgress(false);
    }
  };

  const handleCancel = () => {
    if (!isDirty || isSubmitting) {
      void navigate(cancelHref);
      return;
    }
    setShowDiscardDialog(true);
  };

  const secretDisplayValue = signingSecret
    ? isSecretVisible
      ? signingSecret
      : maskSecret(signingSecret)
    : '';

  const autoDisabledAt = initialWebhook?.disabledAt
    ? formatDateTime(initialWebhook.disabledAt)
    : null;

  return (
    <form onSubmit={handleSubmit} className="space-y-6">
      {error && (
        <Alert variant="destructive">
          <AlertDescription>{error}</AlertDescription>
        </Alert>
      )}

      {mode === 'edit' && initialWebhook?.disabledBySystem && !enabled && (
        <Alert variant="destructive">
          <AlertDescription>
            {formatAutoDisableReason(
              initialWebhook.disabledReason,
              'This webhook was auto-disabled by the system after repeated delivery failures.'
            )}
            {autoDisabledAt ? ` Auto-disabled at ${autoDisabledAt}.` : ''}
            {' '}Enable and save after fixing the destination.
          </AlertDescription>
        </Alert>
      )}

      <Card>
        <CardHeader className="flex flex-col gap-3 sm:flex-row sm:items-start sm:justify-between">
          <div>
            <CardTitle>Webhook configuration</CardTitle>
            <CardDescription>Configure destination, status, events, and environment scope.</CardDescription>
          </div>
          <div className="flex h-10 items-center gap-3">
            <Label htmlFor={`${mode}-webhook-enabled`} className="text-sm text-muted-foreground">Enabled</Label>
            <Switch id={`${mode}-webhook-enabled`} checked={enabled} onCheckedChange={(checked) => { setEnabled(checked); }} />
          </div>
        </CardHeader>
        <CardContent>
          <div className="grid gap-6 xl:grid-cols-2 xl:items-start">
            <div className="space-y-4">
              <div className="space-y-2">
                <Label htmlFor={`${mode}-webhook-name`}>Name</Label>
                <Input
                  id={`${mode}-webhook-name`}
                  value={name}
                  onChange={(e) => {
                    clearFieldError('name');
                    setName(e.target.value);
                  }}
                  placeholder="Build notifier"
                  required
                  aria-invalid={fieldErrors.name != null}
                />
                {fieldErrors.name && <p className="text-xs text-destructive">{fieldErrors.name}</p>}
              </div>

              <div className="space-y-2">
                <Label htmlFor={`${mode}-webhook-url`}>Destination URL</Label>
                <Input
                  id={`${mode}-webhook-url`}
                  type="url"
                  value={url}
                  onChange={(e) => {
                    clearFieldError('url');
                    setUrl(e.target.value);
                  }}
                  placeholder="https://example.com/webhooks/yipada"
                  required
                  aria-invalid={fieldErrors.url != null}
                />
                {fieldErrors.url && <p className="text-xs text-destructive">{fieldErrors.url}</p>}
              </div>

              {onSendTestEvent && (
                <div className="space-y-2 rounded-md border border-border p-3">
                  <div className="flex flex-wrap items-center justify-between gap-2">
                    <p className="text-sm text-muted-foreground">
                      Verify this endpoint by sending a signed test ping.
                    </p>
                    <Button
                      type="button"
                      variant="outline"
                      onClick={() => { void handleSendTestEvent(); }}
                      disabled={isSendingTestEvent}
                    >
                      <Send className="w-4 h-4" />
                      {isSendingTestEvent ? 'Sending test...' : 'Send Ping'}
                    </Button>
                  </div>

                  <div
                    className="rounded-md border border-border bg-field px-3 py-2 font-mono text-xs text-foreground [&_p]:font-mono"
                    role="status"
                    aria-live="polite"
                  >
                    {testConsoleLines.map((line) => {
                      const statusLinePattern = /^(\[\d{2}:\d{2}:\d{2}\.\d{3}\]\s)(OK|FAIL)(.*)$/;
                      const statusMatch = statusLinePattern.exec(line);
                      if (!statusMatch) {
                        return <p key={line} className="whitespace-pre-wrap break-words">{line}</p>;
                      }

                      const [, prefix, status, suffix] = statusMatch;
                      const isOk = status === 'OK';
                      const statusClassName = isOk ? 'text-success' : 'text-destructive';
                      const statusIcon = isOk ? '\u2713' : '\u2717';

                      return (
                        <p key={line} className="whitespace-pre-wrap break-words">
                          {prefix}
                          <span className={statusClassName} aria-label={isOk ? 'Success' : 'Failure'}>{statusIcon} {status}</span>
                          {suffix}
                        </p>
                      );
                    })}
                  </div>
                </div>
              )}
            </div>

            <div className="space-y-4">
              <WebhookEventTypeSelector
                options={eventTypeOptions}
                selected={eventTypes}
                onChange={handleEventTypesChange}
                error={fieldErrors.eventTypes}
              />

              <div className="space-y-2">
                <Label>Environment filter</Label>
                <Select
                  value={environmentIdValue}
                  onValueChange={(value) => {
                    clearFieldError('environmentIdValue');
                    setEnvironmentIdValue(value);
                  }}
                >
                  <SelectTrigger>
                    <SelectValue />
                  </SelectTrigger>
                  <SelectContent>
                    <SelectItem value="all">All environments</SelectItem>
                    {environments.map((environment) => (
                      <SelectItem key={environment.id} value={String(environment.id)}>
                        {environment.data.name}
                      </SelectItem>
                    ))}
                  </SelectContent>
                </Select>
                {fieldErrors.environmentIdValue && <p className="text-xs text-destructive">{fieldErrors.environmentIdValue}</p>}
                <p className="text-xs text-muted-foreground">
                  Project-level events are always delivered regardless of this setting.
                </p>
              </div>
            </div>
            <div className="space-y-4 border-t border-border pt-4 xl:col-span-2">
              {secretErrorMessage && (
                <Alert variant="destructive">
                  <AlertDescription>{secretErrorMessage}</AlertDescription>
                </Alert>
              )}

              <div className={`grid gap-6 ${mode === 'edit' ? 'lg:grid-cols-2 lg:items-start' : ''}`}>
                <div className="space-y-2">
                  <Label>Signing Secret</Label>
                  {mode === 'create' ? (
                    <p className="text-sm text-muted-foreground">Generated automatically when webhook is created.</p>
                  ) : isSecretLoading && !signingSecret ? (
                    <Skeleton className="h-10 w-full" />
                  ) : signingSecret ? (
                    <div className="flex flex-wrap items-center gap-2">
                      <code className="text-sm text-muted-foreground bg-muted px-2 py-1 rounded font-mono min-w-0 truncate">
                        {secretDisplayValue}
                      </code>
                      <button
                        type="button"
                        onClick={() => { setIsSecretVisible((current) => !current); }}
                        className="p-1 hover:bg-muted rounded text-muted-foreground hover:text-foreground shrink-0"
                        title={isSecretVisible ? 'Hide secret' : 'Show secret'}
                        aria-label={isSecretVisible ? 'Hide secret' : 'Show secret'}
                      >
                        {isSecretVisible ? <EyeOff className="w-3.5 h-3.5" /> : <Eye className="w-3.5 h-3.5" />}
                      </button>
                      <button
                        type="button"
                        onClick={() => { void handleCopySecret(); }}
                        className="p-1 hover:bg-muted rounded text-muted-foreground hover:text-foreground shrink-0"
                        title="Copy secret"
                        aria-label={secretCopied ? 'Secret copied' : 'Copy secret'}
                      >
                        {secretCopied ? <Check className="w-3.5 h-3.5" /> : <Copy className="w-3.5 h-3.5" />}
                      </button>
                    </div>
                  ) : (
                    <p className="text-sm text-muted-foreground">No signing secret available.</p>
                  )}
                </div>

                {mode === 'edit' && (
                  <div className="space-y-2 lg:pl-2">
                    {secretRotationValidUntil ? (
                      <Alert
                        variant="warning"
                      >
                        <AlertDescription>
                          <div className="flex flex-col gap-3 sm:flex-row sm:items-center sm:justify-between">
                            <div>
                              <p className="font-medium">Rotation in progress</p>
                              <p className="text-sm">Old secret expires {formatCountdown(secretRotationValidUntil)}</p>
                            </div>
                            <div className="flex flex-col sm:flex-row gap-2 shrink-0">
                              <Button
                                type="button"
                                variant="outline"
                                size="sm"
                                onClick={() => { setShowRevokeConfirmDialog(true); }}
                                disabled={isCompletingSecretRotation}
                              >
                                {isCompletingSecretRotation ? 'Revoking...' : 'Revoke Immediately'}
                              </Button>
                              <Button
                                type="button"
                                variant="outline"
                                size="sm"
                                onClick={() => { setShowAbortConfirmDialog(true); }}
                                disabled={isAbortingSecretRotation}
                              >
                                {isAbortingSecretRotation ? 'Aborting...' : 'Abort Rotation'}
                              </Button>
                            </div>
                          </div>
                        </AlertDescription>
                      </Alert>
                    ) : (
                      <div className="flex flex-col gap-3 sm:flex-row sm:items-center sm:justify-between">
                        <div>
                          <p className="font-medium text-sm">Rotate signing secret</p>
                          <p className="text-sm text-muted-foreground">
                            Generates a new secret. Messages will be signed by both the old and new secret for 24 hours.
                          </p>
                        </div>
                        <Button
                          type="button"
                          variant="outline"
                          className="shrink-0 w-fit"
                          onClick={() => { setShowRotateConfirmDialog(true); }}
                          disabled={isRotatingSecret}
                        >
                          <RefreshCw className={`w-4 h-4 ${isRotatingSecret ? 'animate-spin' : ''}`} />
                          {isRotatingSecret ? 'Rotating...' : 'Rotate Secret'}
                        </Button>
                      </div>
                    )}
                  </div>
                )}
              </div>
            </div>
          </div>

          <div className="mt-6 border-t border-border pt-4">
            <div className="flex flex-col gap-3 sm:flex-row sm:items-center sm:justify-between">
              <p className="text-xs text-muted-foreground">
                {isDirty ? 'You have unsaved changes.' : 'All changes saved.'}
              </p>
              <div className="flex flex-col-reverse gap-3 sm:flex-row sm:justify-end">
                <Button type="button" variant="outline" onClick={handleCancel}>
                  Cancel
                </Button>
                <Button
                  type="submit"
                  disabled={
                    isSubmitting || (mode === 'edit' && !isDirty)
                  }
                >
                  {isSubmitting ? 'Saving...' : mode === 'create' ? 'Create webhook' : 'Save changes'}
                </Button>
              </div>
            </div>
          </div>
        </CardContent>
      </Card>

      <ConfirmActionDialog
        open={showDiscardDialog}
        onOpenChange={setShowDiscardDialog}
        title="Discard unsaved changes?"
        description="You have unsaved edits. If you leave now, those changes will be lost."
        confirmLabel="Discard changes"
        cancelLabel="Keep editing"
        onConfirm={() => {
          setShowDiscardDialog(false);
          void navigate(cancelHref);
        }}
        variant="destructive"
      />

      <ConfirmActionDialog
        open={showSaveBeforeTestDialog}
        onOpenChange={setShowSaveBeforeTestDialog}
        title="Unsaved changes"
        description="Save your changes before sending a test event?"
        confirmLabel="Save and send"
        cancelLabel="Cancel"
        onConfirm={() => { void handleSaveAndSendTestEvent(); }}
        isLoading={isSaveAndSendInProgress || isSubmitting || isSendingTestEvent}
      />

      <ConfirmActionDialog
        open={showRotateConfirmDialog}
        onOpenChange={setShowRotateConfirmDialog}
        title="Rotate signing secret?"
        description="A new signing secret will be generated. Messages will be signed by both the old and new secret for 24 hours to allow you to update your endpoint."
        confirmLabel="Rotate"
        cancelLabel="Cancel"
        onConfirm={() => {
          setShowRotateConfirmDialog(false);
          void onRotateSecret?.();
        }}
        isLoading={isRotatingSecret}
      />

      <ConfirmActionDialog
        open={showRevokeConfirmDialog}
        onOpenChange={setShowRevokeConfirmDialog}
        title="Revoke old secret immediately?"
        description="The old signing secret will stop working immediately. Make sure your endpoint has been updated to use the new secret."
        confirmLabel="Revoke"
        cancelLabel="Cancel"
        onConfirm={() => {
          setShowRevokeConfirmDialog(false);
          void onCompleteSecretRotation?.();
        }}
        variant="destructive"
        isLoading={isCompletingSecretRotation}
      />

      <ConfirmActionDialog
        open={showAbortConfirmDialog}
        onOpenChange={setShowAbortConfirmDialog}
        title="Abort secret rotation?"
        description="The new secret will be discarded and the previous secret will remain active."
        confirmLabel="Abort rotation"
        cancelLabel="Cancel"
        onConfirm={() => {
          setShowAbortConfirmDialog(false);
          void onAbortSecretRotation?.();
        }}
        variant="destructive"
        isLoading={isAbortingSecretRotation}
      />
    </form>
  );
}
