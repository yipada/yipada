import { useState } from 'react';
import { useAuth } from '@/lib/auth-context';
import { Button } from '@/components/ui/button';
import { Card, CardContent, CardDescription, CardFooter, CardHeader, CardTitle } from '@/components/ui/card';
import { Alert, AlertDescription } from '@/components/ui/alert';
import { Logo } from '@/components/shared/Logo';
import { requestEmailConfirmation } from '@/api/auth';
import { ApiError } from '@/api/client';
import { Mail, RefreshCw } from 'lucide-react';

export function VerifyEmailPage() {
  const { user, logout, refreshUser, emailEnabled } = useAuth();
  const [isResending, setIsResending] = useState(false);
  const [isChecking, setIsChecking] = useState(false);
  const [message, setMessage] = useState<{ type: 'success' | 'error'; text: string } | null>(null);

  const handleResend = async () => {
    setIsResending(true);
    setMessage(null);

    try {
      await requestEmailConfirmation();
      setMessage({ type: 'success', text: emailEnabled ? 'Verification email sent! Check your inbox.' : 'A verification link was written to the server log.' });
    } catch (err) {
      if (err instanceof ApiError) {
        setMessage({ type: 'error', text: err.message });
      } else {
        setMessage({ type: 'error', text: 'Failed to send verification email' });
      }
    } finally {
      setIsResending(false);
    }
  };

  const handleCheckStatus = async () => {
    setIsChecking(true);
    setMessage(null);

    try {
      await refreshUser();
      // If email is now verified, the ProtectedRoute will redirect us
    } catch {
      setMessage({ type: 'error', text: 'Failed to check verification status' });
    } finally {
      setIsChecking(false);
    }
  };

  const handleLogout = async () => {
    await logout();
  };

  return (
    <div className="min-h-screen bg-background flex items-center justify-center p-4">
      <Card className="w-full max-w-md">
        <CardHeader className="text-center pb-2">
          <div className="flex justify-center mb-6">
            <Logo size="lg" />
          </div>
          <div className="mx-auto w-12 h-12 rounded-md border border-border flex items-center justify-center mb-4">
            <Mail className="w-6 h-6 text-primary" />
          </div>
          <CardTitle className="text-xl">Verify your email</CardTitle>
          <CardDescription>
            Confirm that <span className="font-medium text-foreground">{user?.email}</span> is your address to continue
          </CardDescription>
        </CardHeader>
        <CardContent className="space-y-4">
          {message && (
            <Alert variant={message.type === 'error' ? 'destructive' : 'default'}>
              <AlertDescription>{message.text}</AlertDescription>
            </Alert>
          )}
          <p className="text-sm text-muted-foreground text-center">
            {emailEnabled
              ? "Send yourself a verification email and click the link in it. If you don't see the email, check your spam folder."
              : 'This server does not send emails. The verification link is written to the server log, so ask your administrator for it.'}
          </p>
        </CardContent>
        <CardFooter className="flex flex-col gap-3">
          <Button
            onClick={() => { void handleCheckStatus(); }}
            className="w-full"
            disabled={isChecking}
          >
            {isChecking ? (
              <>
                <RefreshCw className="h-4 w-4 animate-spin" />
                Checking...
              </>
            ) : (
              "I've verified my email"
            )}
          </Button>
          <Button
            variant="outline"
            onClick={() => { void handleResend(); }}
            className="w-full"
            disabled={isResending}
          >
            {emailEnabled
              ? (isResending ? 'Sending...' : 'Send verification email')
              : (isResending ? 'Creating...' : 'Create verification link')}
          </Button>
          <Button
            variant="ghost"
            onClick={() => { void handleLogout(); }}
            className="w-full text-muted-foreground"
          >
            Sign out
          </Button>
        </CardFooter>
      </Card>
    </div>
  );
}
