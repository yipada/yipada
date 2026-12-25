import { useState, useEffect, useRef } from 'react';
import { useParams, useNavigate } from 'react-router-dom';
import { useQuery } from '@tanstack/react-query';
import { Button } from '@/components/ui/button';
import { Card, CardContent, CardDescription, CardHeader, CardTitle } from '@/components/ui/card';
import { Skeleton } from '@/components/ui/skeleton';
import { Logo } from '@/components/shared/Logo';
import { getEmailConfirmationInfo, confirmEmail } from '@/api/auth';
import { useAuth } from '@/lib/auth-context';
import { ApiError } from '@/api/client';
import { XCircle, CheckCircle, Mail, Loader2 } from 'lucide-react';

export function EmailConfirmPage() {
  const { token } = useParams<{ token: string }>();
  const navigate = useNavigate();
  const { refreshUser } = useAuth();
  const hasConfirmed = useRef(false);

  const [isConfirming, setIsConfirming] = useState(false);
  const [success, setSuccess] = useState(false);
  const [confirmError, setConfirmError] = useState('');

  // Fetch token info
  const { data: tokenInfo, isLoading, error: tokenError } = useQuery({
    queryKey: ['emailConfirmationInfo', token],
    queryFn: () => getEmailConfirmationInfo(token ?? ''),
    enabled: !!token,
    retry: false,
  });

  // Determine load error
  let loadError = '';
  if (!token) {
    loadError = 'Invalid confirmation link';
  } else if (tokenError instanceof ApiError) {
    loadError = tokenError.message;
  } else if (tokenError) {
    loadError = 'Failed to load confirmation link';
  } else if (tokenInfo?.expired) {
    loadError = 'This confirmation link has expired';
  }

  // Auto-confirm when token info loads
  useEffect(() => {
    const handleConfirm = async () => {
      if (!token) return;

      setIsConfirming(true);
      try {
        const response = await confirmEmail(token);
        if (response.success) {
          // Refresh auth state so ProtectedRoute sees emailVerified=true
          try { await refreshUser(); } catch { /* best-effort */ }
          setSuccess(true);
        } else {
          setConfirmError(response.message || 'Failed to confirm email');
        }
      } catch (err) {
        if (err instanceof ApiError) {
          setConfirmError(err.message);
        } else {
          setConfirmError('Failed to confirm email');
        }
      } finally {
        setIsConfirming(false);
      }
    };

    // Check if already confirmed
    if (tokenInfo?.confirmed) {
      void refreshUser().then(() => setSuccess(true), () => setSuccess(true));
      return;
    }

    // Auto-confirm if token is valid and not expired
    if (tokenInfo && !tokenInfo.expired && !hasConfirmed.current) {
      hasConfirmed.current = true;
      void handleConfirm();
    }
  }, [token, tokenInfo, refreshUser]);

  if (isLoading || isConfirming) {
    return (
      <div className="min-h-screen bg-background flex flex-col items-center pt-16 px-4">
        <div className="mb-8">
          <Logo size="lg" />
        </div>
        <Card className="w-full max-w-md text-center">
          <CardHeader>
            <div className="mx-auto w-12 h-12 rounded-md border border-border flex items-center justify-center mb-4">
              <Loader2 className="w-5 h-5 text-primary animate-spin" />
            </div>
            <CardTitle>{isConfirming ? 'Confirming your email...' : 'Loading...'}</CardTitle>
            <CardDescription>Please wait a moment</CardDescription>
          </CardHeader>
          <CardContent className="space-y-4">
            <Skeleton className="h-10 w-full" />
          </CardContent>
        </Card>
      </div>
    );
  }

  if (loadError || confirmError) {
    const error = loadError || confirmError;
    return (
      <div className="min-h-screen bg-background flex flex-col items-center pt-16 px-4">
        <div className="mb-8">
          <Logo size="lg" />
        </div>
        <Card className="w-full max-w-md text-center">
          <CardHeader>
            <div className="mx-auto w-12 h-12 rounded-md border border-border flex items-center justify-center mb-4">
              <XCircle className="w-5 h-5 text-destructive" />
            </div>
            <CardTitle>Confirmation Failed</CardTitle>
            <CardDescription>{error}</CardDescription>
          </CardHeader>
          <CardContent>
            <p className="text-sm text-muted-foreground mb-4">
              Please try signing in and requesting a new verification email.
            </p>
            <Button onClick={() => { void navigate('/login'); }} className="bg-primary hover:bg-primary-dark">
              Go to Login
            </Button>
          </CardContent>
        </Card>
      </div>
    );
  }

  if (success) {
    return (
      <div className="min-h-screen bg-background flex flex-col items-center pt-16 px-4">
        <div className="mb-8">
          <Logo size="lg" />
        </div>
        <Card className="w-full max-w-md text-center">
          <CardHeader>
            <div className="mx-auto w-12 h-12 rounded-md border border-border flex items-center justify-center mb-4">
              <CheckCircle className="w-5 h-5 text-success" />
            </div>
            <CardTitle>Email Confirmed</CardTitle>
            <CardDescription>
              {tokenInfo?.email ? (
                <>Your email <span className="font-medium text-foreground">{tokenInfo.email}</span> has been verified.</>
              ) : (
                'Your email has been verified.'
              )}
            </CardDescription>
          </CardHeader>
          <CardContent>
            <p className="text-sm text-muted-foreground mb-4">
              You can now access all features of Yipada.
            </p>
            <Button onClick={() => { void navigate('/'); }} className="bg-primary hover:bg-primary-dark">
              Continue to App
            </Button>
          </CardContent>
        </Card>
      </div>
    );
  }

  // Fallback - show a loading state while auto-confirming
  return (
    <div className="min-h-screen bg-background flex flex-col items-center pt-16 px-4">
      <div className="mb-8">
        <Logo size="lg" />
      </div>
      <Card className="w-full max-w-md text-center">
        <CardHeader>
          <div className="mx-auto w-12 h-12 rounded-md border border-border flex items-center justify-center mb-4">
            <Mail className="w-5 h-5 text-primary" />
          </div>
          <CardTitle>Confirming Email</CardTitle>
          <CardDescription>Please wait while we verify your email...</CardDescription>
        </CardHeader>
      </Card>
    </div>
  );
}
