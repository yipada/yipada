import { useParams } from 'react-router-dom';
import { useQuery } from '@tanstack/react-query';
import { Card, CardContent, CardHeader, CardTitle } from '@/components/ui/card';
import { Skeleton } from '@/components/ui/skeleton';
import { Alert, AlertDescription } from '@/components/ui/alert';
import { getOrgAnalytics } from '@/api/usage';
import { ApiError } from '@/api/client';
import { FolderKanban, Flag, Globe2, Radio } from 'lucide-react';
import { UsageTrendsSection } from '@/components/dashboard';

interface StatCardProps {
  title: string;
  value: number;
  icon: React.ReactNode;
  description?: string;
}

function StatCard({ title, value, icon, description }: StatCardProps) {
  return (
    <Card>
      <CardHeader className="flex flex-row items-center justify-between pb-2">
        <CardTitle className="text-sm font-medium text-muted-foreground">{title}</CardTitle>
        {icon}
      </CardHeader>
      <CardContent>
        <div className="text-2xl font-semibold">{value.toLocaleString()}</div>
        {description && <p className="text-xs text-muted-foreground mt-1">{description}</p>}
      </CardContent>
    </Card>
  );
}

function StatCardSkeleton() {
  return (
    <Card>
      <CardHeader className="pb-2">
        <Skeleton className="h-4 w-24" />
      </CardHeader>
      <CardContent>
        <Skeleton className="h-8 w-16" />
      </CardContent>
    </Card>
  );
}

function SectionSkeleton() {
  return (
    <div className="space-y-4">
      <Skeleton className="h-6 w-32" />
      <div className="grid grid-cols-1 md:grid-cols-2 lg:grid-cols-4 gap-4">
        {Array.from({ length: 4 }, (_, i) => (
          <StatCardSkeleton key={i} />
        ))}
      </div>
    </div>
  );
}

export function OrgAnalyticsTab() {
  const { orgId } = useParams<{ orgId: string }>();

  const { data: dashboard, isLoading, error } = useQuery({
    queryKey: ['org-analytics', orgId],
    queryFn: () => getOrgAnalytics(Number(orgId)),
    enabled: !!orgId,
  });

  if (isLoading) {
    return (
      <div className="space-y-8">
        <div className="grid grid-cols-1 md:grid-cols-2 lg:grid-cols-4 gap-4">
          {Array.from({ length: 4 }, (_, i) => (
            <StatCardSkeleton key={`stat-${i}`} />
          ))}
        </div>
        <SectionSkeleton />
        <SectionSkeleton />
      </div>
    );
  }

  if (error) {
    const errorMessage = error instanceof ApiError ? error.message : 'Failed to load analytics';
    return (
      <Alert variant="destructive">
        <AlertDescription>{errorMessage}</AlertDescription>
      </Alert>
    );
  }

  if (!dashboard) return null;

  const { stats, usage } = dashboard;

  return (
    <div className="space-y-8">
      {/* Stats cards */}
      <div className="grid grid-cols-1 md:grid-cols-2 lg:grid-cols-4 gap-4">
        <StatCard
          title="Projects"
          value={stats.totalProjects}
          icon={<FolderKanban className="w-5 h-5 text-muted-foreground" />}
        />
        <StatCard
          title="Feature Flags"
          value={stats.totalFlags}
          icon={<Flag className="w-5 h-5 text-muted-foreground" />}
        />
        <StatCard
          title="Environments"
          value={stats.totalEnvironments}
          icon={<Globe2 className="w-5 h-5 text-muted-foreground" />}
        />
        <StatCard
          title="Active Connections"
          value={stats.activeConnections}
          icon={<Radio className="w-5 h-5 text-muted-foreground" />}
          description="Live SDK SSE connections"
        />
      </div>

      {/* Usage & Trends section */}
      <UsageTrendsSection data={usage} />
    </div>
  );
}
