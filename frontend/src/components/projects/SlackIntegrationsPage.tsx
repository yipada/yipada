import { EmptyState } from '@/components/ui/empty-state';
import { useMemo, useState } from 'react';
import { Link, useSearchParams } from 'react-router-dom';
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { deleteSlackIntegration, listSlackIntegrations } from '@/api/slack';
import { ApiError } from '@/api/client';
import type { Environment, SlackIntegration } from '@/api/types';
import { Alert, AlertDescription } from '@/components/ui/alert';
import { Badge } from '@/components/ui/badge';
import { Button } from '@/components/ui/button';
import { Card, CardContent } from '@/components/ui/card';
import { ConfirmDeleteDialog } from '@/components/ui/confirm-delete-dialog';
import { Skeleton } from '@/components/ui/skeleton';
import { Table, TableBody, TableCell, TableHead, TableHeader, TableRow } from '@/components/ui/table';
import { useToast } from '@/hooks/use-toast';
import { Pencil, Trash2 } from 'lucide-react';
import { formatDateTime } from '@/lib/date';
import { formatAutoDisableReason } from './webhook-utils';

interface SlackIntegrationsPageProps {
  orgId: number;
  projectId: number;
  environments: Environment[];
  canManage: boolean;
}

export function SlackIntegrationsPage({
  orgId,
  projectId,
  environments,
  canManage,
}: SlackIntegrationsPageProps) {
  const queryClient = useQueryClient();
  const { toast } = useToast();
  const [searchParams, setSearchParams] = useSearchParams();
  const urlError = searchParams.get('error');

  const [deletingItem, setDeletingItem] = useState<SlackIntegration | null>(null);

  const queryKey = ['slackIntegrations', orgId, projectId] as const;
  const basePath = `/orgs/${orgId}/projects/${projectId}/integrations/slack`;

  const {
    data: integrations = [],
    isLoading,
    error,
  } = useQuery({
    queryKey,
    queryFn: () => listSlackIntegrations(orgId, projectId),
    enabled: canManage,
  });

  const deleteMutation = useMutation({
    mutationFn: (slackId: number) => deleteSlackIntegration(orgId, projectId, slackId),
    onSuccess: async () => {
      toast({ title: 'Slack integration deleted', variant: 'success' });
      setDeletingItem(null);
      await queryClient.invalidateQueries({ queryKey });
    },
    onError: () => {
      toast({ title: 'Failed to delete Slack integration', variant: 'destructive' });
    },
  });

  const environmentsById = useMemo(
    () => new Map(environments.map((env) => [env.id, env.data.name])),
    [environments]
  );

  const getEnvironmentLabel = (environmentId?: number): string => {
    if (environmentId == null) return 'All environments';
    return environmentsById.get(environmentId) ?? `Environment #${environmentId}`;
  };

  const queryErrorMessage =
    error instanceof ApiError
      ? error.message
      : 'Failed to load Slack integrations.';

  return (
    <>
      <div className="space-y-4">
        {!canManage && (
          <Alert>
            <AlertDescription>
              You need project management permission to view and manage Slack integrations.
            </AlertDescription>
          </Alert>
        )}

        {urlError && (
          <Alert variant="destructive">
            <AlertDescription className="flex items-center justify-between">
              <span>{urlError}</span>
              <Button
                variant="ghost"
                size="sm"
                className="h-auto p-1 -mr-1"
                onClick={() => {
                  setSearchParams((prev) => {
                    prev.delete('error');
                    return prev;
                  });
                }}
              >
                &times;
              </Button>
            </AlertDescription>
          </Alert>
        )}

        {canManage && isLoading && (
          <div className="space-y-3">
            <Skeleton className="h-12 w-full" />
            <Skeleton className="h-12 w-full" />
            <Skeleton className="h-12 w-full" />
          </div>
        )}

        {canManage && !isLoading && error != null && (
          <Alert variant="destructive">
            <AlertDescription>{queryErrorMessage}</AlertDescription>
          </Alert>
        )}

        {canManage && !isLoading && error == null && integrations.length === 0 && (
          <Card>
            <EmptyState title="No Slack integrations configured" description='Create a Slack integration to receive flag change notifications.' />
          </Card>
        )}

        {canManage && !isLoading && error == null && integrations.length > 0 && (
          <Card>
            <CardContent className="p-0">
              <Table>
                <TableHeader>
                  <TableRow>
                    <TableHead>Name</TableHead>
                    <TableHead>Channel</TableHead>
                    <TableHead>Scope</TableHead>
                    <TableHead>Status</TableHead>
                    <TableHead className="text-right">Actions</TableHead>
                  </TableRow>
                </TableHeader>
                <TableBody>
                  {integrations.map((item) => (
                    <TableRow key={item.id}>
                      <TableCell className="font-medium">
                        {item.name}
                      </TableCell>
                      <TableCell className="max-w-[360px] truncate">
                        {item.channelName ? (
                          <span>
                            <span className="font-medium">#{item.channelName}</span>
                            {item.teamName && (
                              <span className="text-muted-foreground ml-1">({item.teamName})</span>
                            )}
                          </span>
                        ) : (
                          <span className="text-muted-foreground">—</span>
                        )}
                      </TableCell>
                      <TableCell>{getEnvironmentLabel(item.environmentId)}</TableCell>
                      <TableCell>
                        {item.enabled ? (
                          <Badge variant="success">Enabled</Badge>
                        ) : item.disabledBySystem ? (
                          <div className="space-y-1">
                            <Badge variant="destructive">Auto-disabled</Badge>
                            <p
                              className="text-xs text-muted-foreground"
                              title={formatAutoDisableReason(item.disabledReason)}
                            >
                              {formatAutoDisableReason(item.disabledReason)}
                              {item.disabledAt ? ` (${formatDateTime(item.disabledAt)})` : ''}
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
                            <Link to={`${basePath}/${item.id}/edit`}>
                              <Pencil className="w-4 h-4" />
                              Edit
                            </Link>
                          </Button>
                          <Button variant="destructive" size="sm" onClick={() => { setDeletingItem(item); }}>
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
        open={deletingItem != null}
        onOpenChange={(open) => {
          if (!open) setDeletingItem(null);
        }}
        title="Delete Slack Integration"
        description={
          deletingItem
            ? `Delete Slack integration "${deletingItem.name}"? Notifications will stop immediately.`
            : 'Delete this Slack integration?'
        }
        confirmText={deletingItem?.name ?? ''}
        onConfirm={async () => {
          if (!deletingItem) return;
          await deleteMutation.mutateAsync(deletingItem.id);
        }}
        isDeleting={deleteMutation.isPending}
      />
    </>
  );
}
