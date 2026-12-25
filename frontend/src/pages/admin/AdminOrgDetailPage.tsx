import { useParams, useNavigate } from 'react-router-dom';
import { useQuery } from '@tanstack/react-query';
import { Card, CardContent, CardHeader, CardTitle } from '@/components/ui/card';
import { Table, TableBody, TableCell, TableHead, TableHeader, TableRow } from '@/components/ui/table';
import { Badge } from '@/components/ui/badge';
import { Button } from '@/components/ui/button';
import { Skeleton } from '@/components/ui/skeleton';
import { Alert, AlertDescription } from '@/components/ui/alert';
import { Tabs, TabsContent, TabsList, TabsTrigger } from '@/components/ui/tabs';
import { getOrganizationUsage, getOrganizationTelemetry } from '@/api/system';
import { ApiError } from '@/api/client';
import type { MonthlyUsageDetail, SdkSummary, PlatformSummary } from '@/api/types';
import { ArrowLeft, Activity, Radio, Clock, Zap, Package, Monitor } from 'lucide-react';
import { formatDate, formatDateTime, formatYearMonth } from '@/lib/date';

interface StatCardProps {
  title: string;
  value: string | number;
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
        <div className="text-2xl font-semibold">{typeof value === 'number' ? value.toLocaleString() : value}</div>
        {description && <p className="text-xs text-muted-foreground mt-1">{description}</p>}
      </CardContent>
    </Card>
  );
}

function formatNumber(num: number): string {
  if (num >= 1000000) {
    return `${(num / 1000000).toFixed(1)}M`;
  }
  if (num >= 1000) {
    return `${(num / 1000).toFixed(1)}K`;
  }
  return num.toLocaleString();
}

function formatHours(hours: number): string {
  if (hours < 1) {
    return `${Math.round(hours * 60)}m`;
  }
  if (hours < 24) {
    return `${hours.toFixed(1)}h`;
  }
  return `${(hours / 24).toFixed(1)}d`;
}

function UsageTable({ data }: { data: MonthlyUsageDetail[] }) {
  if (data.length === 0) {
    return (
      <Card className="text-center py-8">
        <CardContent>
          <Activity className="w-12 h-12 mx-auto text-muted-foreground mb-4" />
          <h3 className="text-lg font-medium mb-2">No usage data</h3>
          <p className="text-muted-foreground">
            Usage data will appear here once SDKs start making requests.
          </p>
        </CardContent>
      </Card>
    );
  }

  return (
    <Card>
      <div className="overflow-x-auto">
        <Table className="min-w-[700px]">
          <TableHeader>
            <TableRow>
              <TableHead>Month</TableHead>
              <TableHead className="text-right">Total Requests</TableHead>
              <TableHead className="text-right">Single Flag</TableHead>
              <TableHead className="text-right">Bulk</TableHead>
              <TableHead className="text-right">SSE Sessions</TableHead>
              <TableHead className="text-right">Connection Time</TableHead>
              <TableHead className="text-right">SSE Events</TableHead>
            </TableRow>
          </TableHeader>
          <TableBody>
            {data.map((row, idx) => (
              <TableRow key={row.yearMonth} className={idx === 0 ? 'bg-muted/30' : ''}>
                <TableCell className="font-medium">
                  {formatYearMonth(row.yearMonth)}
                  {idx === 0 && <Badge variant="secondary" className="ml-2">Current</Badge>}
                </TableCell>
                <TableCell className="text-right font-mono">
                  {formatNumber(row.totalRequests)}
                </TableCell>
                <TableCell className="text-right font-mono text-muted-foreground">
                  {formatNumber(row.singleFlagRequests)}
                </TableCell>
                <TableCell className="text-right font-mono text-muted-foreground">
                  {formatNumber(row.bulkFlagRequests)}
                </TableCell>
                <TableCell className="text-right font-mono">
                  {row.completedSseSessions.toLocaleString()}
                </TableCell>
                <TableCell className="text-right font-mono text-muted-foreground">
                  {formatHours(row.sseConnectionHours)}
                </TableCell>
                <TableCell className="text-right font-mono text-muted-foreground">
                  {formatNumber(row.sseEvents)}
                </TableCell>
              </TableRow>
            ))}
          </TableBody>
        </Table>
      </div>
    </Card>
  );
}

