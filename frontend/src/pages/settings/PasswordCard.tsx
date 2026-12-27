import { useState } from 'react';
import { Button } from '@/components/ui/button';
import { Card, CardContent, CardDescription, CardHeader, CardTitle } from '@/components/ui/card';
import { Alert, AlertDescription } from '@/components/ui/alert';
import { Input } from '@/components/ui/input';
import { Label } from '@/components/ui/label';
import { useToast } from '@/hooks/use-toast';
import { useAuth } from '@/lib/auth-context';
import { changePassword } from '@/api/auth';
import { ApiError } from '@/api/client';

export function PasswordCard() {
  const { user, refreshUser, authMode } = useAuth();
  const { toast } = useToast();

  const [currentPassword, setCurrentPassword] = useState('');
  const [newPassword, setNewPassword] = useState('');
  const [confirmPassword, setConfirmPassword] = useState('');
  const [isSubmitting, setIsSubmitting] = useState(false);
  const [error, setError] = useState<string | null>(null);

  // Passwords are managed by the identity provider when the instance uses OIDC
  if (!user || authMode === 'oidc') return null;

  const isChangeMode = user.authMethod === 'password';

  const handleSubmit = async (e: React.SyntheticEvent<HTMLFormElement>) => {
    e.preventDefault();
    setError(null);

    if (newPassword !== confirmPassword) {
      setError('New password and confirmation do not match.');
      return;
    }

    setIsSubmitting(true);
    try {
      await changePassword({
        currentPassword: isChangeMode ? currentPassword : undefined,
        newPassword,
      });
      toast({
        title: isChangeMode ? 'Password changed' : 'Password set',
        description: isChangeMode
          ? 'Your password has been updated. Your other devices have been signed out.'
          : 'You can now sign in with your email and password.',
        variant: 'success',
      });
      setCurrentPassword('');
      setNewPassword('');
      setConfirmPassword('');
      await refreshUser();
    } catch (err) {
      setError(
        err instanceof ApiError ? err.message : 'Could not update your password. Please try again.',
      );
    } finally {
      setIsSubmitting(false);
    }
  };

  return (
    <Card>
      <CardHeader>
        <CardTitle>Password</CardTitle>
        <CardDescription>
          {isChangeMode
            ? 'Update the password you use to sign in.'
            : 'Add a password so you can sign in without a connected account.'}
        </CardDescription>
      </CardHeader>
      <CardContent>
        <form onSubmit={handleSubmit} className="space-y-4">
          {error && (
            <Alert variant="destructive">
              <AlertDescription>{error}</AlertDescription>
            </Alert>
          )}

          {isChangeMode && (
            <div className="space-y-2">
              <Label htmlFor="currentPassword">Current password</Label>
              <Input
                id="currentPassword"
                type="password"
                value={currentPassword}
                onChange={(e) => { setCurrentPassword(e.target.value); }}
                required
              />
            </div>
          )}

          <div className="space-y-2">
            <Label htmlFor="newPassword">New password</Label>
            <Input
              id="newPassword"
              type="password"
              value={newPassword}
              onChange={(e) => { setNewPassword(e.target.value); }}
              minLength={8}
              required
            />
            <p className="text-xs text-muted-foreground">
              Must be at least 8 characters with uppercase, lowercase, and a number
            </p>
          </div>

          <div className="space-y-2">
            <Label htmlFor="confirmPassword">Confirm new password</Label>
            <Input
              id="confirmPassword"
              type="password"
              value={confirmPassword}
              onChange={(e) => { setConfirmPassword(e.target.value); }}
              minLength={8}
              required
            />
          </div>

          <Button type="submit" className="bg-primary hover:bg-primary-dark" disabled={isSubmitting}>
            {isSubmitting ? 'Saving...' : isChangeMode ? 'Change password' : 'Set password'}
          </Button>
        </form>
      </CardContent>
    </Card>
  );
}
