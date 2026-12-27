import { useState, useEffect, useMemo } from 'react';
import { Link, useParams, useNavigate } from 'react-router-dom';
import { useQuery } from '@tanstack/react-query';
import { Button } from '@/components/ui/button';
import { Input } from '@/components/ui/input';
import { Label } from '@/components/ui/label';
import { Card, CardContent, CardDescription, CardFooter, CardHeader, CardTitle } from '@/components/ui/card';
import { Alert, AlertDescription } from '@/components/ui/alert';
import { Skeleton } from '@/components/ui/skeleton';
import { Logo } from '@/components/shared/Logo';
import { useAuth } from '@/lib/auth-context';
import { getInvitationByToken, acceptInvitation, acceptInvitationAuthenticated, login } from '@/api/auth';
import { ApiError } from '@/api/client';
import type { InvitationDetails } from '@/api/types';
import { Users, Clock, XCircle, CheckCircle } from 'lucide-react';

// Key for storing pending invitation token in sessionStorage

type AuthMode = 'create' | 'signin';

function InvitationDetailsCard({ invitation }: { invitation: InvitationDetails }) {
  return (
    <div className="bg-muted/50 rounded-lg p-4">
      <div className="flex items-center gap-3">
        <Users className="w-5 h-5 text-muted-foreground" />
        <div>
          <p className="text-sm font-medium">{invitation.organizationName}</p>
          <p className="text-xs text-muted-foreground">Organization</p>
        </div>
      </div>
    </div>
  );
}

