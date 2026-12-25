import { useState, useEffect, useCallback } from 'react';
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { useNavigate, useSearchParams } from 'react-router-dom';
import {
  getSlackIntegration,
  updateSlackIntegration,
  testSlackIntegration,
} from '@/api/slack';
import { ApiError } from '@/api/client';
import type { Environment } from '@/api/types';
import { Alert, AlertDescription } from '@/components/ui/alert';
import { Button } from '@/components/ui/button';
import { Card, CardContent, CardDescription, CardHeader, CardTitle } from '@/components/ui/card';
import { Input } from '@/components/ui/input';
import { Label } from '@/components/ui/label';
import { Select, SelectContent, SelectItem, SelectTrigger, SelectValue } from '@/components/ui/select';
import { Switch } from '@/components/ui/switch';
import { Skeleton } from '@/components/ui/skeleton';
import { useToast } from '@/hooks/use-toast';

interface SlackEditorFormProps {
  orgId: number;
  projectId: number;
  environments: Environment[];
  canManage: boolean;
  slackId?: number;
}

export function SlackEditorForm({
  orgId,
  projectId,
  environments,
  canManage,
  slackId,
}: SlackEditorFormProps) {
  const navigate = useNavigate();
  const queryClient = useQueryClient();
  const { toast } = useToast();
  const [searchParams] = useSearchParams();
  const basePath = `/orgs/${orgId}/projects/${projectId}/integrations/slack`;

  // Form state
  const [name, setName] = useState('');
  const [environmentId, setEnvironmentId] = useState<string>('all');
  const [enabled, setEnabled] = useState(true);

  // UI state
  const [fieldErrors, setFieldErrors] = useState<Record<string, string>>({});
  const [testOutput, setTestOutput] = useState<string | null>(null);
  const [isTesting, setIsTesting] = useState(false);
  const [initialLoaded, setInitialLoaded] = useState(false);

  // Show success toast for newly installed integrations
  useEffect(() => {
    if (searchParams.get('installed') === 'true') {
      toast({ title: 'Slack integration installed successfully', variant: 'success' });
    }
  }, [searchParams, toast]);

  // Load existing integration
  const { data: existing, isLoading: loadingExisting, error: loadError } = useQuery({
    queryKey: ['slackIntegration', orgId, projectId, slackId],
    queryFn: () => {
      if (slackId == null) throw new Error('slackId is required');
      return getSlackIntegration(orgId, projectId, slackId);
    },
    enabled: slackId != null,
  });

  // Populate form when editing
  useEffect(() => {
    if (existing && !initialLoaded) {
      setName(existing.name);
      setEnvironmentId(existing.environmentId != null ? String(existing.environmentId) : 'all');
      setEnabled(existing.enabled);
      setInitialLoaded(true);
    }
  }, [existing, initialLoaded]);

  // Update mutation
  const updateMutation = useMutation({
    mutationFn: () => {
      if (slackId == null) throw new Error('slackId is required');
      return updateSlackIntegration(orgId, projectId, slackId, {
        name: name.trim(),
        environmentId: environmentId === 'all' ? undefined : Number(environmentId),
        enabled,
      });
    },
    onSuccess: () => {
      toast({ title: 'Slack integration updated', variant: 'success' });
      void queryClient.invalidateQueries({ queryKey: ['slackIntegrations', orgId, projectId] });
      void queryClient.invalidateQueries({ queryKey: ['slackIntegration', orgId, projectId, slackId] });
      void navigate(basePath);
    },
    onError: (err) => {
      const message = err instanceof ApiError ? err.message : 'Failed to update Slack integration';
      toast({ title: message, variant: 'destructive' });
    },
  });

  const validate = useCallback((): boolean => {
    const errors: Record<string, string> = {};
    if (!name.trim()) errors.name = 'Name is required';
    setFieldErrors(errors);
    return Object.keys(errors).length === 0;
  }, [name]);

  const handleSave = useCallback(() => {
    if (!validate()) return;
    updateMutation.mutate();
  }, [validate, updateMutation]);

  const handleTest = useCallback(async () => {
    if (slackId == null) return;
    setIsTesting(true);
    setTestOutput(null);
    try {
      const start = Date.now();
      const result = await testSlackIntegration(orgId, projectId, slackId);
      const elapsed = Date.now() - start;
      if (result.success) {
        setTestOutput(`[OK] ${result.message} (HTTP ${result.statusCode}, ${elapsed}ms)`);
      } else {
        setTestOutput(`[FAIL] ${result.result}: ${result.message}${result.statusCode ? ` (HTTP ${result.statusCode})` : ''} (${elapsed}ms)`);
      }
    } catch (err) {
      const message = err instanceof ApiError ? err.message : 'Test failed';
      setTestOutput(`[ERROR] ${message}`);
    } finally {
      setIsTesting(false);
    }
  }, [slackId, orgId, projectId]);

  const isSaving = updateMutation.isPending;

  const isDirty =
    existing != null &&
    (name !== existing.name ||
      environmentId !== (existing.environmentId != null ? String(existing.environmentId) : 'all') ||
      enabled !== existing.enabled);

  if (loadingExisting) {
    return (
      <div className="space-y-4">
        <Skeleton className="h-10 w-full" />
        <Skeleton className="h-10 w-full" />
        <Skeleton className="h-32 w-full" />
      </div>
    );
  }

  if (loadError) {
    return (
      <Alert variant="destructive">
        <AlertDescription>
          {loadError instanceof ApiError ? loadError.message : 'Failed to load Slack integration.'}
        </AlertDescription>
      </Alert>
    );
  }

  if (!canManage) {
    return (
      <Alert>
        <AlertDescription>
          You need project management permission to manage Slack integrations.
        </AlertDescription>
      </Alert>
    );
  }

  return (
    <Card>
      <CardHeader className="flex flex-col gap-3 sm:flex-row sm:items-start sm:justify-between">
        <div>
          <CardTitle>Configuration</CardTitle>
          <CardDescription>
            Configure the Slack integration settings.
          </CardDescription>
        </div>
        <div className="flex h-10 items-center gap-3">
          <Label htmlFor="slack-enabled" className="text-sm text-muted-foreground">Enabled</Label>
          <Switch id="slack-enabled" checked={enabled} onCheckedChange={setEnabled} />
        </div>
      </CardHeader>
      <CardContent>
        <div className="grid grid-cols-1 gap-6 lg:grid-cols-2">
          {/* Left column: settings */}
          <div className="space-y-4">
            {/* Connected channel info */}
            {existing && (existing.channelName ?? existing.teamName) && (
              <div className="rounded-md border bg-muted/50 p-3">
                <p className="text-sm font-medium">
                  Connected to{' '}
                  {existing.channelName && <span className="font-semibold">#{existing.channelName}</span>}
                  {existing.teamName && (
                    <span className="text-muted-foreground"> ({existing.teamName})</span>
                  )}
                </p>
                <p className="text-xs text-muted-foreground mt-1">
                  To change the channel, delete this integration and add a new one.
                </p>
              </div>
            )}

            {/* Name */}
            <div className="space-y-2">
              <Label htmlFor="slack-name">Name</Label>
              <Input
                id="slack-name"
                value={name}
                onChange={(e) => {
                  setName(e.target.value);
                  setFieldErrors((prev) => ({ ...prev, name: '' }));
                }}
                placeholder="e.g. Production alerts"
              />
              {fieldErrors.name && <p className="text-sm text-destructive">{fieldErrors.name}</p>}
            </div>

            {/* Environment */}
            <div className="space-y-2">
              <Label>Environment filter</Label>
              <Select value={environmentId} onValueChange={setEnvironmentId}>
                <SelectTrigger>
                  <SelectValue placeholder="All environments" />
                </SelectTrigger>
                <SelectContent>
                  <SelectItem value="all">All environments</SelectItem>
                  {environments.map((env) => (
                    <SelectItem key={env.id} value={String(env.id)}>
                      {env.data.name}
                    </SelectItem>
                  ))}
                </SelectContent>
              </Select>
              <p className="text-xs text-muted-foreground">
                Only receive events for a specific environment, or leave as "All" for project-wide notifications.
              </p>
            </div>
          </div>

          {/* Right column: test */}
          <div className="space-y-3">
            <div>
              <h4 className="text-sm font-medium">Test</h4>
              <p className="text-sm text-muted-foreground">
                Send a test message to verify the integration is working.
              </p>
            </div>
            <Button
              variant="outline"
              size="sm"
              onClick={handleTest}
              disabled={isTesting || slackId == null}
            >
              {isTesting ? 'Sending...' : 'Send test message'}
            </Button>
            {testOutput && (
              <pre className={`text-xs p-3 rounded-md font-mono whitespace-pre-wrap ${
                testOutput.startsWith('[OK]')
                  ? 'border border-border bg-field text-success'
                  : 'border border-border bg-field text-destructive'
              }`}>
                {testOutput}
              </pre>
            )}
          </div>
        </div>

        {/* Actions */}
        <div className="mt-6 border-t border-border pt-4">
          <div className="flex flex-col gap-3 sm:flex-row sm:items-center sm:justify-between">
            <p className="text-xs text-muted-foreground">
              {isDirty ? 'You have unsaved changes.' : 'All changes saved.'}
            </p>
            <div className="flex flex-col-reverse gap-3 sm:flex-row sm:justify-end">
              <Button type="button" variant="outline" onClick={() => navigate(basePath)}>
                Cancel
              </Button>
              <Button
                onClick={handleSave}
                disabled={isSaving || !isDirty}
              >
                {isSaving ? 'Saving...' : 'Save changes'}
              </Button>
            </div>
          </div>
        </div>
      </CardContent>
    </Card>
  );
}
