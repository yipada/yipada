import { EmptyState } from '@/components/ui/empty-state';
import { useState } from 'react';
import { useQuery } from '@tanstack/react-query';
import { Card } from '@/components/ui/card';
import { Table, TableBody, TableCell, TableHead, TableHeader, TableRow } from '@/components/ui/table';
import { Badge } from '@/components/ui/badge';
import { Button } from '@/components/ui/button';
import { Skeleton } from '@/components/ui/skeleton';
import { Alert, AlertDescription } from '@/components/ui/alert';
import {
  Select,
  SelectContent,
  SelectItem,
  SelectTrigger,
  SelectValue,
} from '@/components/ui/select';
import { getSystemConnections, getSystemOrganizations } from '@/api/system';
import { ApiError } from '@/api/client';
import type { SystemConnectionResponse } from '@/api/types';
import { RefreshCw, ChevronLeft, ChevronRight } from 'lucide-react';

const PAGE_SIZE = 20;

function formatDuration(connectedAt: string): string {
  const start = new Date(connectedAt);
  const now = new Date();
  const seconds = Math.floor((now.getTime() - start.getTime()) / 1000);

  if (seconds < 60) return `${seconds}s`;
  if (seconds < 3600) return `${Math.floor(seconds / 60)}m`;
  if (seconds < 86400) return `${Math.floor(seconds / 3600)}h ${Math.floor((seconds % 3600) / 60)}m`;
  return `${Math.floor(seconds / 86400)}d ${Math.floor((seconds % 86400) / 3600)}h`;
}

export function AdminConnectionsPage() {
  const [page, setPage] = useState(0);
  const [selectedOrgId, setSelectedOrgId] = useState<number | undefined>(undefined);

  const { data: orgsData } = useQuery({
    queryKey: ['system-organizations-all'],
    queryFn: () => getSystemOrganizations({ limit: 100 }),
  });

  const { data, isLoading, isFetching, error, refetch } = useQuery({
    queryKey: ['system-connections', page, selectedOrgId],
    queryFn: () => getSystemConnections({
      limit: PAGE_SIZE,
      offset: page * PAGE_SIZE,
      organizationId: selectedOrgId,
    }),
  });

  const organizations = orgsData?.items ?? [];
  const connections: SystemConnectionResponse[] = data?.items ?? [];
  const total = data?.total ?? 0;
  const totalPages = Math.ceil(total / PAGE_SIZE);
  const canGoBack = page > 0;
  const canGoForward = page < totalPages - 1;
  const isRefreshing = isFetching && !isLoading;

  const handleOrgChange = (value: string) => {
    setSelectedOrgId(value === 'all' ? undefined : parseInt(value, 10));
    setPage(0);
  };

  if (isLoading && connections.length === 0) {
    return (
      <div>
        <h1 className="text-lg font-semibold mb-4 sm:mb-6">Live Connections</h1>
        <Card>
          <div className="p-4 space-y-3">
            {Array.from({ length: 5 }, (_, i) => (
              <Skeleton key={`skeleton-${i}`} className="h-12 w-full" />
            ))}
          </div>
        </Card>
      </div>
    );
  }

  if (error) {
    const errorMessage = error instanceof ApiError ? error.message : 'Failed to load connections';
    return (
      <div>
        <h1 className="text-lg font-semibold mb-4 sm:mb-6">Live Connections</h1>
        <Alert variant="destructive">
          <AlertDescription>{errorMessage}</AlertDescription>
        </Alert>
      </div>
    );
  }

  return (
    <div>
      <div className="flex flex-col sm:flex-row sm:items-center justify-between gap-4 mb-4 sm:mb-6">
        <div className="flex items-center gap-3">
          <h1 className="text-lg font-semibold">Live Connections</h1>
          <Badge variant="secondary">{total} active</Badge>
        </div>
        <div className="flex items-center gap-2">
          <Select
            value={selectedOrgId?.toString() ?? 'all'}
            onValueChange={handleOrgChange}
          >
            <SelectTrigger className="w-[200px]">
              <SelectValue placeholder="All organizations" />
            </SelectTrigger>
            <SelectContent>
              <SelectItem value="all">All organizations</SelectItem>
              {organizations.map((org) => (
                <SelectItem key={org.id} value={org.id.toString()}>
                  {org.name}
                </SelectItem>
              ))}
            </SelectContent>
          </Select>
          <Button
            variant="outline"
            size="sm"
            onClick={() => void refetch()}
            disabled={isFetching}
          >
            <RefreshCw className={`w-4 h-4 ${isRefreshing ? 'animate-spin' : ''}`} />
            Refresh
          </Button>
        </div>
      </div>

      {total === 0 ? (
        <Card>
<EmptyState title="No active connections" description={selectedOrgId
                ? 'No SDK clients are currently connected for this organization.'
                : 'SDK clients will appear here when they connect via SSE.'} />
</Card>
      ) : (
        <>
          <Card>
            <div className="overflow-x-auto">
              <Table className="min-w-[700px]">
                <TableHeader>
                <TableRow>
                  <TableHead>Organization</TableHead>
                  <TableHead>Project</TableHead>
                  <TableHead>Environment</TableHead>
                  <TableHead>SDK</TableHead>
                  <TableHead>Duration</TableHead>
                  <TableHead>IP Address</TableHead>
                </TableRow>
              </TableHeader>
              <TableBody>
                {connections.map((conn) => (
                  <TableRow key={conn.id}>
                    <TableCell className="font-medium">
                      {conn.organizationName}
                    </TableCell>
                    <TableCell className="text-muted-foreground">
                      {conn.projectName}
                    </TableCell>
                    <TableCell>
                      <Badge variant="outline">{conn.environmentName}</Badge>
                    </TableCell>
                    <TableCell>
                      {conn.sdkName ? (
                        <span className="text-sm">
                          {conn.sdkName}
                          {conn.sdkVersion && (
                            <span className="text-muted-foreground ml-1">v{conn.sdkVersion}</span>
                          )}
                        </span>
                      ) : (
                        <span className="text-muted-foreground">Unknown</span>
                      )}
                    </TableCell>
                    <TableCell className="text-muted-foreground">
                      {formatDuration(conn.connectedAt)}
                    </TableCell>
                    <TableCell className="text-muted-foreground font-mono text-sm">
                      {conn.ipAddress ?? '-'}
                    </TableCell>
                  </TableRow>
                ))}
              </TableBody>
            </Table>
            </div>
          </Card>

          {totalPages > 1 && (
            <div className="flex flex-col sm:flex-row items-center justify-between gap-4 mt-4">
              <p className="text-sm text-muted-foreground">
                Showing {page * PAGE_SIZE + 1}-{Math.min((page + 1) * PAGE_SIZE, total)} of {total}
              </p>
              <div className="flex items-center gap-2">
                <Button
                  variant="outline"
                  size="sm"
                  onClick={() => setPage(p => p - 1)}
                  disabled={!canGoBack || isLoading}
                >
                  <ChevronLeft className="w-4 h-4" />
                  Previous
                </Button>
                <span className="text-sm text-muted-foreground px-2">
                  Page {page + 1} of {totalPages}
                </span>
                <Button
                  variant="outline"
                  size="sm"
                  onClick={() => setPage(p => p + 1)}
                  disabled={!canGoForward || isLoading}
                >
                  Next
                  <ChevronRight className="w-4 h-4" />
                </Button>
              </div>
            </div>
          )}
        </>
      )}
    </div>
  );
}
