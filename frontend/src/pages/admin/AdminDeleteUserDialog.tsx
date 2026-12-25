import { useEffect, useState } from 'react';
import {
  Dialog,
  DialogContent,
  DialogDescription,
  DialogFooter,
  DialogHeader,
  DialogTitle,
} from '@/components/ui/dialog';
import { Button } from '@/components/ui/button';
import { Input } from '@/components/ui/input';
import { Label } from '@/components/ui/label';
import { Alert, AlertDescription } from '@/components/ui/alert';
import { AlertTriangle, Loader2 } from 'lucide-react';
import { ApiError } from '@/api/client';
import { deleteSystemUser, getSystemUserDeletionPreview } from '@/api/system';
import type { DeletionPreviewResponse, SystemUserResponse } from '@/api/types';

interface AdminDeleteUserDialogProps {
  open: boolean;
  onOpenChange: (open: boolean) => void;
  user: SystemUserResponse;
  onDeleted: () => void | Promise<void>;
}

export function AdminDeleteUserDialog({ open, onOpenChange, user, onDeleted }: AdminDeleteUserDialogProps) {
  const [preview, setPreview] = useState<DeletionPreviewResponse | null>(null);
  const [isLoadingPreview, setIsLoadingPreview] = useState(false);
  const [previewError, setPreviewError] = useState('');

  const [confirmValue, setConfirmValue] = useState('');
  const [isDeleting, setIsDeleting] = useState(false);
  const [deleteError, setDeleteError] = useState('');

  useEffect(() => {
    if (!open) return;
    setPreview(null);
    setPreviewError('');
    setConfirmValue('');
    setDeleteError('');
    setIsLoadingPreview(true);
    getSystemUserDeletionPreview(user.id)
      .then(setPreview)
      .catch((err: unknown) => {
        setPreviewError(err instanceof ApiError ? err.message : 'Failed to load deletion preview');
      })
      .finally(() => { setIsLoadingPreview(false); });
  }, [open, user.id]);

  const isConfirmed = confirmValue.toLowerCase() === user.email.toLowerCase();
  const canSubmit = preview?.canDelete === true && isConfirmed && !isDeleting;

  const handleDelete = async () => {
    if (!canSubmit) return;
    setIsDeleting(true);
    setDeleteError('');
    try {
      await deleteSystemUser(user.id);
      await onDeleted();
      onOpenChange(false);
    } catch (err) {
      setDeleteError(err instanceof ApiError ? err.message : 'Failed to delete user');
      setIsDeleting(false);
    }
  };

  return (
    <Dialog open={open} onOpenChange={onOpenChange}>
      <DialogContent>
        <DialogHeader>
          <DialogTitle className="flex items-center gap-2">
            <AlertTriangle className="w-5 h-5 text-destructive" />
            Delete user?
          </DialogTitle>
          <DialogDescription>
            This permanently deletes <span className="font-mono">{user.email}</span> and any
            organizations where they are the only member. This action cannot be undone.
          </DialogDescription>
        </DialogHeader>

        <div className="py-4 space-y-4">
          {isLoadingPreview ? (
            <div className="flex items-center justify-center py-8">
              <Loader2 className="w-6 h-6 animate-spin text-muted-foreground" />
            </div>
          ) : previewError ? (
            <Alert variant="destructive">
              <AlertDescription>{previewError}</AlertDescription>
            </Alert>
          ) : preview ? (
            <>
              {preview.organizationsRequiringNewAdmin.length > 0 && (
                <Alert variant="destructive">
                  <AlertTriangle className="h-4 w-4" />
                  <AlertDescription>
                    <p className="font-medium mb-1">Cannot delete: last administrator</p>
                    <p className="text-sm">
                      User is the last administrator of the following organization
                      {preview.organizationsRequiringNewAdmin.length !== 1 ? 's' : ''}. Promote
                      another admin first:
                    </p>
                    <ul className="text-sm list-disc list-inside mt-2">
                      {preview.organizationsRequiringNewAdmin.map((org) => (
                        <li key={org.id}>{org.name}</li>
                      ))}
                    </ul>
                  </AlertDescription>
                </Alert>
              )}

              {preview.organizationsToDelete.length > 0 && (
                <div className="space-y-2">
                  <p className="text-sm font-medium text-destructive">
                    The following organization
                    {preview.organizationsToDelete.length !== 1 ? 's' : ''} will be cascaded:
                  </p>
                  <ul className="text-sm list-disc list-inside text-muted-foreground bg-destructive/10 rounded-md p-3">
                    {preview.organizationsToDelete.map((org) => (
                      <li key={org.id}>{org.name}</li>
                    ))}
                  </ul>
                </div>
              )}

              <div className="rounded-md border bg-muted/50 p-4 space-y-2 text-sm">
                <p className="font-semibold">Effects:</p>
                <ul className="list-disc list-inside space-y-1">
                  <li>User profile and personal data are removed</li>
                  <li>
                    Removed from{' '}
                    <span className="font-semibold">
                      {preview.groupMemberships} group{preview.groupMemberships !== 1 ? 's' : ''}
                    </span>
                  </li>
                  <li>All sessions and refresh tokens are revoked</li>
                </ul>
              </div>

              {preview.canDelete && (
                <div>
                  <Label htmlFor="confirm-email" className="text-sm text-muted-foreground">
                    Type{' '}
                    <span className="font-mono font-semibold text-foreground bg-muted px-1.5 py-0.5 rounded">
                      {user.email}
                    </span>{' '}
                    to confirm
                  </Label>
                  <Input
                    id="confirm-email"
                    className="mt-2"
                    value={confirmValue}
                    onChange={(e) => { setConfirmValue(e.target.value); }}
                    placeholder={user.email}
                    autoComplete="off"
                    autoFocus
                  />
                </div>
              )}

              {deleteError && (
                <Alert variant="destructive">
                  <AlertDescription>{deleteError}</AlertDescription>
                </Alert>
              )}
            </>
          ) : null}
        </div>

        <DialogFooter>
          <Button variant="outline" onClick={() => { onOpenChange(false); }} disabled={isDeleting}>
            Cancel
          </Button>
          <Button variant="destructive" onClick={handleDelete} disabled={!canSubmit}>
            {isDeleting ? 'Deleting...' : 'Delete user'}
          </Button>
        </DialogFooter>
      </DialogContent>
    </Dialog>
  );
}
