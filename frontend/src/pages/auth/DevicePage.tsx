import { useState, useEffect, useCallback } from 'react';
import { useSearchParams, useNavigate } from 'react-router-dom';
import { useAuth } from '@/lib/auth-context';
import { Button } from '@/components/ui/button';
import { Input } from '@/components/ui/input';
import { Label } from '@/components/ui/label';
import { Card, CardContent, CardDescription, CardFooter, CardHeader, CardTitle } from '@/components/ui/card';
import { Alert, AlertDescription } from '@/components/ui/alert';
import { Logo } from '@/components/shared/Logo';
import { ApiError } from '@/api/client';
import { verifyDeviceCode, authorizeDevice } from '@/api/auth';
import { CheckCircle2, Terminal } from 'lucide-react';

type PageState = 'enter-code' | 'verify' | 'authorize' | 'success' | 'login-required';

export function DevicePage() {
  const navigate = useNavigate();
  const [searchParams] = useSearchParams();
  const { user, isLoading: authLoading } = useAuth();

  const [pageState, setPageState] = useState<PageState>('enter-code');
  const [userCode, setUserCode] = useState('');
  const [error, setError] = useState('');
  const [isLoading, setIsLoading] = useState(false);

  // Format code as user types (XXXX-XXXX)
  const formatCode = (value: string): string => {
    const cleaned = value.toUpperCase().replace(/[^A-Z0-9]/g, '');
    if (cleaned.length <= 4) {
      return cleaned;
    }
    return `${cleaned.slice(0, 4)}-${cleaned.slice(4, 8)}`;
  };

  const handleCodeChange = (e: React.ChangeEvent<HTMLInputElement>) => {
    const formatted = formatCode(e.target.value);
    setUserCode(formatted);
    setError('');
  };

  const handleVerify = useCallback(async () => {
    if (userCode.length < 9) {
      setError('Please enter the complete code');
      return;
    }

    setIsLoading(true);
    setError('');

    try {
      const result = await verifyDeviceCode(userCode);
      if (result.success) {
        if (user) {
          setPageState('authorize');
        } else {
          setPageState('login-required');
        }
      } else {
        setError('Invalid or expired code');
        setPageState('enter-code');
      }
    } catch (err) {
      if (err instanceof ApiError) {
        setError(err.message);
      } else {
        setError('Failed to verify code');
      }
      setPageState('enter-code');
    } finally {
      setIsLoading(false);
    }
  }, [userCode, user]);

  // Check for code in URL params on mount
  useEffect(() => {
    const codeFromUrl = searchParams.get('code');
    if (codeFromUrl) {
      setUserCode(formatCode(codeFromUrl));
      // Don't auto-verify until auth state is known
    }
  }, [searchParams]);

  // When auth state is known and we have a code, verify it
  useEffect(() => {
    if (!authLoading && userCode.length >= 9) {
      void handleVerify();
    }
  }, [authLoading, userCode, handleVerify]);

  const handleAuthorize = async () => {
    setIsLoading(true);
    setError('');

    try {
      await authorizeDevice({ userCode });
      setPageState('success');
    } catch (err) {
      if (err instanceof ApiError) {
        setError(err.message);
      } else {
        setError('Failed to authorize device');
      }
    } finally {
      setIsLoading(false);
    }
  };

  const handleLoginRedirect = () => {
    // Store the code in session storage to restore after login
    sessionStorage.setItem('device_code', userCode);
    void navigate('/login');
  };

  // Restore code after login redirect
  useEffect(() => {
    const storedCode = sessionStorage.getItem('device_code');
    if (storedCode && user && !userCode) {
      setUserCode(storedCode);
      sessionStorage.removeItem('device_code');
    }
  }, [user, userCode]);

  if (authLoading) {
    return (
      <div className="min-h-screen bg-background flex items-center justify-center p-4">
        <Card className="w-full max-w-md">
          <CardContent className="pt-6">
            <div className="flex justify-center">
              <div className="animate-spin rounded-full h-8 w-8 border-b-2 border-primary"></div>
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
          {pageState === 'success' ? (
            <>
              <div className="flex justify-center mb-4">
                <CheckCircle2 className="h-10 w-10 text-success" />
              </div>
              <CardTitle className="text-xl">Device Authorized</CardTitle>
              <CardDescription>
                You can return to your CLI - it should automatically continue.
              </CardDescription>
            </>
          ) : (
            <>
              <div className="flex justify-center mb-4">
                <Terminal className="h-12 w-12 text-muted-foreground" />
              </div>
              <CardTitle className="text-xl">Authorize CLI</CardTitle>
              <CardDescription>
                Enter the code displayed in your terminal to connect the Yipada CLI.
              </CardDescription>
            </>
          )}
        </CardHeader>

        {pageState !== 'success' && (
          <CardContent className="space-y-4">
            {error && (
              <Alert variant="destructive">
                <AlertDescription>{error}</AlertDescription>
              </Alert>
            )}

            {(pageState === 'enter-code' || pageState === 'verify') && (
              <div className="space-y-2">
                <Label htmlFor="code">Device Code</Label>
                <Input
                  id="code"
                  type="text"
                  placeholder="XXXX-XXXX"
                  value={userCode}
                  onChange={handleCodeChange}
                  maxLength={9}
                  className="text-center text-2xl font-mono tracking-widest"
                  autoComplete="off"
                  autoFocus
                />
                <p className="text-xs text-muted-foreground text-center">
                  The code is shown in your terminal after running <code>yipada auth login</code>
                </p>
              </div>
            )}

            {pageState === 'authorize' && (
              <div className="text-center space-y-4">
                <div className="bg-muted rounded-lg p-4">
                  <p className="text-sm text-muted-foreground mb-1">Authorizing code</p>
                  <p className="text-2xl font-mono tracking-widest">{userCode}</p>
                </div>
                <p className="text-sm text-muted-foreground">
                  Logged in as <span className="font-medium text-foreground">{user?.email}</span>
                </p>
              </div>
            )}

            {pageState === 'login-required' && (
              <div className="text-center space-y-4">
                <div className="bg-muted rounded-lg p-4">
                  <p className="text-sm text-muted-foreground mb-1">Code verified</p>
                  <p className="text-2xl font-mono tracking-widest">{userCode}</p>
                </div>
                <p className="text-sm text-muted-foreground">
                  Please log in to authorize this device.
                </p>
              </div>
            )}
          </CardContent>
        )}

        {pageState !== 'success' && (
          <CardFooter className="flex flex-col gap-4">
            {pageState === 'enter-code' && (
              <Button
                onClick={() => void handleVerify()}
                className="w-full bg-primary hover:bg-primary-dark"
                disabled={isLoading || userCode.length < 9}
              >
                {isLoading ? 'Verifying...' : 'Continue'}
              </Button>
            )}

            {pageState === 'authorize' && (
              <Button
                onClick={() => void handleAuthorize()}
                className="w-full bg-primary hover:bg-primary-dark"
                disabled={isLoading}
              >
                {isLoading ? 'Authorizing...' : 'Authorize Device'}
              </Button>
            )}

            {pageState === 'login-required' && (
              <Button
                onClick={handleLoginRedirect}
                className="w-full bg-primary hover:bg-primary-dark"
              >
                Log In to Continue
              </Button>
            )}
          </CardFooter>
        )}

        {pageState === 'success' && (
          <CardFooter className="flex flex-col gap-4">
            <p className="text-sm text-muted-foreground text-center">
              You can close this window.
            </p>
          </CardFooter>
        )}
      </Card>
    </div>
  );
}