function SdkTable({ data }: { data: SdkSummary[] }) {
  if (data.length === 0) {
    return (
      <Card className="text-center py-8">
        <CardContent>
          <Package className="w-12 h-12 mx-auto text-muted-foreground mb-4" />
          <h3 className="text-lg font-medium mb-2">No SDK telemetry</h3>
          <p className="text-muted-foreground">
            SDK information will appear here once clients connect.
          </p>
        </CardContent>
      </Card>
    );
  }

  return (
    <Card>
      <div className="overflow-x-auto">
        <Table className="min-w-[600px]">
          <TableHeader>
            <TableRow>
              <TableHead>SDK</TableHead>
              <TableHead>Version</TableHead>
              <TableHead>Type</TableHead>
              <TableHead className="text-right">Requests</TableHead>
              <TableHead>First Seen</TableHead>
              <TableHead>Last Seen</TableHead>
            </TableRow>
          </TableHeader>
          <TableBody>
            {data.map((sdk) => (
              <TableRow key={`${sdk.sdkName}-${sdk.sdkVersion}`}>
                <TableCell className="font-medium">{sdk.sdkName}</TableCell>
                <TableCell>
                  <Badge variant="outline">{sdk.sdkVersion}</Badge>
                </TableCell>
                <TableCell>
                  <Badge variant={sdk.clientType === 'native' ? 'default' : 'secondary'}>
                    {sdk.clientType}
                  </Badge>
                </TableCell>
                <TableCell className="text-right font-mono">
                  {formatNumber(sdk.requestCount)}
                </TableCell>
                <TableCell className="text-muted-foreground">
                  {formatDate(sdk.firstSeenAt)}
                </TableCell>
                <TableCell className="text-muted-foreground">
                  {formatDateTime(sdk.lastSeenAt)}
                </TableCell>
              </TableRow>
            ))}
          </TableBody>
        </Table>
      </div>
    </Card>
  );
}

function PlatformTable({ data }: { data: PlatformSummary[] }) {
  if (data.length === 0) {
    return null;
  }

  return (
    <Card className="mt-4">
      <CardHeader>
        <CardTitle className="text-base flex items-center gap-2">
          <Monitor className="w-4 h-4" />
          Platforms
        </CardTitle>
      </CardHeader>
      <CardContent>
        <div className="flex flex-wrap gap-2">
          {data.map((platform) => (
            <Badge key={`${platform.os}-${platform.arch}`} variant="outline" className="text-sm">
              {platform.os}/{platform.arch}
              <span className="ml-2 text-muted-foreground">({platform.count})</span>
            </Badge>
          ))}
        </div>
      </CardContent>
    </Card>
  );
}

