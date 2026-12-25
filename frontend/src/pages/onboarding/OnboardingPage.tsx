import { OnboardingProvider, useOnboarding, isOnboardingDismissed } from '@/lib/onboarding-context';
import { OnboardingProgress } from '@/components/onboarding/OnboardingProgress';
import { SetupStep } from './steps/SetupStep';
import { CreateFlagStep } from './steps/CreateFlagStep';
import { ConnectSdkStep } from './steps/ConnectSdkStep';
import { SuccessStep } from './steps/SuccessStep';
import { Button } from '@/components/ui/button';
import { ArrowLeft } from 'lucide-react';
import { Navigate } from 'react-router-dom';

function OnboardingContent() {
  const { state, setStep, canGoBack, goBack } = useOnboarding();

  const renderStep = () => {
    switch (state.currentStep) {
      case 'setup':
        return <SetupStep />;
      case 'flag':
        return <CreateFlagStep />;
      case 'sdk':
        return <ConnectSdkStep />;
      case 'success':
        return <SuccessStep />;
      default:
        return <SetupStep />;
    }
  };

  const handleStepClick = (step: typeof state.currentStep) => {
    // Only allow going back to completed steps
    setStep(step);
  };

  return (
    <div className="min-h-screen bg-background">
      <div className="container max-w-4xl mx-auto py-8 px-4">
        {/* Back button */}
        {canGoBack && (
          <div className="mb-6">
            <Button
              variant="ghost"
              size="sm"
              onClick={goBack}
              className="text-muted-foreground hover:text-foreground"
            >
              <ArrowLeft className="w-4 h-4" />
              Back
            </Button>
          </div>
        )}

        {/* Progress indicator */}
        <OnboardingProgress
          currentStep={state.currentStep}
          onStepClick={handleStepClick}
        />

        {/* Current step content */}
        <div className="mt-8">
          {renderStep()}
        </div>
      </div>
    </div>
  );
}

export function OnboardingPage() {
  // Redirect away if onboarding was already completed/dismissed
  if (isOnboardingDismissed()) {
    return <Navigate to="/" replace />;
  }

  return (
    <OnboardingProvider>
      <OnboardingContent />
    </OnboardingProvider>
  );
}
