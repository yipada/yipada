import { useEffect, useState, useRef } from 'react';
import { useNavigate, useSearchParams } from 'react-router-dom';
import { useAuth } from '@/lib/auth-context';
import { tryRefresh, setAccessToken } from '@/api/client';
import { Card, CardContent, CardDescription, CardHeader, CardTitle } from '@/components/ui/card';
import { Alert, AlertDescription } from '@/components/ui/alert';
import { Logo } from '@/components/shared/Logo';
import { Loader2 } from 'lucide-react';

// Default session duration if not provided (15 minutes)
const DEFAULT_EXPIRES_IN = 900;

export function OAuthCallbackPage() {
  const navigate = useNavigate();
  const [searchParams] = useSearchParams();
  const { refreshUser } = useAuth();
  const [error, setError] = useState<string | null>(null);
  // Prevent double execution due to refreshUser reference changing
  const hasProcessed = useRef(false);

  useEffect(() => {
    // Only process the callback once
    if (hasProcessed.current) return;

    const handleCallback = async () => {
      const token = searchParams.get('token');
      const errorParam = searchParams.get('error');

      if (errorParam) {
        setError(errorParam);
        return;
      }

      // Mark as processed before async operations
      hasProcessed.current = true;

      // Helper to redirect after successful auth
      const redirectAfterAuth = () => {
        void navigate('/', { replace: true });
      };

      try {
        if (token) {
          // Backward compatibility: old backend flow included access token in query.
          // Use a default expiry; background refresh keeps proper timing.
          setAccessToken(token, DEFAULT_EXPIRES_IN);
        } else {
          // Current backend flow sets refresh cookie only; exchange it for access token.
          const refreshed = await tryRefresh();
          if (!refreshed) {
            setError('Failed to complete authentication');
            return;
          }
        }

        // Refresh user info to complete login
        await refreshUser();
        redirectAfterAuth();
      } catch {
        // If direct token fails, try using refresh cookie
        const refreshed = await tryRefresh();
        if (refreshed) {
          await refreshUser();
          redirectAfterAuth();
        } else {
          setError('Failed to complete authentication');
        }
      }
    };

    void handleCallback();
  }, [searchParams, refreshUser, navigate]);

  if (error) {
    return (
      <div className="min-h-screen bg-background flex items-center justify-center p-4">
        <Card className="w-full max-w-md">
          <CardHeader className="text-center pb-2">
            <div className="flex justify-center mb-6">
              <Logo size="lg" />
            </div>
            <CardTitle className="text-xl">Authentication Failed</CardTitle>
            <CardDescription>We couldn't complete your sign in</CardDescription>
          </CardHeader>
          <CardContent>
            <Alert variant="destructive">
              <AlertDescription>{error}</AlertDescription>
            </Alert>
            <div className="mt-4 text-center space-x-4">
              <a href="/login" className="text-primary hover:underline">
                Return to login
              </a>
            </div>
          </CardContent>
        </Card>
      </div>
    );
  }

  return (
    <div className="min-h-screen bg-background flex items-center justify-center p-4">
      <Card className="w-full max-w-md">
        <CardHeader className="text-center pb-2">
          <div className="flex justify-center mb-6">
            <Logo size="lg" />
          </div>
          <CardTitle className="text-xl">Completing sign in...</CardTitle>
          <CardDescription>Please wait while we authenticate you</CardDescription>
        </CardHeader>
        <CardContent className="flex justify-center py-8">
          <Loader2 className="h-8 w-8 animate-spin text-primary" />
        </CardContent>
      </Card>
    </div>
  );
}