export function AdminOrgDetailPage() {
  const { orgId } = useParams<{ orgId: string }>();
  const navigate = useNavigate();
  const orgIdNum = parseInt(orgId ?? '0', 10);

  const { data: usageData, isLoading: usageLoading, error: usageError } = useQuery({
    queryKey: ['org-usage', orgIdNum],
    queryFn: () => getOrganizationUsage(orgIdNum),
    enabled: orgIdNum > 0,
  });

  const { data: telemetryData, isLoading: telemetryLoading, error: telemetryError } = useQuery({
    queryKey: ['org-telemetry', orgIdNum],
    queryFn: () => getOrganizationTelemetry(orgIdNum),
    enabled: orgIdNum > 0,
  });

  const isLoading = usageLoading || telemetryLoading;
  const error = usageError ?? telemetryError;
  const orgName = usageData?.organizationName ?? telemetryData?.organizationName ?? 'Organization';

  if (isLoading) {
    return (
      <div>
        <div className="flex items-center gap-4 mb-6">
          <Button variant="ghost" size="sm" onClick={() => navigate('/admin/organizations')}>
            <ArrowLeft className="w-4 h-4" />
            Back
          </Button>
          <Skeleton className="h-8 w-48" />
        </div>
        <div className="grid grid-cols-1 md:grid-cols-2 lg:grid-cols-4 gap-4 mb-6">
          {Array.from({ length: 4 }, (_, i) => (
            <Card key={`stat-skeleton-${i}`}>
              <CardHeader className="pb-2">
                <Skeleton className="h-4 w-24" />
              </CardHeader>
              <CardContent>
                <Skeleton className="h-8 w-16" />
              </CardContent>
            </Card>
          ))}
        </div>
        <Card>
          <div className="p-4 space-y-3">
            {Array.from({ length: 5 }, (_, i) => (
              <Skeleton key={`table-skeleton-${i}`} className="h-12 w-full" />
            ))}
          </div>
        </Card>
      </div>
    );
  }

  if (error) {
    const errorMessage = error instanceof ApiError ? error.message : 'Failed to load organization data';
    return (
      <div>
        <div className="flex items-center gap-4 mb-6">
          <Button variant="ghost" size="sm" onClick={() => navigate('/admin/organizations')}>
            <ArrowLeft className="w-4 h-4" />
            Back
          </Button>
        </div>
        <Alert variant="destructive">
          <AlertDescription>{errorMessage}</AlertDescription>
        </Alert>
      </div>
    );
  }

  // Combine current and previous months for the table
  const allUsageData: MonthlyUsageDetail[] = usageData
    ? [usageData.currentMonth, ...(usageData.previousMonths ?? [])]
    : [];

  return (
    <div>
      <div className="flex items-center gap-4 mb-6">
        <Button variant="ghost" size="sm" onClick={() => navigate('/admin/organizations')}>
          <ArrowLeft className="w-4 h-4" />
          Back
        </Button>
        <h1 className="text-lg font-semibold">{orgName}</h1>
      </div>

      {/* Stats cards */}
      <div className="grid grid-cols-1 md:grid-cols-2 lg:grid-cols-4 gap-4 mb-6">
        <StatCard
          title="Requests (MTD)"
          value={formatNumber(usageData?.currentMonth.totalRequests ?? 0)}
          icon={<Activity className="w-5 h-5 text-muted-foreground" />}
          description="Month to date"
        />
        <StatCard
          title="SSE Sessions (MTD)"
          value={usageData?.currentMonth.completedSseSessions ?? 0}
          icon={<Radio className="w-5 h-5 text-muted-foreground" />}
          description="Completed this month"
        />
        <StatCard
          title="Connection Hours (MTD)"
          value={formatHours(usageData?.currentMonth.sseConnectionHours ?? 0)}
          icon={<Clock className="w-5 h-5 text-muted-foreground" />}
          description="Total this month"
        />
        <StatCard
          title="Active Connections"
          value={usageData?.activeConnections ?? 0}
          icon={<Zap className="w-5 h-5 text-muted-foreground" />}
          description="Live SSE connections"
        />
      </div>

      {/* Tabs */}
      <Tabs defaultValue="usage">
        <TabsList>
          <TabsTrigger value="usage">Usage History</TabsTrigger>
          <TabsTrigger value="telemetry">SDK Telemetry</TabsTrigger>
        </TabsList>

        <TabsContent value="usage" className="mt-4">
          <UsageTable data={allUsageData} />
        </TabsContent>

        <TabsContent value="telemetry" className="mt-4">
          <SdkTable data={telemetryData?.sdks ?? []} />
          <PlatformTable data={telemetryData?.platforms ?? []} />
          {telemetryData && telemetryData.totalRequestCount > 0 && (
            <p className="text-sm text-muted-foreground mt-4">
              Total requests across all SDKs: {formatNumber(telemetryData.totalRequestCount)}
            </p>
          )}
        </TabsContent>
      </Tabs>
    </div>
  );
}
