import { useState } from 'react';
import { useQuery, useQueryClient } from '@tanstack/react-query';
import { Card } from '@/components/ui/card';
import { Table, TableBody, TableCell, TableHead, TableHeader, TableRow } from '@/components/ui/table';
import { Badge } from '@/components/ui/badge';
import { Button } from '@/components/ui/button';
import { Skeleton } from '@/components/ui/skeleton';
import { Alert, AlertDescription } from '@/components/ui/alert';
import { AdminDeleteUserDialog } from './AdminDeleteUserDialog';
import { AdminPasswordResetDialog } from './AdminPasswordResetDialog';
import { getSystemUsers } from '@/api/system';
import { ApiError } from '@/api/client';
import type { SystemUserResponse } from '@/api/types';
import { ChevronLeft, ChevronRight, KeyRound, Trash2 } from 'lucide-react';
import { formatDate, formatRelativeTime } from '@/lib/date';
import { useAuth } from '@/lib/auth-context';
import { useToast } from '@/hooks/use-toast';

const PAGE_SIZE = 20;

export function AdminUsersPage() {
  const [page, setPage] = useState(0);
  const [userToDelete, setUserToDelete] = useState<SystemUserResponse | null>(null);
  const [userToReset, setUserToReset] = useState<SystemUserResponse | null>(null);
  const { user: currentUser } = useAuth();
  const { toast } = useToast();
  const queryClient = useQueryClient();

  const { data, isLoading, error } = useQuery({
    queryKey: ['system-users', page],
    queryFn: () => getSystemUsers({ limit: PAGE_SIZE, offset: page * PAGE_SIZE }),
  });

  const handleDeleted = async () => {
    if (!userToDelete) return;
    toast({ title: 'User deleted', description: `${userToDelete.email} has been removed.` });
    await queryClient.invalidateQueries({ queryKey: ['system-users'] });
  };

  const users: SystemUserResponse[] = data?.items ?? [];
  const total = data?.total ?? 0;
  const totalPages = Math.ceil(total / PAGE_SIZE);
  const canGoBack = page > 0;
  const canGoForward = page < totalPages - 1;

  if (isLoading && users.length === 0) {
    return (
      <div>
        <h1 className="text-lg font-semibold mb-4 sm:mb-6">Users</h1>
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
    const errorMessage = error instanceof ApiError ? error.message : 'Failed to load users';
    return (
      <div>
        <h1 className="text-lg font-semibold mb-4 sm:mb-6">Users</h1>
        <Alert variant="destructive">
          <AlertDescription>{errorMessage}</AlertDescription>
        </Alert>
      </div>
    );
  }

  return (
    <div>
      <div className="flex flex-col sm:flex-row sm:items-center justify-between gap-2 sm:gap-4 mb-4 sm:mb-6">
        <h1 className="text-lg font-semibold">Users</h1>
        <Badge variant="secondary">{total} total</Badge>
      </div>

      <Card>
        <div className="overflow-x-auto">
          <Table className="min-w-[600px]">
          <TableHeader>
            <TableRow>
              <TableHead>Name</TableHead>
              <TableHead>Email</TableHead>
              <TableHead>Auth Method</TableHead>
              <TableHead>Organizations</TableHead>
              <TableHead>Last Active</TableHead>
              <TableHead>Created</TableHead>
              <TableHead className="w-12 text-right">Actions</TableHead>
            </TableRow>
          </TableHeader>
          <TableBody>
            {users.map((user) => (
              <TableRow key={user.id}>
                <TableCell className="font-medium">
                  {user.firstName} {user.lastName}
                </TableCell>
                <TableCell className="text-muted-foreground">
                  {user.email}
                </TableCell>
                <TableCell>
                  <Badge variant="outline" className="capitalize">
                    {user.authMethod === 'oidc' ? 'SSO' : 'Password'}
                  </Badge>
                </TableCell>
                <TableCell>
                  {user.organizationCount}
                </TableCell>
                <TableCell className="text-muted-foreground">
                  {user.lastActiveAt ? formatRelativeTime(user.lastActiveAt) : 'Never'}
                </TableCell>
                <TableCell className="text-muted-foreground">
                  {formatDate(user.createdAt)}
                </TableCell>
                <TableCell className="text-right whitespace-nowrap">
                  {currentUser?.id !== user.id && user.authMethod !== 'oidc' && (
                    <Button
                      variant="ghost"
                      size="icon"
                      className="text-muted-foreground hover:text-foreground"
                      onClick={() => { setUserToReset(user); }}
                      title="Create password reset link"
                      aria-label={`Create password reset link for ${user.email}`}
                    >
                      <KeyRound className="w-4 h-4" />
                    </Button>
                  )}
                  {currentUser?.id !== user.id && (
                    <Button
                      variant="ghost"
                      size="icon"
                      className="text-muted-foreground hover:text-destructive"
                      onClick={() => { setUserToDelete(user); }}
                      aria-label={`Delete ${user.email}`}
                    >
                      <Trash2 className="w-4 h-4" />
                    </Button>
                  )}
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

      {userToReset && (
        <AdminPasswordResetDialog user={userToReset} onClose={() => { setUserToReset(null); }} />
      )}

      {userToDelete && (
        <AdminDeleteUserDialog
          open={true}
          onOpenChange={(open) => { if (!open) setUserToDelete(null); }}
          user={userToDelete}
          onDeleted={handleDeleted}
        />
      )}
    </div>
  );
}
