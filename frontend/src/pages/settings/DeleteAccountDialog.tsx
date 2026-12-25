import { useState, useEffect } from 'react';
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
import { Textarea } from '@/components/ui/textarea';
import { Alert, AlertDescription } from '@/components/ui/alert';
import { getDeletionPreview, deleteAccount } from '@/api/auth';
import { ApiError, clearAccessToken } from '@/api/client';
import type { DeletionPreviewResponse, UserInfoResponse } from '@/api/types';
import { AlertTriangle, Loader2 } from 'lucide-react';

interface DeleteAccountDialogProps {
  open: boolean;
  onOpenChange: (open: boolean) => void;
  user: UserInfoResponse;
}

export function DeleteAccountDialog({ open, onOpenChange, user }: DeleteAccountDialogProps) {
  const [step, setStep] = useState<'preview' | 'confirm'>('preview');
  const [preview, setPreview] = useState<DeletionPreviewResponse | null>(null);
  const [isLoadingPreview, setIsLoadingPreview] = useState(false);
  const [previewError, setPreviewError] = useState('');

  const [confirmValue, setConfirmValue] = useState('');
  const [feedback, setFeedback] = useState('');
  const [isDeleting, setIsDeleting] = useState(false);
  const [deleteError, setDeleteError] = useState('');

  const isPasswordUser = user.authMethod === 'password';

  // Load preview when dialog opens
  useEffect(() => {
    if (open) {
      setStep('preview');
      setPreview(null);
      setPreviewError('');
      setConfirmValue('');
      setFeedback('');
      setDeleteError('');
      void loadPreview();
    }
  }, [open]);

  const loadPreview = async () => {
    setIsLoadingPreview(true);
    setPreviewError('');
    try {
      const data = await getDeletionPreview();
      setPreview(data);
    } catch (err) {
      if (err instanceof ApiError) {
        setPreviewError(err.message);
      } else {
        setPreviewError('Failed to load deletion preview');
      }
    } finally {
      setIsLoadingPreview(false);
    }
  };

  const handleOpenChange = (newOpen: boolean) => {
    if (!newOpen) {
      // Reset state when closing
      setStep('preview');
      setConfirmValue('');
      setFeedback('');
      setDeleteError('');
    }
    onOpenChange(newOpen);
  };

  const handleContinue = () => {
    setStep('confirm');
  };

  const handleDelete = async () => {
    if (isDeleting) return;

    setIsDeleting(true);
    setDeleteError('');

    try {
      // Log feedback if provided (in production, send to analytics/backend)
      if (feedback.trim()) {
        console.log('Account deletion feedback:', feedback);
      }

      if (isPasswordUser) {
        await deleteAccount({ password: confirmValue });
      } else {
        await deleteAccount({ email: confirmValue });
      }

      // Clear tokens and redirect to login
      clearAccessToken();
      window.location.href = '/login?deleted=true';
    } catch (err) {
      if (err instanceof ApiError) {
        setDeleteError(err.message);
      } else {
        setDeleteError('Failed to delete account');
      }
      setIsDeleting(false);
    }
  };

  const renderPreviewStep = () => (
    <>
      <DialogHeader>
        <DialogTitle className="flex items-center gap-2 text-destructive">
          <AlertTriangle className="w-5 h-5" />
          Delete Account
        </DialogTitle>
        <DialogDescription>
          This action cannot be undone. Please review what will happen when you delete your account.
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
            {!preview.canDelete && preview.organizationsRequiringNewAdmin.length > 0 && (
              <Alert variant="destructive">
                <AlertTriangle className="h-4 w-4" />
                <AlertDescription>
                  <p className="font-medium mb-1">You cannot delete your account yet</p>
                  <p className="text-sm">
                    You are the last administrator of the following organization
                    {preview.organizationsRequiringNewAdmin.length !== 1 ? 's' : ''}.
                    Please promote another member to admin before deleting your account:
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
                  The following organizations will be deleted because you are the last member:
                </p>
                <ul className="text-sm list-disc list-inside text-muted-foreground bg-destructive/10 rounded-md p-3">
                  {preview.organizationsToDelete.map((org) => (
                    <li key={org.id}>{org.name}</li>
                  ))}
                </ul>
              </div>
            )}

            {preview.canDelete && (
              <div className="rounded-md border bg-muted/50 p-4 space-y-2">
                <p className="text-sm font-semibold">When you delete your account:</p>
                <ul className="text-sm list-disc list-inside space-y-1">
                  <li>
                    Your <span className="font-semibold">profile and all personal data</span> will be removed
                  </li>
                  <li>
                    You will be removed from{' '}
                    <span className="font-semibold">
                      {preview.groupMemberships} group{preview.groupMemberships !== 1 ? 's' : ''}
                    </span>
                  </li>
                  {preview.organizationsToDelete.length > 0 && (
                    <li>
                      <span className="font-semibold">
                        {preview.organizationsToDelete.length} organization
                        {preview.organizationsToDelete.length !== 1 ? 's' : ''}
                      </span>{' '}
                      will be deleted
                    </li>
                  )}
                  <li>All your sessions will be invalidated</li>
                </ul>
              </div>
            )}
          </>
        ) : null}
      </div>

      <DialogFooter>
        <Button variant="outline" onClick={() => { handleOpenChange(false); }}>
          Cancel
        </Button>
        <Button
          variant="destructive"
          onClick={handleContinue}
          disabled={isLoadingPreview || !!previewError || !preview?.canDelete}
        >
          Continue
        </Button>
      </DialogFooter>
    </>
  );

  const renderConfirmStep = () => (
    <>
      <DialogHeader>
        <DialogTitle className="flex items-center gap-2 text-destructive">
          <AlertTriangle className="w-5 h-5" />
          Confirm Account Deletion
        </DialogTitle>
        <DialogDescription>
          {isPasswordUser
            ? 'Enter your password to confirm account deletion.'
            : 'Enter your email address to confirm account deletion.'}
        </DialogDescription>
      </DialogHeader>

      <div className="py-4 space-y-4">
        {deleteError && (
          <Alert variant="destructive">
            <AlertDescription>{deleteError}</AlertDescription>
          </Alert>
        )}

        <div className="space-y-2">
          <Label htmlFor="feedback">
            Why are you deleting your account? <span className="text-muted-foreground font-normal">(optional)</span>
          </Label>
          <Textarea
            id="feedback"
            value={feedback}
            onChange={(e: React.ChangeEvent<HTMLTextAreaElement>) => { setFeedback(e.target.value); }}
            placeholder="Help us improve by sharing your reason..."
            rows={3}
          />
        </div>

        <div className="space-y-2">
          <Label htmlFor="confirm-input">
            {isPasswordUser ? 'Password' : 'Email Address'}
          </Label>
          <Input
            id="confirm-input"
            type={isPasswordUser ? 'password' : 'email'}
            value={confirmValue}
            onChange={(e) => { setConfirmValue(e.target.value); }}
            placeholder={isPasswordUser ? 'Enter your password' : user.email}
            autoComplete={isPasswordUser ? 'current-password' : 'email'}
          />
          {!isPasswordUser && (
            <p className="text-xs text-muted-foreground">
              Enter <span className="font-medium">{user.email}</span> to confirm
            </p>
          )}
        </div>
      </div>

      <DialogFooter>
        <Button variant="outline" onClick={() => { setStep('preview'); }} disabled={isDeleting}>
          Back
        </Button>
        <Button
          variant="destructive"
          onClick={handleDelete}
          disabled={!confirmValue || isDeleting}
        >
          {isDeleting ? (
            <>
              <Loader2 className="w-4 h-4 animate-spin" />
              Deleting...
            </>
          ) : (
            'Delete My Account'
          )}
        </Button>
      </DialogFooter>
    </>
  );

  return (
    <Dialog open={open} onOpenChange={handleOpenChange}>
      <DialogContent>
        {step === 'preview' ? renderPreviewStep() : renderConfirmStep()}
      </DialogContent>
    </Dialog>
  );
}
