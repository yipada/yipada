/* eslint-disable react-refresh/only-export-components */
import { createContext, use, useState, useEffect, type ReactNode } from 'react';

export type OnboardingStep = 'setup' | 'flag' | 'sdk' | 'success';

const DISMISSED_KEY = 'yipada_onboarding_dismissed';

/** Mark onboarding as dismissed (skipped or completed). */
export function dismissOnboarding(): void {
  try { localStorage.setItem(DISMISSED_KEY, '1'); } catch { /* ignore */ }
}

/** Has the user previously dismissed (skipped/completed) onboarding? */
export function isOnboardingDismissed(): boolean {
  try { return localStorage.getItem(DISMISSED_KEY) === '1'; } catch { return false; }
}

export interface OnboardingState {
  currentStep: OnboardingStep;
  organizationId?: number;
  organizationName?: string;
  projectId?: number;
  projectName?: string;
  environmentIds?: { production: number; development: number };
  flagId?: number;
  flagKey?: string;
  apiKey?: string; // development environment key
}

interface OnboardingContextType {
  state: OnboardingState;
  setStep: (step: OnboardingStep) => void;
  setOrganization: (id: number, name: string) => void;
  setProject: (id: number, name: string) => void;
  setEnvironments: (envs: { production: number; development: number }) => void;
  setFlag: (id: number, key: string) => void;
  setApiKey: (key: string) => void;
  reset: () => void;
  canGoBack: boolean;
  goBack: () => void;
}

const STORAGE_KEY = 'yipada_onboarding';

const initialState: OnboardingState = {
  currentStep: 'setup',
};

const stepOrder: OnboardingStep[] = ['setup', 'flag', 'sdk', 'success'];

function loadState(): OnboardingState {
  try {
    const stored = localStorage.getItem(STORAGE_KEY);
    if (stored) {
      const parsed = JSON.parse(stored) as OnboardingState;
      // Migrate from removed 'welcome' step
      if ((parsed.currentStep as string) === 'welcome') {
        parsed.currentStep = 'setup';
      }
      return parsed;
    }
  } catch {
    // Ignore parse errors
  }
  return initialState;
}

function saveState(state: OnboardingState): void {
  try {
    localStorage.setItem(STORAGE_KEY, JSON.stringify(state));
  } catch {
    // Ignore storage errors
  }
}

function clearState(): void {
  try {
    localStorage.removeItem(STORAGE_KEY);
  } catch {
    // Ignore storage errors
  }
}

export function clearOnboardingState(): void {
  clearState();
  try { localStorage.removeItem(DISMISSED_KEY); } catch { /* ignore */ }
}

const OnboardingContext = createContext<OnboardingContextType | null>(null);

export function OnboardingProvider({ children }: { children: ReactNode }) {
  const [state, setState] = useState<OnboardingState>(() => loadState());

  // Persist state changes
  useEffect(() => {
    saveState(state);
  }, [state]);

  const setStep = (step: OnboardingStep) => {
    setState((prev) => ({ ...prev, currentStep: step }));
  };

  const setOrganization = (id: number, name: string) => {
    setState((prev) => ({ ...prev, organizationId: id, organizationName: name }));
  };

  const setProject = (id: number, name: string) => {
    setState((prev) => ({ ...prev, projectId: id, projectName: name }));
  };

  const setEnvironments = (envs: { production: number; development: number }) => {
    setState((prev) => ({ ...prev, environmentIds: envs }));
  };

  const setFlag = (id: number, key: string) => {
    setState((prev) => ({ ...prev, flagId: id, flagKey: key }));
  };

  const setApiKey = (key: string) => {
    setState((prev) => ({ ...prev, apiKey: key }));
  };

  const reset = () => {
    clearState();
    setState(initialState);
  };

  const currentIndex = stepOrder.indexOf(state.currentStep);
  const canGoBack = currentIndex > 0 && state.currentStep !== 'success';

  const goBack = () => {
    if (canGoBack) {
      setStep(stepOrder[currentIndex - 1]);
    }
  };

  return (
    <OnboardingContext
      value={{
        state,
        setStep,
        setOrganization,
        setProject,
        setEnvironments,
        setFlag,
        setApiKey,
        reset,
        canGoBack,
        goBack,
      }}
    >
      {children}
    </OnboardingContext>
  );
}

export function useOnboarding() {
  const context = use(OnboardingContext);
  if (!context) {
    throw new Error('useOnboarding must be used within an OnboardingProvider');
  }
  return context;
}
