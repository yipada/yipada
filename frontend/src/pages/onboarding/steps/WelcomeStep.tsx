import { useNavigate } from 'react-router-dom';
import { Button } from '@/components/ui/button';
import { Card, CardContent, CardDescription, CardHeader, CardTitle } from '@/components/ui/card';
import { Logo } from '@/components/shared/Logo';
import { useOnboarding, dismissOnboarding } from '@/lib/onboarding-context';
import { Clock, Zap } from 'lucide-react';

export function WelcomeStep() {
  const navigate = useNavigate();
  const { setStep } = useOnboarding();

  const handleGetStarted = () => {
    setStep('setup');
  };

  const handleSkip = () => {
    dismissOnboarding();
    void navigate('/', { replace: true });
  };

  return (
    <div className="flex flex-col items-center justify-center min-h-[80vh] px-4">
      <div className="mb-8">
        <Logo size="lg" />
      </div>

      <Card className="w-full max-w-md text-center">
        <CardHeader className="pb-4">
          <CardTitle className="text-2xl">Welcome!</CardTitle>
          <CardDescription className="text-base">
            Let's get your first feature flag working
          </CardDescription>
        </CardHeader>
        <CardContent className="space-y-6">
          <div className="flex items-center justify-center gap-6 text-sm text-muted-foreground">
            <div className="flex items-center gap-2">
              <Clock className="w-4 h-4 text-primary" />
              <span>~4 minutes</span>
            </div>
            <div className="flex items-center gap-2">
              <Zap className="w-4 h-4 text-primary" />
              <span>3 simple steps</span>
            </div>
          </div>

          <div className="space-y-3">
            <Button
              size="lg"
              className="w-full bg-primary hover:bg-primary-dark"
              onClick={handleGetStarted}
            >
              Get Started
            </Button>
            <Button
              variant="ghost"
              className="w-full text-muted-foreground"
              onClick={handleSkip}
            >
              Skip, I'll set up manually
            </Button>
          </div>
        </CardContent>
      </Card>
    </div>
  );
}