export function InviteAcceptPage() {
  const { token } = useParams<{ token: string }>();
  const navigate = useNavigate();
  const { user, refreshUser, logout, authMode: instanceAuthMode } = useAuth();

  // Set when the invitee switches between the two forms
  const [chosenAuthMode, setAuthMode] = useState<AuthMode | null>(null);

  // Sign in form state
  const [signInEmail, setSignInEmail] = useState('');
  const [signInPassword, setSignInPassword] = useState('');

  // Create account form state
  const [firstName, setFirstName] = useState('');
  const [lastName, setLastName] = useState('');
  const [password, setPassword] = useState('');

  // Common state
  const [error, setError] = useState('');
  const [isSubmitting, setIsSubmitting] = useState(false);
  const [success, setSuccess] = useState(false);

  // Fetch invitation data
  const { data: invitation, isLoading, error: invitationError } = useQuery({
    queryKey: ['invitation', token],
    queryFn: () => getInvitationByToken(token ?? ''),
    enabled: !!token,
  });

  const authMode = chosenAuthMode ?? (invitation?.accountExists ? 'signin' : 'create');

  const loadError = !token
    ? 'Invalid invitation link'
    : invitationError instanceof ApiError
      ? invitationError.message
      : invitationError
        ? 'Failed to load invitation'
        : '';

  const isExpired = useMemo(
    () => invitation ? new Date(invitation.expiresAt) < new Date() : false,
    [invitation],
  );

  // Pre-fill sign-in email when invitation loads
  useEffect(() => {
    if (invitation && !signInEmail) {
      setSignInEmail(invitation.email);
    }
  }, [invitation, signInEmail]);

  // Single sign-on: the backend applies pending invitations by verified email at login
  const handleSsoRedirect = () => {
    window.location.href = `${(import.meta.env.VITE_API_URL as string | undefined) ?? ''}/api/v1/auth/oidc/login`;
  };

  // Handle authenticated user accepting invitation
  const handleAuthenticatedAccept = async () => {
    if (!token) return;

    setError('');
    setIsSubmitting(true);

    try {
      await acceptInvitationAuthenticated(token);
      setSuccess(true);
    } catch (err) {
      if (err instanceof ApiError) {
        setError(err.message);
      } else {
        setError('An unexpected error occurred');
      }
    } finally {
      setIsSubmitting(false);
    }
  };

  // Handle signing out to use a different account
  const handleSignOut = async () => {
    setError('');
    setIsSubmitting(true);
    try {
      await logout();
    } finally {
      setIsSubmitting(false);
    }
  };

  // Handle sign in and accept
  const handleSignInAndAccept = async (e: React.SubmitEvent<HTMLFormElement>) => {
    e.preventDefault();
    if (!token) return;

    setError('');
    setIsSubmitting(true);

    try {
      // Sign in first
      await login({ email: signInEmail, password: signInPassword });
      await refreshUser();
      // Then accept invitation
      await acceptInvitationAuthenticated(token);
      setSuccess(true);
    } catch (err) {
      if (err instanceof ApiError) {
        setError(err.message);
      } else {
        setError('An unexpected error occurred');
      }
    } finally {
      setIsSubmitting(false);
    }
  };

  // Handle create account and accept
  const handleCreateAndAccept = async (e: React.SubmitEvent<HTMLFormElement>) => {
    e.preventDefault();
    if (!token || !invitation) return;

    setError('');
    setIsSubmitting(true);

    try {
      // Create account and accept invitation
      await acceptInvitation(token, { firstName, lastName, password });
      // Auto-login with the new credentials
      await login({ email: invitation.email, password });
      await refreshUser();
      setSuccess(true);
    } catch (err) {
      if (err instanceof ApiError) {
        setError(err.message);
      } else {
        setError('An unexpected error occurred');
      }
    } finally {
      setIsSubmitting(false);
    }
  };

  // Loading state
  if (isLoading) {
    return (
      <div className="min-h-screen bg-background flex items-center justify-center p-4">
        <Card className="w-full max-w-md">
          <CardHeader className="text-center pb-2">
            <div className="flex justify-center mb-6">
              <Logo size="lg" />
            </div>
            <Skeleton className="h-6 w-48 mx-auto mb-2" />
            <Skeleton className="h-4 w-64 mx-auto" />
          </CardHeader>
          <CardContent className="space-y-4">
            <Skeleton className="h-20 w-full" />
            <Skeleton className="h-10 w-full" />
            <Skeleton className="h-10 w-full" />
          </CardContent>
        </Card>
      </div>
    );
  }

  // Error loading invitation
  if (loadError || !invitation) {
    return (
      <div className="min-h-screen bg-background flex items-center justify-center p-4">
        <Card className="w-full max-w-md">
          <CardHeader className="text-center pb-2">
            <div className="flex justify-center mb-6">
              <Logo size="lg" />
            </div>
            <div className="flex justify-center mb-4">
              <XCircle className="w-10 h-10 text-destructive" />
            </div>
            <CardTitle className="text-xl">Invalid Invitation</CardTitle>
            <CardDescription>{loadError || 'This invitation link is invalid or has expired.'}</CardDescription>
          </CardHeader>
          <CardFooter className="flex justify-center">
            <Link to="/login">
              <Button variant="outline">Go to Login</Button>
            </Link>
          </CardFooter>
        </Card>
      </div>
    );
  }

  if (isExpired) {
    return (
      <div className="min-h-screen bg-background flex items-center justify-center p-4">
        <Card className="w-full max-w-md">
          <CardHeader className="text-center pb-2">
            <div className="flex justify-center mb-6">
              <Logo size="lg" />
            </div>
            <div className="flex justify-center mb-4">
              <Clock className="w-10 h-10 text-muted-foreground" />
            </div>
            <CardTitle className="text-xl">Invitation Expired</CardTitle>
            <CardDescription>
              This invitation to join {invitation.organizationName} has expired. Please contact the organization admin for a new invitation.
            </CardDescription>
          </CardHeader>
          <CardFooter className="flex justify-center">
            <Link to="/login">
              <Button variant="outline">Go to Login</Button>
            </Link>
          </CardFooter>
        </Card>
      </div>
    );
  }

  // Success state
  if (success) {
    return (
      <div className="min-h-screen bg-background flex items-center justify-center p-4">
        <Card className="w-full max-w-md">
          <CardHeader className="text-center pb-2">
            <div className="flex justify-center mb-6">
              <Logo size="lg" />
            </div>
            <div className="flex justify-center mb-4">
              <CheckCircle className="w-10 h-10 text-success" />
            </div>
            <CardTitle className="text-xl">Welcome to {invitation.organizationName}!</CardTitle>
            <CardDescription>
              You've successfully joined the organization.
            </CardDescription>
          </CardHeader>
          <CardFooter className="flex justify-center">
            <Button onClick={() => navigate('/')} className="bg-primary hover:bg-primary-dark">
              Go to Dashboard
            </Button>
          </CardFooter>
        </Card>
      </div>
    );
  }

  // Logged-in user flow
  if (user) {
    const emailMatches = user.email.toLowerCase() === invitation.email.toLowerCase();

    return (
      <div className="min-h-screen bg-background flex items-center justify-center p-4">
        <Card className="w-full max-w-md">
          <CardHeader className="text-center pb-2">
            <div className="flex justify-center mb-6">
              <Logo size="lg" />
            </div>
            <CardTitle className="text-xl">You're invited!</CardTitle>
            <CardDescription>
              Join {invitation.organizationName} on Yipada
            </CardDescription>
          </CardHeader>
          <CardContent className="space-y-4">
            <InvitationDetailsCard invitation={invitation} />

            {error && (
              <Alert variant="destructive">
                <AlertDescription>{error}</AlertDescription>
              </Alert>
            )}

            {emailMatches && instanceAuthMode === 'oidc' && (
              <Alert>
                <AlertDescription>
                  Invitations are applied when you sign in. If you can't see {invitation.organizationName}, your
                  identity provider may not have verified this email address.
                </AlertDescription>
              </Alert>
            )}

            {!emailMatches && (
              <Alert>
                <AlertDescription>
                  You're signed in as <strong>{user.email}</strong>, but this invitation was sent to{' '}
                  <strong>{invitation.email}</strong>. Please sign in with the correct account.
                </AlertDescription>
              </Alert>
            )}
          </CardContent>
          <CardFooter className="flex flex-col gap-4">
            {emailMatches && instanceAuthMode === 'oidc' ? (
              <Button className="w-full bg-primary hover:bg-primary-dark" onClick={() => navigate('/')}>
                Go to Dashboard
              </Button>
            ) : emailMatches ? (
              <Button
                className="w-full bg-primary hover:bg-primary-dark"
                onClick={() => { void handleAuthenticatedAccept(); }}
                disabled={isSubmitting}
              >
                {isSubmitting ? 'Accepting...' : 'Accept Invitation'}
              </Button>
            ) : (
              <Button
                variant="outline"
                className="w-full"
                onClick={() => { void handleSignOut(); }}
                disabled={isSubmitting}
              >
                {isSubmitting ? 'Signing out...' : 'Sign in with different account'}
              </Button>
            )}
          </CardFooter>
        </Card>
      </div>
    );
  }

  // Not logged in - show create account form (default) or sign in form
  if (instanceAuthMode === 'oidc') {
    return (
      <div className="min-h-screen bg-background flex items-center justify-center p-4">
        <Card className="w-full max-w-md">
          <CardHeader className="text-center pb-2">
            <div className="flex justify-center mb-6">
              <Logo size="lg" />
            </div>
            <CardTitle className="text-xl">You're invited!</CardTitle>
            <CardDescription>Join {invitation.organizationName} on Yipada</CardDescription>
          </CardHeader>
          <CardContent className="space-y-4">
            <InvitationDetailsCard invitation={invitation} />
            <p className="text-sm text-muted-foreground text-center">
              Sign in with SSO using <strong>{invitation.email}</strong>. The invitation is applied automatically
              when your identity provider confirms that email address.
            </p>
            <Button type="button" className="w-full bg-primary hover:bg-primary-dark" onClick={handleSsoRedirect}>
              Sign in with SSO to join
            </Button>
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
          <CardTitle className="text-xl">You're invited!</CardTitle>
          <CardDescription>
            Join {invitation.organizationName} on Yipada
          </CardDescription>
        </CardHeader>
        <CardContent className="space-y-4">
          <InvitationDetailsCard invitation={invitation} />

          {error && (
            <Alert variant="destructive">
              <AlertDescription>{error}</AlertDescription>
            </Alert>
          )}

          {/* Create Account Form (default) */}
          {authMode === 'create' && (
            <form onSubmit={handleCreateAndAccept} className="space-y-4">
              <div className="grid grid-cols-2 gap-4">
                <div className="space-y-2">
                  <Label htmlFor="firstName">First name</Label>
                  <Input
                    id="firstName"
                    placeholder="John"
                    value={firstName}
                    onChange={(e) => { setFirstName(e.target.value); }}
                    required
                  />
                </div>
                <div className="space-y-2">
                  <Label htmlFor="lastName">Last name</Label>
                  <Input
                    id="lastName"
                    placeholder="Doe"
                    value={lastName}
                    onChange={(e) => { setLastName(e.target.value); }}
                    required
                  />
                </div>
              </div>
              <div className="space-y-2">
                <Label htmlFor="email">Email</Label>
                <Input
                  id="email"
                  type="email"
                  value={invitation.email}
                  disabled
                  className="bg-muted"
                />
              </div>
              <div className="space-y-2">
                <Label htmlFor="password">Password</Label>
                <Input
                  id="password"
                  type="password"
                  value={password}
                  onChange={(e) => { setPassword(e.target.value); }}
                  required
                  minLength={8}
                />
                <p className="text-xs text-muted-foreground">
                  Must be at least 8 characters with uppercase, lowercase, and a number
                </p>
              </div>
              <Button type="submit" className="w-full bg-primary hover:bg-primary-dark" disabled={isSubmitting}>
                {isSubmitting ? 'Creating account...' : 'Create Account & Join'}
              </Button>
              <p className="text-center text-sm text-muted-foreground">
                Already have an account?{' '}
                <button
                  type="button"
                  onClick={() => { setAuthMode('signin'); }}
                  className="text-primary hover:underline font-medium"
                >
                  Sign in instead
                </button>
              </p>
            </form>
          )}

          {/* Sign In Form */}
          {authMode === 'signin' && (
            <form onSubmit={handleSignInAndAccept} className="space-y-4">
              <div className="space-y-2">
                <Label htmlFor="signInEmail">Email</Label>
                <Input
                  id="signInEmail"
                  type="email"
                  value={signInEmail}
                  onChange={(e) => { setSignInEmail(e.target.value); }}
                  required
                />
              </div>
              <div className="space-y-2">
                <Label htmlFor="signInPassword">Password</Label>
                <Input
                  id="signInPassword"
                  type="password"
                  value={signInPassword}
                  onChange={(e) => { setSignInPassword(e.target.value); }}
                  required
                />
              </div>
              <Button type="submit" className="w-full bg-primary hover:bg-primary-dark" disabled={isSubmitting}>
                {isSubmitting ? 'Signing in...' : 'Sign In & Join'}
              </Button>
              {invitation.accountExists ? (
                <p className="text-center text-sm text-muted-foreground">
                  <Link to="/forgot-password" className="text-primary hover:underline font-medium">
                    Forgot password?
                  </Link>
                </p>
              ) : (
                <p className="text-center text-sm text-muted-foreground">
                  Don't have an account?{' '}
                  <button
                    type="button"
                    onClick={() => { setAuthMode('create'); }}
                    className="text-primary hover:underline font-medium"
                  >
                    Create one
                  </button>
                </p>
              )}
            </form>
          )}
        </CardContent>
      </Card>
    </div>
  );
}
