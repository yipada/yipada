import { cn } from '@/lib/utils';
import { Check } from 'lucide-react';
import type { OnboardingStep } from '@/lib/onboarding-context';

interface Step {
  id: OnboardingStep;
  label: string;
}

const steps: Step[] = [
  { id: 'setup', label: 'Setup' },
  { id: 'flag', label: 'First Flag' },
  { id: 'sdk', label: 'Connect SDK' },
  { id: 'success', label: 'Done' },
];

interface OnboardingProgressProps {
  currentStep: OnboardingStep;
  onStepClick?: (step: OnboardingStep) => void;
}

export function OnboardingProgress({ currentStep, onStepClick }: OnboardingProgressProps) {
  const currentIndex = steps.findIndex((s) => s.id === currentStep);

  return (
    <div className="w-full max-w-2xl mx-auto mb-8">
      <div className="flex items-center justify-between">
        {steps.map((step, index) => {
          const isCompleted = index < currentIndex;
          const isCurrent = step.id === currentStep;
          const isClickable = isCompleted && onStepClick && currentStep !== 'success';

          return (
            <div key={step.id} className="flex items-center flex-1 last:flex-none">
              {/* Step indicator */}
              <button
                type="button"
                onClick={() => isClickable && onStepClick(step.id)}
                disabled={!isClickable}
                className={cn(
                  'flex flex-col items-center gap-2 transition-all',
                  isClickable && 'cursor-pointer hover:opacity-80',
                  !isClickable && 'cursor-default'
                )}
              >
                <div
                  className={cn(
                    'w-8 h-8 rounded-md flex items-center justify-center border transition-colors',
                    isCompleted && 'bg-primary border-primary text-primary-foreground',
                    isCurrent && 'border-primary text-primary',
                    !isCompleted && !isCurrent && 'border-border bg-surface text-muted-foreground'
                  )}
                >
                  {isCompleted ? (
                    <Check className="w-4 h-4" />
                  ) : (
                    <span className="text-sm font-medium">{index + 1}</span>
                  )}
                </div>
                <span
                  className={cn(
                    'text-sm font-medium whitespace-nowrap',
                    isCurrent && 'text-foreground',
                    isCompleted && 'text-primary',
                    !isCompleted && !isCurrent && 'text-muted-foreground'
                  )}
                >
                  {step.label}
                </span>
              </button>

              {/* Connector line */}
              {index < steps.length - 1 && (
                <div className="flex-1 mx-4 h-px mt-[-1.5rem]">
                  <div
                    className={cn(
                      'h-full transition-all duration-300',
                      index < currentIndex ? 'bg-primary' : 'bg-border'
                    )}
                  />
                </div>
              )}
            </div>
          );
        })}
      </div>
    </div>
  );
}
