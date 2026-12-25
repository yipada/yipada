import { useState } from 'react';
import { useQuery } from '@tanstack/react-query';
import { listWebhookDeliveries, listWebhookDeliveryAttempts } from '@/api/webhooks';
import type { DeliveryLogEntryResponse, DeliveryAttemptResponse } from '@/api/types';
import { Badge } from '@/components/ui/badge';
import { Button } from '@/components/ui/button';
import { Card, CardContent, CardDescription, CardHeader, CardTitle } from '@/components/ui/card';
import {
  Table,
  TableBody,
  TableCell,
  TableHead,
  TableHeader,
  TableRow,
} from '@/components/ui/table';
import { Skeleton } from '@/components/ui/skeleton';
import { Alert, AlertDescription } from '@/components/ui/alert';
import { ChevronDown, ChevronRight, ChevronLeft, RefreshCw } from 'lucide-react';
import { formatDateTime, formatRelativeTime } from '@/lib/date';

const PAGE_SIZE = 20;

function statusBadge(status: string) {
  switch (status) {
    case 'succeeded':
      return <Badge variant="success">Succeeded</Badge>;
    case 'pending':
      return <Badge variant="secondary">Pending</Badge>;
    case 'in_progress':
      return <Badge variant="accent">In Progress</Badge>;
    case 'retry_scheduled':
      return <Badge variant="warning">Retry Scheduled</Badge>;
    case 'failed_permanent':
      return <Badge variant="destructive">Failed</Badge>;
    case 'dead_letter':
      return <Badge variant="destructive">Dead Letter</Badge>;
    case 'skipped':
      return <Badge variant="outline">Skipped</Badge>;
    default:
      return <Badge variant="outline">{status}</Badge>;
  }
}

function AttemptRows({
  orgId,
  projectId,
  webhookId,
  deliveryId,
}: {
  orgId: number;
  projectId: number;
  webhookId: number;
  deliveryId: number;
}) {
  const { data: attempts, isLoading, error } = useQuery({
    queryKey: ['webhookDeliveryAttempts', orgId, projectId, webhookId, deliveryId],
    queryFn: () => listWebhookDeliveryAttempts(orgId, projectId, webhookId, deliveryId),
  });

  if (isLoading) {
    return (
      <TableRow>
        <TableCell colSpan={6} className="bg-muted/30 pl-10">
          <Skeleton className="h-4 w-48" />
        </TableCell>
      </TableRow>
    );
  }

  if (error || !attempts || attempts.length === 0) {
    return (
      <TableRow>
        <TableCell colSpan={6} className="bg-muted/30 pl-10 text-sm text-muted-foreground">
          {error ? 'Failed to load attempts.' : 'No attempts recorded.'}
        </TableCell>
      </TableRow>
    );
  }

  return (
    <>
      <TableRow>
        <TableCell colSpan={6} className="bg-muted/30 px-4 py-2">
          <div className="text-xs font-medium text-muted-foreground mb-1 pl-6">Attempts</div>
          <div className="overflow-x-auto pl-6">
            <table className="w-full text-xs">
              <thead>
                <tr className="text-muted-foreground">
                  <th className="text-left py-1 pr-4 font-medium">#</th>
                  <th className="text-left py-1 pr-4 font-medium">Started</th>
                  <th className="text-left py-1 pr-4 font-medium">Duration</th>
                  <th className="text-left py-1 pr-4 font-medium">HTTP Status</th>
                  <th className="text-left py-1 font-medium">Error</th>
                </tr>
              </thead>
              <tbody>
                {attempts.map((attempt: DeliveryAttemptResponse) => (
                  <tr key={attempt.id} className="border-t border-border/50">
                    <td className="py-1 pr-4">{attempt.attemptNo}</td>
                    <td className="py-1 pr-4">{formatDateTime(attempt.startedAt)}</td>
                    <td className="py-1 pr-4">
                      {attempt.durationMs != null ? `${attempt.durationMs}ms` : '-'}
                    </td>
                    <td className="py-1 pr-4">
                      {attempt.responseStatus != null ? (
                        <span className={attempt.responseStatus >= 200 && attempt.responseStatus < 300 ? 'text-success' : 'text-destructive'}>
                          {attempt.responseStatus}
                        </span>
                      ) : '-'}
                    </td>
                    <td className="py-1 text-muted-foreground truncate max-w-[300px]" title={attempt.errorMessage ?? undefined}>
                      {attempt.errorMessage ?? '-'}
                    </td>
                  </tr>
                ))}
              </tbody>
            </table>
          </div>
        </TableCell>
      </TableRow>
    </>
  );
}

