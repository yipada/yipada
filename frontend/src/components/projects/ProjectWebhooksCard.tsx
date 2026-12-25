import { EmptyState } from '@/components/ui/empty-state';
import { useMemo, useState } from 'react';
import { Link } from 'react-router-dom';
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { deleteProjectWebhook, listProjectWebhooks } from '@/api/webhooks';
import { ApiError } from '@/api/client';
import type { Environment, ProjectWebhook } from '@/api/types';
import { Alert, AlertDescription } from '@/components/ui/alert';
import { Badge } from '@/components/ui/badge';
import { Button } from '@/components/ui/button';
import { Card, CardContent } from '@/components/ui/card';
import { ConfirmDeleteDialog } from '@/components/ui/confirm-delete-dialog';
import { Skeleton } from '@/components/ui/skeleton';
import { Table, TableBody, TableCell, TableHead, TableHeader, TableRow } from '@/components/ui/table';
import { useToast } from '@/hooks/use-toast';
import { Pencil, Plus, Trash2 } from 'lucide-react';
import { formatDateTime } from '@/lib/date';
import { formatAutoDisableReason } from './webhook-utils';

interface ProjectWebhooksCardProps {
  orgId: number;
  projectId: number;
  environments: Environment[];
  canManageWebhooks: boolean;
  showCreateButton?: boolean;
}

export function ProjectWebhooksCard({
  orgId,
  projectId,
  environments,
  canManageWebhooks,
  showCreateButton = true,
}: ProjectWebhooksCardProps) {
  const queryClient = useQueryClient();
  const { toast } = useToast();

  const [deletingWebhook, setDeletingWebhook] = useState<ProjectWebhook | null>(null);

  const queryKey = ['projectWebhooks', orgId, projectId] as const;
  const webhooksPath = `/orgs/${orgId}/projects/${projectId}/integrations/webhooks`;

  const {
    data: webhooks = [],
    isLoading,
    error,
  } = useQuery({
    queryKey,
    queryFn: () => listProjectWebhooks(orgId, projectId),
    enabled: canManageWebhooks,
  });

  const deleteWebhookMutation = useMutation({
    mutationFn: (webhookId: number) => deleteProjectWebhook(orgId, projectId, webhookId),
    onSuccess: async () => {
      toast({ title: 'Webhook deleted', variant: 'success' });
      setDeletingWebhook(null);
      await queryClient.invalidateQueries({ queryKey });
    },
    onError: () => {
      toast({ title: 'Failed to delete webhook', variant: 'destructive' });
    },
  });

  const environmentsById = useMemo(
    () => new Map(environments.map((environment) => [environment.id, environment.data.name])),
    [environments]
  );

  const getEnvironmentLabel = (environmentId?: number): string => {
    if (environmentId == null) return 'All environments';
    return environmentsById.get(environmentId) ?? `Environment #${environmentId}`;
  };

  const getEventCountLabel = (eventCount: number): string =>
    `${eventCount} event${eventCount === 1 ? '' : 's'}`;

  const getEventListTooltip = (eventTypes: string[]): string =>
    eventTypes.join('\n');

  const queryErrorMessage =
    error instanceof ApiError
      ? error.message
      : 'Failed to load webhooks.';

  return (
    <>
      <div className="space-y-4">
        {showCreateButton && canManageWebhooks && (
          <div className="flex justify-end">
            <Button size="sm" asChild>
              <Link to={`${webhooksPath}/new`}>
                <Plus className="w-4 h-4" />
                Create webhook
              </Link>
            </Button>
          </div>
        )}

        {!canManageWebhooks && (
          <Alert>
            <AlertDescription>
              You need project management permission to view and manage webhooks.
            </AlertDescription>
          </Alert>
        )}

        {canManageWebhooks && isLoading && (
          <div className="space-y-3">
            <Skeleton className="h-12 w-full" />
            <Skeleton className="h-12 w-full" />
            <Skeleton className="h-12 w-full" />
          </div>
        )}

        {canManageWebhooks && !isLoading && error != null && (
          <Alert variant="destructive">
            <AlertDescription>{queryErrorMessage}</AlertDescription>
          </Alert>
        )}

        {canManageWebhooks && !isLoading && error == null && webhooks.length === 0 && (
          <Card>
            <EmptyState title="No webhooks configured" description='Use "Create webhook" to add your first destination.' />
          </Card>
        )}

        {canManageWebhooks && !isLoading && error == null && webhooks.length > 0 && (
          <Card>
            <CardContent className="p-0">
              <Table>
                <TableHeader>
                  <TableRow>
                    <TableHead>Name</TableHead>
                    <TableHead>URL</TableHead>
                    <TableHead>Scope</TableHead>
                    <TableHead>Listening to</TableHead>
                    <TableHead>Status</TableHead>
                    <TableHead className="text-right">Actions</TableHead>
                  </TableRow>
                </TableHeader>
                <TableBody>
                  {webhooks.map((webhook) => (
                    <TableRow key={webhook.id}>
                      <TableCell className="font-medium">
                        {webhook.name}
                      </TableCell>
                      <TableCell className="max-w-[360px] truncate">
                        <span title={webhook.url}>{webhook.url}</span>
                      </TableCell>
                      <TableCell>{getEnvironmentLabel(webhook.environmentId)}</TableCell>
                      <TableCell>
                        <span title={getEventListTooltip(webhook.eventTypes ?? [])}>
                          {getEventCountLabel((webhook.eventTypes ?? []).length)}
                        </span>
                      </TableCell>
                      <TableCell>
                        {webhook.enabled ? (
                          <Badge variant="success">Enabled</Badge>
                        ) : webhook.disabledBySystem ? (
                          <div className="space-y-1">
                            <Badge variant="destructive">Auto-disabled</Badge>
                            <p
                              className="text-xs text-muted-foreground"
                              title={formatAutoDisableReason(webhook.disabledReason)}
                            >
                              {formatAutoDisableReason(webhook.disabledReason)}
                              {webhook.disabledAt ? ` (${formatDateTime(webhook.disabledAt)})` : ''}
                            </p>
                          </div>
                        ) : (
                          <Badge variant="secondary" className="text-muted-foreground">
                            Disabled
                          </Badge>
                        )}
                      </TableCell>
                      <TableCell className="text-right">
                        <div className="inline-flex items-center gap-2">
                          <Button variant="outline" size="sm" asChild>
                            <Link to={`${webhooksPath}/${webhook.id}/edit`}>
                              <Pencil className="w-4 h-4" />
                              Edit
                            </Link>
                          </Button>
                          <Button variant="destructive" size="sm" onClick={() => { setDeletingWebhook(webhook); }}>
                            <Trash2 className="w-4 h-4" />
                            Delete
                          </Button>
                        </div>
                      </TableCell>
                    </TableRow>
                  ))}
                </TableBody>
              </Table>
            </CardContent>
          </Card>
        )}
      </div>

      <ConfirmDeleteDialog
        open={deletingWebhook != null}
        onOpenChange={(open) => {
          if (!open) setDeletingWebhook(null);
        }}
        title="Delete Webhook"
        description={
          deletingWebhook
            ? `Delete webhook "${deletingWebhook.name}"? Delivery will stop immediately.`
            : 'Delete this webhook?'
        }
        confirmText={deletingWebhook?.name ?? ''}
        onConfirm={async () => {
          if (!deletingWebhook) return;
          await deleteWebhookMutation.mutateAsync(deletingWebhook.id);
        }}
        isDeleting={deleteWebhookMutation.isPending}
      />
    </>
  );
}
