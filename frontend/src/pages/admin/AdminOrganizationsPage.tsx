import { useState } from 'react';
import { useNavigate } from 'react-router-dom';
import { useQuery } from '@tanstack/react-query';
import { Card } from '@/components/ui/card';
import { Table, TableBody, TableCell, TableHead, TableHeader, TableRow } from '@/components/ui/table';
import { Badge } from '@/components/ui/badge';
import { Button } from '@/components/ui/button';
import { Skeleton } from '@/components/ui/skeleton';
import { Alert, AlertDescription } from '@/components/ui/alert';
import { getSystemOrganizations } from '@/api/system';
import { ApiError } from '@/api/client';
import type { SystemOrganizationResponse } from '@/api/types';
import { ChevronLeft, ChevronRight } from 'lucide-react';
import { formatDate } from '@/lib/date';

const PAGE_SIZE = 20;

export function AdminOrganizationsPage() {
  const navigate = useNavigate();
  const [page, setPage] = useState(0);

  const { data, isLoading, error } = useQuery({
    queryKey: ['system-organizations', page],
    queryFn: () => getSystemOrganizations({ limit: PAGE_SIZE, offset: page * PAGE_SIZE }),
  });

  const organizations: SystemOrganizationResponse[] = data?.items ?? [];
  const total = data?.total ?? 0;
  const totalPages = Math.ceil(total / PAGE_SIZE);
  const canGoBack = page > 0;
  const canGoForward = page < totalPages - 1;

  if (isLoading && organizations.length === 0) {
    return (
      <div>
        <h1 className="text-lg font-semibold mb-4 sm:mb-6">Organizations</h1>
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
    const errorMessage = error instanceof ApiError ? error.message : 'Failed to load organizations';
    return (
      <div>
        <h1 className="text-lg font-semibold mb-4 sm:mb-6">Organizations</h1>
        <Alert variant="destructive">
          <AlertDescription>{errorMessage}</AlertDescription>
        </Alert>
      </div>
    );
  }

  return (
    <div>
      <div className="flex flex-col sm:flex-row sm:items-center justify-between gap-2 sm:gap-4 mb-4 sm:mb-6">
        <h1 className="text-lg font-semibold">Organizations</h1>
        <Badge variant="secondary">{total} total</Badge>
      </div>

      <Card>
        <div className="overflow-x-auto">
          <Table className="min-w-[500px]">
          <TableHeader>
            <TableRow>
              <TableHead>Name</TableHead>
              <TableHead>Projects</TableHead>
              <TableHead>Users</TableHead>
              <TableHead>Created</TableHead>
              <TableHead className="w-10"><span className="sr-only">View</span></TableHead>
            </TableRow>
          </TableHeader>
          <TableBody>
            {organizations.map((org) => (
              <TableRow
                key={org.id}
                className="cursor-pointer hover:bg-muted/50 group"
                onClick={() => navigate(`/admin/orgs/${org.id}`)}
              >
                <TableCell className="font-medium">
                  {org.name}
                </TableCell>
                <TableCell>
                  <Badge variant="secondary">{org.projectCount}</Badge>
                </TableCell>
                <TableCell>
                  <Badge variant="secondary">{org.userCount}</Badge>
                </TableCell>
                <TableCell className="text-muted-foreground">
                  {formatDate(org.createdAt)}
                </TableCell>
                <TableCell>
                  <ChevronRight className="w-4 h-4 text-muted-foreground group-hover:text-foreground transition-colors" />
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
    </div>
  );
}
