import { Suspense } from 'react';
import { BrowserRouter, Routes, Route, Navigate, useParams, Outlet } from 'react-router-dom';
import { QueryClient, QueryClientProvider } from '@tanstack/react-query';
import { AuthProvider, useAuth } from '@/lib/auth-context';
import { PermissionsProvider } from '@/lib/permissions-context';
import { SystemAdminRoute } from '@/components/SystemAdminRoute';
import { NotFoundPage } from '@/pages/NotFoundPage';
import { HomeRedirect } from '@/pages/HomeRedirect';
import { OrgShortcutRedirect } from '@/pages/OrgShortcutRedirect';
import { Skeleton } from '@/components/ui/skeleton';
import { Toaster } from '@/components/ui/toaster';
import { lazyWithRetry } from '@/lib/lazy';

const queryClient = new QueryClient({
  defaultOptions: {
    queries: {
      staleTime: 1000 * 60, // 1 minute
      retry: 1,
    },
  },
});

const AppShell = lazyWithRetry(() => import('@/components/layout/AppShell').then((m) => ({ default: m.AppShell })));
const AdminShell = lazyWithRetry(() => import('@/components/layout/AdminShell').then((m) => ({ default: m.AdminShell })));

const LoginPage = lazyWithRetry(() => import('@/pages/auth/LoginPage').then((m) => ({ default: m.LoginPage })));
const SetupPage = lazyWithRetry(() => import('@/pages/auth/SetupPage').then((m) => ({ default: m.SetupPage })));
const InviteAcceptPage = lazyWithRetry(() => import('@/pages/auth/InviteAcceptPage').then((m) => ({ default: m.InviteAcceptPage })));
const PasswordResetPage = lazyWithRetry(() => import('@/pages/auth/PasswordResetPage').then((m) => ({ default: m.PasswordResetPage })));
const ForgotPasswordPage = lazyWithRetry(() => import('@/pages/auth/ForgotPasswordPage').then((m) => ({ default: m.ForgotPasswordPage })));
const OAuthCallbackPage = lazyWithRetry(() => import('@/pages/auth/OAuthCallbackPage').then((m) => ({ default: m.OAuthCallbackPage })));
const VerifyEmailPage = lazyWithRetry(() => import('@/pages/auth/VerifyEmailPage').then((m) => ({ default: m.VerifyEmailPage })));
const EmailConfirmPage = lazyWithRetry(() => import('@/pages/auth/EmailConfirmPage').then((m) => ({ default: m.EmailConfirmPage })));
const DevicePage = lazyWithRetry(() => import('@/pages/auth/DevicePage').then((m) => ({ default: m.DevicePage })));
const OrgPage = lazyWithRetry(() => import('@/pages/organizations/OrgPage').then((m) => ({ default: m.OrgPage })));
const GroupDetailPage = lazyWithRetry(() => import('@/pages/organizations/GroupDetailPage').then((m) => ({ default: m.GroupDetailPage })));
const OnboardingPage = lazyWithRetry(() => import('@/pages/onboarding/OnboardingPage').then((m) => ({ default: m.OnboardingPage })));
const ProjectPage = lazyWithRetry(() => import('@/pages/projects/ProjectPage').then((m) => ({ default: m.ProjectPage })));
const FlagRulesPage = lazyWithRetry(() => import('@/pages/flags/FlagRulesPage').then((m) => ({ default: m.FlagRulesPage })));
const SegmentDetailPage = lazyWithRetry(() => import('@/pages/segments/SegmentDetailPage').then((m) => ({ default: m.SegmentDetailPage })));
const SettingsPage = lazyWithRetry(() => import('@/pages/settings/SettingsPage').then((m) => ({ default: m.SettingsPage })));

