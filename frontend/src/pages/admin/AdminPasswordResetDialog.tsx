import { useState } from 'react';
import { Alert, AlertDescription } from '@/components/ui/alert';
import { Button } from '@/components/ui/button';
import { Dialog, DialogContent, DialogDescription, DialogFooter, DialogHeader, DialogTitle } from '@/components/ui/dialog';
import { CopyableLink } from '@/components/shared/CopyableLink';
import { createPasswordResetLink } from '@/api/system';
import { ApiError } from '@/api/client';
import type { SystemUserResponse } from '@/api/types';

interface AdminPasswordResetDialogProps {
  user: SystemUserResponse;
  onClose: () => void;
}

export function AdminPasswordResetDialog({ user, onClose }: AdminPasswordResetDialogProps) {
  const [resetUrl, setResetUrl] = useState<string | null>(null);
  const [error, setError] = useState('');
  const [isCreating, setIsCreating] = useState(false);

  const handleCreate = async () => {
    setError('');
    setIsCreating(true);
    try {
      const { resetUrl: url } = await createPasswordResetLink(user.id);
      setResetUrl(url);
    } catch (err) {
      setError(err instanceof ApiError ? err.message : 'Failed to create the reset link');
    } finally {
      setIsCreating(false);
    }
  };

  return (
    <Dialog open onOpenChange={(open) => { if (!open) onClose(); }}>
      <DialogContent className="max-w-lg">
        <DialogHeader>
          <DialogTitle>Password reset link</DialogTitle>
          <DialogDescription>
            {resetUrl
              ? `Send this link to ${user.email}.`
              : `Create a link that lets ${user.email} set a new password. Any earlier reset link stops working.`}
          </DialogDescription>
        </DialogHeader>
        {error && (
          <Alert variant="destructive">
            <AlertDescription>{error}</AlertDescription>
          </Alert>
        )}
        {resetUrl && (
          <>
            <CopyableLink url={resetUrl} label="Password reset link" />
            <p className="text-xs text-muted-foreground">
              Anyone with this link can take over the account, so send it privately. It works once and expires after 24 hours.
            </p>
          </>
        )}
        <DialogFooter>
          {resetUrl ? (
            <Button onClick={onClose}>Done</Button>
          ) : (
            <>
              <Button variant="outline" onClick={onClose}>Cancel</Button>
              <Button onClick={() => { void handleCreate(); }} disabled={isCreating}>
                {isCreating ? 'Creating...' : 'Create link'}
              </Button>
            </>
          )}
        </DialogFooter>
      </DialogContent>
    </Dialog>
  );
}
