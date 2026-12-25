import { useState } from 'react';
import { useNavigate } from 'react-router-dom';
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import {
  abortProjectWebhookSecretRotation,
  completeProjectWebhookSecretRotation,
  createProjectWebhook,
  getProjectWebhookSecret,
  getProjectWebhook,
  rotateProjectWebhookSecret,
  testProjectWebhook,
  testProjectWebhookDraft,
  updateProjectWebhook,
} from '@/api/webhooks';
import { ApiError } from '@/api/client';
import type {
  CreateProjectWebhookRequest,
  Environment,
  UpdateProjectWebhookRequest,
  WebhookDraftTestRequest,
} from '@/api/types';
import { Alert, AlertDescription } from '@/components/ui/alert';
import { Button } from '@/components/ui/button';
import { Skeleton } from '@/components/ui/skeleton';
import { cn } from '@/lib/utils';
import { useToast } from '@/hooks/use-toast';
import { WebhookEditorForm } from './WebhookEditorForm';
import { WebhookDeliveryLog } from './WebhookDeliveryLog';

interface ProjectWebhookEditorPageProps {
  orgId: number;
  projectId: number;
  environments: Environment[];
  canManageWebhooks: boolean;
  mode: 'create' | 'edit';
  webhookId?: number;
}

export function ProjectWebhookEditorPage({
  orgId,
  projectId,
  environments,
  canManageWebhooks,
  mode,
  webhookId,
}: ProjectWebhookEditorPageProps) {
  const queryClient = useQueryClient();
  const { toast } = useToast();
  const navigate = useNavigate();

  const listQueryKey = ['projectWebhooks', orgId, projectId] as const;
  const webhooksPath = `/orgs/${orgId}/projects/${projectId}/integrations/webhooks`;

  const [rotatedSecret, setRotatedSecret] = useState<string | null>(null);
  const [activeTab, setActiveTab] = useState<'config' | 'deliveries'>('config');
  const [showDeliveryLogLink, setShowDeliveryLogLink] = useState(false);

  const parsedWebhookId =
    mode === 'edit' && webhookId != null && Number.isFinite(webhookId) && webhookId > 0
      ? webhookId
      : undefined;

  const {
    data: webhook,
    isLoading: isWebhookLoading,
    error: webhookError,
    refetch: refetchWebhook,
  } = useQuery({
    queryKey: ['projectWebhook', orgId, projectId, parsedWebhookId],
    queryFn: () => {
      if (parsedWebhookId == null) {
        throw new Error('Webhook ID is required.');
      }
      return getProjectWebhook(orgId, projectId, parsedWebhookId);
    },
    enabled: canManageWebhooks && mode === 'edit' && parsedWebhookId != null,
  });

  const secretQueryKey = ['projectWebhookSecret', orgId, projectId, parsedWebhookId] as const;
  const webhookSecretQuery = useQuery({
    queryKey: secretQueryKey,
    queryFn: () => {
      if (parsedWebhookId == null) {
        throw new Error('Webhook ID is required.');
      }
      return getProjectWebhookSecret(orgId, projectId, parsedWebhookId);
    },
    enabled: canManageWebhooks && mode === 'edit' && parsedWebhookId != null,
    refetchOnWindowFocus: false,
  });

  const createMutation = useMutation({
    mutationFn: (payload: CreateProjectWebhookRequest) => createProjectWebhook(orgId, projectId, payload),
    onSuccess: async () => {
      toast({ title: 'Webhook created', variant: 'success' });
      await queryClient.invalidateQueries({ queryKey: listQueryKey });
      void navigate(webhooksPath);
    },
  });

  const updateMutation = useMutation({
    mutationFn: ({ id, payload }: { id: number; payload: UpdateProjectWebhookRequest; navigateOnSuccess?: boolean }) =>
      updateProjectWebhook(orgId, projectId, id, payload),
    onSuccess: async (_, variables) => {
      toast({ title: 'Webhook updated', variant: 'success' });
      await queryClient.invalidateQueries({ queryKey: listQueryKey });
      if (parsedWebhookId != null) {
        await queryClient.invalidateQueries({ queryKey: ['projectWebhook', orgId, projectId, parsedWebhookId] });
      }
      if (variables.navigateOnSuccess !== false) {
        void navigate(webhooksPath);
      }
    },
  });

  const rotateSecretMutation = useMutation({
    mutationFn: () => {
      if (parsedWebhookId == null) {
        throw new Error('Webhook ID is required.');
      }
      return rotateProjectWebhookSecret(orgId, projectId, parsedWebhookId, { leewayHours: 24 });
    },
    onSuccess: async (response) => {
      setRotatedSecret(response.signingSecret);
      if (parsedWebhookId != null) {
        queryClient.setQueryData(secretQueryKey, response);
      }
      toast({ title: 'Signing secret rotated', variant: 'success' });
      if (parsedWebhookId != null) {
        await queryClient.invalidateQueries({ queryKey: ['projectWebhook', orgId, projectId, parsedWebhookId] });
      }
    },
  });

  const abortRotationMutation = useMutation({
    mutationFn: () => {
      if (parsedWebhookId == null) {
        throw new Error('Webhook ID is required.');
      }
      return abortProjectWebhookSecretRotation(orgId, projectId, parsedWebhookId);
    },
    onSuccess: async () => {
      setRotatedSecret(null);
      toast({ title: 'Secret rotation aborted', variant: 'success' });
      await queryClient.invalidateQueries({ queryKey: secretQueryKey });
    },
  });

  const completeRotationMutation = useMutation({
    mutationFn: () => {
      if (parsedWebhookId == null) {
        throw new Error('Webhook ID is required.');
      }
      return completeProjectWebhookSecretRotation(orgId, projectId, parsedWebhookId);
    },
    onSuccess: async () => {
      toast({ title: 'Old secret revoked', variant: 'success' });
      await queryClient.invalidateQueries({ queryKey: secretQueryKey });
    },
  });

  const testWebhookMutation = useMutation({
    mutationFn: (payload?: WebhookDraftTestRequest) => {
      if (mode === 'create') {
        if (payload == null) {
          throw new Error('Draft test payload is required.');
        }
        return testProjectWebhookDraft(orgId, projectId, payload);
      }

      if (parsedWebhookId == null) {
        throw new Error('Webhook ID is required.');
      }
      return testProjectWebhook(orgId, projectId, parsedWebhookId);
    },
  });

  if (!canManageWebhooks) {
    return (
      <Alert>
        <AlertDescription>
          You need project management permission to view and manage webhooks.
        </AlertDescription>
      </Alert>
    );
  }

  if (mode === 'edit' && parsedWebhookId == null) {
    return (
      <Alert variant="destructive">
        <AlertDescription>Invalid webhook ID.</AlertDescription>
      </Alert>
    );
  }

  if (mode === 'edit' && isWebhookLoading) {
    return (
      <div className="space-y-4">
        <Skeleton className="h-40 w-full" />
        <Skeleton className="h-40 w-full" />
        <Skeleton className="h-40 w-full" />
      </div>
    );
  }

  if (mode === 'edit' && webhookError != null) {
    const message =
      webhookError instanceof ApiError
        ? webhookError.message
        : 'Failed to load webhook.';
    return (
      <Alert variant="destructive">
        <AlertDescription>
          {message}
          <Button variant="link" size="sm" className="ml-2 h-auto p-0" onClick={() => { void refetchWebhook(); }}>
            Retry
          </Button>
        </AlertDescription>
      </Alert>
    );
  }

  if (mode === 'edit' && !webhook) {
    return (
      <Alert variant="destructive">
        <AlertDescription>Webhook not found.</AlertDescription>
      </Alert>
    );
  }

  const secretErrorMessage =
    webhookSecretQuery.error != null
      ? (webhookSecretQuery.error instanceof ApiError
          ? webhookSecretQuery.error.message
          : 'Failed to load signing secret.')
      : null;

  const effectiveSecret =
    mode === 'edit'
      ? (rotatedSecret ?? webhookSecretQuery.data?.signingSecret ?? null)
      : null;
  const secretRotationValidUntil = mode === 'edit' ? (webhookSecretQuery.data?.rotation?.oldSecretValidUntil ?? null) : null;

  const showTabs = mode === 'edit' && parsedWebhookId != null;

  return (
    <div>
      {showTabs && (
        <div className="border-b border-border">
          <div className="flex">
            {(['config', 'deliveries'] as const).map((tab) => (
              <button
                key={tab}
                type="button"
                onClick={() => { setActiveTab(tab); }}
                className={cn(
                  'px-5 py-2.5 text-sm font-medium transition-colors -mb-px whitespace-nowrap',
                  activeTab === tab
                    ? 'text-foreground border-b-2 border-primary'
                    : 'text-muted-foreground border-b-2 border-transparent hover:text-foreground hover:bg-muted/50'
                )}
              >
                {tab === 'config' ? 'Configuration' : 'Deliveries'}
              </button>
            ))}
          </div>
        </div>
      )}
      <div className={showTabs && activeTab !== 'config' ? 'hidden' : ''}>
        <WebhookEditorForm
          key={mode === 'edit' ? `edit-${webhook?.id}` : 'create'}
          mode={mode}
          initialWebhook={mode === 'edit' ? webhook ?? null : null}
          environments={environments}
          isSubmitting={mode === 'create' ? createMutation.isPending : updateMutation.isPending}
          cancelHref={webhooksPath}
          signingSecretState={{
            secret: effectiveSecret,
            isLoading: mode === 'edit' && (webhookSecretQuery.isLoading || webhookSecretQuery.isFetching),
            errorMessage: secretErrorMessage,
            rotationValidUntil: secretRotationValidUntil,
            onRotate: mode === 'edit' ? async () => {
              await rotateSecretMutation.mutateAsync();
            } : undefined,
            isRotating: rotateSecretMutation.isPending,
            onAbortRotation: mode === 'edit' ? async () => {
              await abortRotationMutation.mutateAsync();
            } : undefined,
            isAbortingRotation: abortRotationMutation.isPending,
            onCompleteRotation: mode === 'edit' ? async () => {
              await completeRotationMutation.mutateAsync();
            } : undefined,
            isCompletingRotation: completeRotationMutation.isPending,
          }}
          onSendTestEvent={async (payload) => {
            const result = await testWebhookMutation.mutateAsync(payload);
            if (showTabs) setShowDeliveryLogLink(true);
            return result;
          }}
          isSendingTestEvent={testWebhookMutation.isPending}
          onSubmit={async (payload) => {
            if (mode === 'create') {
              await createMutation.mutateAsync(payload as CreateProjectWebhookRequest);
            } else if (parsedWebhookId != null) {
              await updateMutation.mutateAsync({
                id: parsedWebhookId,
                payload: payload as UpdateProjectWebhookRequest,
              });
            }
          }}
          onSaveForTestEvent={mode === 'edit' && parsedWebhookId != null ? async (payload) => {
            await updateMutation.mutateAsync({
              id: parsedWebhookId,
              payload,
              navigateOnSuccess: false,
            });
          } : undefined}
        />
        {showDeliveryLogLink && (
          <button
            type="button"
            className="mt-2 text-sm text-primary hover:underline"
            onClick={() => { setActiveTab('deliveries'); setShowDeliveryLogLink(false); }}
          >
            View in delivery log &rarr;
          </button>
        )}
      </div>
      {showTabs && (
        <div className={activeTab !== 'deliveries' ? 'hidden' : ''}>
          <WebhookDeliveryLog
            orgId={orgId}
            projectId={projectId}
            webhookId={parsedWebhookId}
            active={activeTab === 'deliveries'}
          />
        </div>
      )}
    </div>
  );
}