const AdminDashboardPage = lazyWithRetry(() => import('@/pages/admin/AdminDashboardPage').then((m) => ({ default: m.AdminDashboardPage })));
const AdminUsersPage = lazyWithRetry(() => import('@/pages/admin/AdminUsersPage').then((m) => ({ default: m.AdminUsersPage })));
const AdminOrganizationsPage = lazyWithRetry(() => import('@/pages/admin/AdminOrganizationsPage').then((m) => ({ default: m.AdminOrganizationsPage })));
const AdminOrgDetailPage = lazyWithRetry(() => import('@/pages/admin/AdminOrgDetailPage').then((m) => ({ default: m.AdminOrgDetailPage })));
const AdminConnectionsPage = lazyWithRetry(() => import('@/pages/admin/AdminConnectionsPage').then((m) => ({ default: m.AdminConnectionsPage })));
function RouteLoadingFallback() {
  return (
    <div className="min-h-screen bg-background flex items-center justify-center">
      <div className="space-y-4 w-64">
        <Skeleton className="h-8 w-full" />
        <Skeleton className="h-4 w-3/4" />
        <Skeleton className="h-4 w-1/2" />
      </div>
    </div>
  );
}

function ProtectedRoute({ children }: { children: React.ReactNode }) {
  const { user, isLoading, needsSetup } = useAuth();

  if (isLoading) {
    return (
      <div className="min-h-screen bg-background flex items-center justify-center">
        <div className="space-y-4 w-64">
          <Skeleton className="h-8 w-full" />
          <Skeleton className="h-4 w-3/4" />
          <Skeleton className="h-4 w-1/2" />
        </div>
      </div>
    );
  }

  if (needsSetup) {
    return <Navigate to="/setup" replace />;
  }

  if (!user) {
    return <Navigate to="/login" replace />;
  }

  if (!user.emailVerified) {
    return <Navigate to="/verify-email" replace />;
  }

  return <>{children}</>;
}

function PublicRoute({ children }: { children: React.ReactNode }) {
  const { user, isLoading, needsSetup } = useAuth();

  if (isLoading) {
    return (
      <div className="min-h-screen bg-background flex items-center justify-center">
        <div className="space-y-4 w-64">
          <Skeleton className="h-8 w-full" />
          <Skeleton className="h-4 w-3/4" />
        </div>
      </div>
    );
  }

  if (needsSetup) {
    return <Navigate to="/setup" replace />;
  }

  if (user) {
    return <Navigate to="/" replace />;
  }

  return <>{children}</>;
}

function SetupRoute({ children }: { children: React.ReactNode }) {
  const { isLoading, needsSetup } = useAuth();

  if (isLoading) {
    return (
      <div className="min-h-screen bg-background flex items-center justify-center">
        <div className="space-y-4 w-64">
          <Skeleton className="h-8 w-full" />
          <Skeleton className="h-4 w-3/4" />
        </div>
      </div>
    );
  }

  if (!needsSetup) {
    return <Navigate to="/login" replace />;
  }

  return <>{children}</>;
}

// Route for verify-email page - requires auth but allows unverified users
function VerifyEmailRoute({ children }: { children: React.ReactNode }) {
  const { user, isLoading, needsSetup } = useAuth();

  if (isLoading) {
    return (
      <div className="min-h-screen bg-background flex items-center justify-center">
        <div className="space-y-4 w-64">
          <Skeleton className="h-8 w-full" />
          <Skeleton className="h-4 w-3/4" />
        </div>
      </div>
    );
  }

  if (needsSetup) {
    return <Navigate to="/setup" replace />;
  }

  if (!user) {
    return <Navigate to="/login" replace />;
  }

  // If already verified, redirect to home
  if (user.emailVerified) {
    return <Navigate to="/" replace />;
  }

  return <>{children}</>;
}

// Wrapper that provides permissions context for org-level routes
function OrgRoute() {
  const { orgId } = useParams<{ orgId: string }>();

  if (!orgId) {
    return <Navigate to="/" replace />;
  }

  return (
    <PermissionsProvider orgId={Number(orgId)}>
      <Outlet />
    </PermissionsProvider>
  );
}

