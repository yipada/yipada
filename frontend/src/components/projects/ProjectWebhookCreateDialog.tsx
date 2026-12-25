import { useMemo, useState, type ReactElement } from 'react';
import { useNavigate } from 'react-router-dom';
import { useMutation, useQueryClient } from '@tanstack/react-query';
import { ApiError } from '@/api/client';
import { createProjectWebhook } from '@/api/webhooks';
import type { CreateProjectWebhookRequest, Environment, WebhookEventType } from '@/api/types';
import { Alert, AlertDescription } from '@/components/ui/alert';
import { Button } from '@/components/ui/button';
import {
  Dialog,
  DialogContent,
  DialogDescription,
  DialogFooter,
  DialogHeader,
  DialogTitle,
  DialogTrigger,
} from '@/components/ui/dialog';
import { Input } from '@/components/ui/input';
import { Label } from '@/components/ui/label';
import { Select, SelectContent, SelectItem, SelectTrigger, SelectValue } from '@/components/ui/select';
import { useToast } from '@/hooks/use-toast';
import { WEBHOOK_EVENT_TYPES } from './webhook-event-types';
import { WebhookEventTypeSelector } from './WebhookEventTypeSelector';

interface ProjectWebhookCreateDialogProps {
  orgId: number;
  projectId: number;
  environments: Environment[];
  canManageWebhooks: boolean;
  trigger: ReactElement;
}

const DEFAULT_TIMEOUT_MS = 5000;

export function ProjectWebhookCreateDialog({
  orgId,
  projectId,
  environments,
  canManageWebhooks,
  trigger,
}: ProjectWebhookCreateDialogProps) {
  const navigate = useNavigate();
  const queryClient = useQueryClient();
  const { toast } = useToast();

  const [open, setOpen] = useState(false);

  const [name, setName] = useState('');
  const [url, setUrl] = useState('');
  const [eventTypes, setEventTypes] = useState<WebhookEventType[]>(WEBHOOK_EVENT_TYPES.map((eventType) => eventType.value));
  const [environmentIdValue, setEnvironmentIdValue] = useState('all');
  const [error, setError] = useState<string | null>(null);

  const listQueryKey = ['projectWebhooks', orgId, projectId] as const;

  const createMutation = useMutation({
    mutationFn: (payload: CreateProjectWebhookRequest) => createProjectWebhook(orgId, projectId, payload),
    onSuccess: async (createdWebhook) => {
      toast({ title: 'Webhook created', variant: 'success' });
      await queryClient.invalidateQueries({ queryKey: listQueryKey });
      setOpen(false);
      void navigate(`/orgs/${orgId}/projects/${projectId}/integrations/webhooks/${createdWebhook.id}/edit`);
    },
  });

  const eventTypeOptions = useMemo(() => WEBHOOK_EVENT_TYPES, []);

  const resetForm = () => {
    setName('');
    setUrl('');
    setEventTypes(WEBHOOK_EVENT_TYPES.map((eventType) => eventType.value));
    setEnvironmentIdValue('all');
    setError(null);
  };

  const handleOpenChange = (nextOpen: boolean) => {
    setOpen(nextOpen);
    if (nextOpen) {
      resetForm();
    }
  };

  const handleSubmit = async () => {
    setError(null);

    if (!canManageWebhooks) {
      setError('You need project management permission to create webhooks.');
      return;
    }

    if (!name.trim()) {
      setError('Name is required.');
      return;
    }

    if (!url.trim()) {
      setError('Destination URL is required.');
      return;
    }

    if (eventTypes.length === 0) {
      setError('Select at least one event.');
      return;
    }

    const environmentId =
      environmentIdValue === 'all'
        ? undefined
        : Number.parseInt(environmentIdValue, 10);

    if (environmentIdValue !== 'all' && Number.isNaN(environmentId)) {
      setError('Invalid environment selection.');
      return;
    }

    const payload: CreateProjectWebhookRequest = {
      name: name.trim(),
      url: url.trim(),
      eventTypes,
      environmentId,
      enabled: true,
      timeoutMs: DEFAULT_TIMEOUT_MS,
    };

    try {
      await createMutation.mutateAsync(payload);
    } catch (submitError) {
      if (submitError instanceof ApiError) {
        setError(submitError.message);
      } else {
        setError('Failed to create webhook.');
      }
    }
  };

  return (
    <Dialog open={open} onOpenChange={handleOpenChange}>
      <DialogTrigger asChild>{trigger}</DialogTrigger>
      <DialogContent className="max-w-xl">
        <DialogHeader>
          <DialogTitle>Create webhook</DialogTitle>
          <DialogDescription>
            Add a destination quickly.
          </DialogDescription>
        </DialogHeader>

        <div className="space-y-4">
          {error && (
            <Alert variant="destructive">
              <AlertDescription>{error}</AlertDescription>
            </Alert>
          )}

          <div className="space-y-2">
            <Label htmlFor="create-webhook-name">Name</Label>
            <Input
              id="create-webhook-name"
              value={name}
              onChange={(event) => { setName(event.target.value); }}
              placeholder="Build notifier"
              disabled={createMutation.isPending}
            />
          </div>

          <div className="space-y-2">
            <Label htmlFor="create-webhook-url">Destination URL</Label>
            <Input
              id="create-webhook-url"
              type="url"
              value={url}
              onChange={(event) => { setUrl(event.target.value); }}
              placeholder="https://example.com/webhooks/yipada"
              disabled={createMutation.isPending}
            />
          </div>

          <WebhookEventTypeSelector
            label="Events"
            options={eventTypeOptions}
            selected={eventTypes}
            onChange={setEventTypes}
            disabled={createMutation.isPending}
          />

          <div className="space-y-2">
            <Label>Environment filter</Label>
            <Select
              value={environmentIdValue}
              onValueChange={setEnvironmentIdValue}
              disabled={createMutation.isPending}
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
          </div>
        </div>

        <DialogFooter>
          <Button type="button" variant="outline" onClick={() => { setOpen(false); }} disabled={createMutation.isPending}>
            Cancel
          </Button>
          <Button
            type="button"
            onClick={() => { void handleSubmit(); }}
            disabled={createMutation.isPending || !canManageWebhooks}
          >
            {createMutation.isPending ? 'Creating...' : 'Create webhook'}
          </Button>
        </DialogFooter>
      </DialogContent>
    </Dialog>
  );
}
