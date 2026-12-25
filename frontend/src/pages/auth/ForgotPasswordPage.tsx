import { useState } from 'react';
import { Link } from 'react-router-dom';
import { Button } from '@/components/ui/button';
import { Input } from '@/components/ui/input';
import { Label } from '@/components/ui/label';
import { Card, CardContent, CardDescription, CardHeader, CardTitle } from '@/components/ui/card';
import { Alert, AlertDescription } from '@/components/ui/alert';
import { Logo } from '@/components/shared/Logo';
import { useAuth } from '@/lib/auth-context';
import { requestPasswordReset } from '@/api/auth';
import { ApiError } from '@/api/client';
import { Mail, CheckCircle } from 'lucide-react';

export function ForgotPasswordPage() {
  const { emailEnabled } = useAuth();
  const [email, setEmail] = useState('');
  const [error, setError] = useState('');
  const [isSubmitting, setIsSubmitting] = useState(false);
  const [submitted, setSubmitted] = useState(false);

  const handleSubmit = async (e: React.SubmitEvent<HTMLFormElement>) => {
    e.preventDefault();
    setError('');
    setIsSubmitting(true);

    try {
      await requestPasswordReset(email);
      setSubmitted(true);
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

  if (submitted) {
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
            <CardTitle>{emailEnabled ? 'Check your email' : 'Check the server log'}</CardTitle>
            <CardDescription>
              {emailEnabled
                ? `If an account exists for ${email}, you will receive a password reset link shortly.`
                : `If an account exists for ${email}, the admin server has written a password reset link to its log.`}
            </CardDescription>
          </CardHeader>
          <CardContent className="space-y-4">
            {emailEnabled && (
              <p className="text-sm text-muted-foreground">
                If you don't see the email, check your spam folder.
              </p>
            )}
            <Link to="/login">
              <Button variant="outline" className="w-full">
                Back to Login
              </Button>
            </Link>
          </CardContent>
        </Card>
      </div>
    );
  }

  return (
    <div className="min-h-screen bg-background flex flex-col items-center pt-16 px-4">
      <div className="mb-8">
        <Logo size="lg" />
      </div>
      <Card className="w-full max-w-md">
        <CardHeader className="text-center">
          <div className="mx-auto w-12 h-12 rounded-md border border-border flex items-center justify-center mb-4">
            <Mail className="w-5 h-5 text-primary" />
          </div>
          <CardTitle>Forgot password?</CardTitle>
          <CardDescription>
            {emailEnabled
              ? "Enter your email address and we'll send you a link to reset your password."
              : 'This server does not send emails. Ask a system administrator for a password reset link.'}
          </CardDescription>
        </CardHeader>
        <CardContent>
          <form onSubmit={handleSubmit} className="space-y-4">
            {!emailEnabled && (
              <p className="text-sm text-muted-foreground">
                If you run this server yourself, enter your email address to write a reset link to the admin server log.
              </p>
            )}
            {error && (
              <Alert variant="destructive">
                <AlertDescription>{error}</AlertDescription>
              </Alert>
            )}

            <div className="space-y-2">
              <Label htmlFor="email">Email</Label>
              <Input
                id="email"
                type="email"
                placeholder="you@example.com"
                value={email}
                onChange={(e) => { setEmail(e.target.value); }}
                required
              />
            </div>

            <Button
              type="submit"
              className="w-full bg-primary hover:bg-primary-dark"
              disabled={isSubmitting}
            >
              {emailEnabled
                ? (isSubmitting ? 'Sending...' : 'Send reset link')
                : (isSubmitting ? 'Writing...' : 'Write link to server log')}
            </Button>

            <div className="text-center">
              <Link to="/login" className="text-sm text-muted-foreground hover:text-foreground">
                Back to Login
              </Link>
            </div>
          </form>
        </CardContent>
      </Card>
    </div>
  );
}