function DeliveryRow({
  entry,
  orgId,
  projectId,
  webhookId,
}: {
  entry: DeliveryLogEntryResponse;
  orgId: number;
  projectId: number;
  webhookId: number;
}) {
  const [expanded, setExpanded] = useState(false);

  return (
    <>
      <TableRow
        className="cursor-pointer hover:bg-muted/50"
        onClick={() => { setExpanded((prev) => !prev); }}
      >
        <TableCell className="w-8">
          {expanded ? (
            <ChevronDown className="w-4 h-4 text-muted-foreground" />
          ) : (
            <ChevronRight className="w-4 h-4 text-muted-foreground" />
          )}
        </TableCell>
        <TableCell className="font-mono text-xs truncate max-w-[120px]" title={entry.eventType}>
          {entry.eventType}
        </TableCell>
        <TableCell>{statusBadge(entry.status)}</TableCell>
        <TableCell className="text-center">{entry.attemptCount}</TableCell>
        <TableCell>
          {entry.lastHttpStatus != null ? (
            <span className={entry.lastHttpStatus >= 200 && entry.lastHttpStatus < 300 ? 'text-success' : 'text-destructive'}>
              {entry.lastHttpStatus}
            </span>
          ) : '-'}
        </TableCell>
        <TableCell className="text-sm text-muted-foreground" title={formatDateTime(entry.createdAt)}>{formatRelativeTime(entry.createdAt)}</TableCell>
      </TableRow>
      {expanded && (
        <AttemptRows
          orgId={orgId}
          projectId={projectId}
          webhookId={webhookId}
          deliveryId={entry.id}
        />
      )}
    </>
  );
}

interface WebhookDeliveryLogProps {
  orgId: number;
  projectId: number;
  webhookId: number;
  active?: boolean;
}

export function WebhookDeliveryLog({ orgId, projectId, webhookId, active = true }: WebhookDeliveryLogProps) {
  const [page, setPage] = useState(0);

  const { data, isLoading, error, refetch, isFetching } = useQuery({
    queryKey: ['webhookDeliveries', orgId, projectId, webhookId, page],
    queryFn: () => listWebhookDeliveries(orgId, projectId, webhookId, PAGE_SIZE, page * PAGE_SIZE),
    refetchInterval: active ? 10_000 : false,
  });

  const items = data?.items ?? [];
  const total = data?.total ?? 0;
  const totalPages = Math.max(1, Math.ceil(total / PAGE_SIZE));

  return (
    <Card>
      <CardHeader className="flex flex-col gap-3 sm:flex-row sm:items-start sm:justify-between">
        <div>
          <CardTitle>Delivery log</CardTitle>
          <CardDescription>Recent deliveries for this webhook destination.</CardDescription>
        </div>
        <Button
          variant="outline"
          size="sm"
          onClick={() => { void refetch(); }}
          disabled={isFetching}
        >
          <RefreshCw className={`w-4 h-4 ${isFetching ? 'animate-spin' : ''}`} />
          Refresh
        </Button>
      </CardHeader>
      <CardContent>
        {isLoading ? (
          <div className="space-y-2">
            <Skeleton className="h-8 w-full" />
            <Skeleton className="h-8 w-full" />
            <Skeleton className="h-8 w-full" />
          </div>
        ) : error ? (
          <Alert variant="destructive">
            <AlertDescription>
              Failed to load delivery log.
              <Button variant="link" size="sm" className="ml-2 h-auto p-0" onClick={() => { void refetch(); }}>
                Retry
              </Button>
            </AlertDescription>
          </Alert>
        ) : items.length === 0 ? (
          <p className="text-sm text-muted-foreground py-4 text-center">
            No deliveries yet. Events will appear here after they are sent.
          </p>
        ) : (
          <>
            <div className="overflow-x-auto">
              <Table>
                <TableHeader>
                  <TableRow>
                    <TableHead className="w-8" />
                    <TableHead>Event Type</TableHead>
                    <TableHead>Status</TableHead>
                    <TableHead className="text-center">Attempts</TableHead>
                    <TableHead>HTTP</TableHead>
                    <TableHead>Created</TableHead>
                  </TableRow>
                </TableHeader>
                <TableBody>
                  {items.map((entry: DeliveryLogEntryResponse) => (
                    <DeliveryRow
                      key={entry.id}
                      entry={entry}
                      orgId={orgId}
                      projectId={projectId}
                      webhookId={webhookId}
                    />
                  ))}
                </TableBody>
              </Table>
            </div>
            {totalPages > 1 && (
              <div className="flex items-center justify-between pt-4 text-sm text-muted-foreground">
                <span>
                  {total} {total === 1 ? 'delivery' : 'deliveries'}
                </span>
                <div className="flex items-center gap-2">
                  <Button
                    variant="outline"
                    size="sm"
                    disabled={page === 0}
                    onClick={() => { setPage((p) => Math.max(0, p - 1)); }}
                    aria-label="Previous page"
                  >
                    <ChevronLeft className="w-4 h-4" />
                  </Button>
                  <span>
                    Page {page + 1} of {totalPages}
                  </span>
                  <Button
                    variant="outline"
                    size="sm"
                    disabled={page >= totalPages - 1}
                    onClick={() => { setPage((p) => p + 1); }}
                    aria-label="Next page"
                  >
                    <ChevronRight className="w-4 h-4" />
                  </Button>
                </div>
              </div>
            )}
          </>
        )}
      </CardContent>
    </Card>
  );
}
