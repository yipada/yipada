/* eslint-disable react-refresh/only-export-components */
import { createContext, use, useEffect, useRef, useState, type ReactNode } from 'react';
import { getMe, login as apiLogin, setup as apiSetup, getSetupStatus, logout as apiLogout } from '@/api/auth';
import { clearAccessToken, tryRefresh, hasToken, isTokenNearExpiry, isTokenExpired } from '@/api/client';
import { clearOnboardingState } from '@/lib/onboarding-context';
import type { UserInfoResponse, LoginRequest, SetupRequest, SetupResponse } from '@/api/types';

interface AuthContextType {
  user: UserInfoResponse | null;
  isLoading: boolean;
  needsSetup: boolean | null;
  /** How this instance signs users in; null until the status is loaded. */
  authMode: 'password' | 'oidc' | null;
  /** Whether this instance can send emails. */
  emailEnabled: boolean;
  login: (request: LoginRequest) => Promise<void>;
  setup: (request: SetupRequest) => Promise<SetupResponse>;
  logout: () => Promise<void>;
  refreshUser: () => Promise<void>;
}

const AuthContext = createContext<AuthContextType | null>(null);

export function AuthProvider({ children }: { children: ReactNode }) {
  const [user, setUser] = useState<UserInfoResponse | null>(null);
  const [isLoading, setIsLoading] = useState(true);
  const [needsSetup, setNeedsSetup] = useState<boolean | null>(null);
  const [authMode, setAuthMode] = useState<'password' | 'oidc' | null>(null);
  const [emailEnabled, setEmailEnabled] = useState(false);
  const initStarted = useRef(false);

  const checkSetupStatus = async () => {
    try {
      const status = await getSetupStatus();
      setNeedsSetup(status.setupRequired);
      setAuthMode(status.authMode === 'oidc' ? 'oidc' : 'password');
      setEmailEnabled(status.emailEnabled);
      return status.setupRequired;
    } catch {
      setNeedsSetup(false);
      setAuthMode('password');
      return false;
    }
  };

  const refreshUser = async () => {
    try {
      const userData = await getMe();
      setUser(userData);
    } catch {
      setUser(null);
      clearAccessToken();
    }
  };

  useEffect(() => {
    // Prevent double initialization from StrictMode
    if (initStarted.current) return;
    initStarted.current = true;

    const init = async () => {
      setIsLoading(true);

      // Check if setup is needed
      const setupNeeded = await checkSetupStatus();

      if (!setupNeeded) {
        // Try to refresh session from cookie
        // This will get a new access token if the refresh cookie is valid
        const refreshed = await tryRefresh();
        if (refreshed) {
          await refreshUser();
        }
      }

      setIsLoading(false);
    };

    void init();
  }, []);

  // Background token refresh - keep token fresh while user is active
  useEffect(() => {
    if (!user) return;

    // Check every 30 seconds if token needs refresh
    const checkInterval = setInterval(async () => {
      if (isTokenNearExpiry() && hasToken()) {
        const refreshed = await tryRefresh();
        if (!refreshed && isTokenExpired()) {
          // Only log out when the token is truly expired, not just near-expiry.
          // This prevents logouts from transient refresh failures (network
          // blips, multi-tab cookie rotation races, etc.).
          setUser(null);
          clearAccessToken();
        }
      }
    }, 30000);

    // Also refresh on window focus (user returning to tab)
    const handleFocus = async () => {
      if (isTokenNearExpiry() && hasToken()) {
        const refreshed = await tryRefresh();
        if (!refreshed && isTokenExpired()) {
          setUser(null);
          clearAccessToken();
        }
      }
    };

    const focusHandler = () => { void handleFocus(); };
    window.addEventListener('focus', focusHandler);

    return () => {
      clearInterval(checkInterval);
      window.removeEventListener('focus', focusHandler);
    };
  }, [user]);

  const login = async (request: LoginRequest) => {
    await apiLogin(request);
    await refreshUser();
  };

  const setup = async (request: SetupRequest): Promise<SetupResponse> => {
    const response = await apiSetup(request);
    setNeedsSetup(false);
    // Auto-login with the same credentials
    await apiLogin({ email: request.email, password: request.password });
    await refreshUser();
    return response;
  };

  const logout = async () => {
    try {
      // Call server to revoke refresh token and clear cookie
      if (hasToken()) {
        await apiLogout();
      }
    } catch {
      // Ignore errors, still clear local state
    }
    clearAccessToken();
    clearOnboardingState();
    setUser(null);
  };

  return (
    <AuthContext
      value={{
        user,
        isLoading,
        needsSetup,
        authMode,
        emailEnabled,
        login,
        setup,
        logout,
        refreshUser,
      }}
    >
      {children}
    </AuthContext>
  );
}

export function useAuth() {
  const context = use(AuthContext);
  if (!context) {
    throw new Error('useAuth must be used within an AuthProvider');
  }
  return context;
}