function AppRoutes() {
  return (
    <Routes>
      {/* Public routes */}
      <Route path="/login" element={<PublicRoute><LoginPage /></PublicRoute>} />
      <Route path="/forgot-password" element={<PublicRoute><ForgotPasswordPage /></PublicRoute>} />
      <Route path="/setup" element={<SetupRoute><SetupPage /></SetupRoute>} />
      <Route path="/verify-email" element={<VerifyEmailRoute><VerifyEmailPage /></VerifyEmailRoute>} />
      <Route path="/confirm-email/:token" element={<EmailConfirmPage />} />
      <Route path="/invite/:token" element={<InviteAcceptPage />} />
      <Route path="/reset-password/:token" element={<PasswordResetPage />} />
      <Route path="/auth/callback" element={<OAuthCallbackPage />} />
      <Route path="/device" element={<DevicePage />} />

      {/* Protected routes - standalone pages (outside AppShell) */}
      <Route path="/settings" element={<ProtectedRoute><SettingsPage /></ProtectedRoute>} />
      <Route path="/onboarding" element={<ProtectedRoute><OnboardingPage /></ProtectedRoute>} />

      {/* Org-scoped shortcuts: expand to /orgs/{orgId}/... for the user's first org. Used by email links. */}
      <Route path="/team" element={<ProtectedRoute><OrgShortcutRedirect to="team" /></ProtectedRoute>} />

      {/* Protected routes - main app */}
      <Route path="/" element={<ProtectedRoute><AppShell /></ProtectedRoute>}>
        <Route index element={<HomeRedirect />} />

        {/* Organization routes - wrapped with PermissionsProvider */}
        <Route path="orgs/:orgId" element={<OrgRoute />}>
          <Route index element={<OrgPage />} />
          <Route path="team" element={<OrgPage />} />
          <Route path="groups" element={<OrgPage />} />
          <Route path="groups/:groupId" element={<GroupDetailPage />} />
          <Route path="analytics" element={<OrgPage />} />
          <Route path="settings" element={<OrgPage />} />

          {/* Project routes */}
          <Route path="projects/:projectId" element={<ProjectPage />} />
          <Route path="projects/:projectId/flags" element={<ProjectPage />} />
          <Route path="projects/:projectId/flags/:flagId" element={<FlagRulesPage />} />
          <Route path="projects/:projectId/environments" element={<ProjectPage />} />
          <Route path="projects/:projectId/segments" element={<ProjectPage />} />
          <Route path="projects/:projectId/segments/:segmentId" element={<SegmentDetailPage />} />
          <Route path="projects/:projectId/audit-log" element={<ProjectPage />} />
          <Route path="projects/:projectId/integrations" element={<ProjectPage />} />
          <Route path="projects/:projectId/integrations/webhooks" element={<ProjectPage />} />
          <Route path="projects/:projectId/integrations/webhooks/new" element={<ProjectPage />} />
          <Route path="projects/:projectId/integrations/webhooks/:webhookId/edit" element={<ProjectPage />} />
          <Route path="projects/:projectId/integrations/slack" element={<ProjectPage />} />
          <Route path="projects/:projectId/integrations/slack/:slackId/edit" element={<ProjectPage />} />
          <Route path="projects/:projectId/settings" element={<ProjectPage />} />
        </Route>
      </Route>

      {/* System admin routes */}
      <Route path="/admin" element={<SystemAdminRoute><AdminShell /></SystemAdminRoute>}>
        <Route index element={<AdminDashboardPage />} />
        <Route path="organizations" element={<AdminOrganizationsPage />} />
        <Route path="orgs/:orgId" element={<AdminOrgDetailPage />} />
        <Route path="users" element={<AdminUsersPage />} />
        <Route path="connections" element={<AdminConnectionsPage />} />
      </Route>

      {/* Catch all - 404 page */}
      <Route path="*" element={<NotFoundPage />} />
    </Routes>
  );
}

function App() {
  return (
    <QueryClientProvider client={queryClient}>
      <BrowserRouter>
        <AuthProvider>
          <Suspense fallback={<RouteLoadingFallback />}>
            <AppRoutes />
          </Suspense>
          <Toaster />
        </AuthProvider>
      </BrowserRouter>
    </QueryClientProvider>
  );
}

export default App;
