import { Card, CardContent, CardHeader, CardTitle } from '@/components/ui/card';
import { TrendCard } from './TrendCard';
import { Sparkline } from './Sparkline';
import type { UsageTrendsSection as UsageTrendsSectionData } from '@/api/types';
import { Activity, Radio, TrendingUp } from 'lucide-react';

interface UsageTrendsSectionProps {
  data: UsageTrendsSectionData;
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

export function UsageTrendsSection({ data }: UsageTrendsSectionProps) {
  const dailyRequests = data.dailyRequests ?? [];

  return (
    <div className="space-y-4">
      <h2 className="text-lg font-semibold">Usage & Trends</h2>
      <div className="grid grid-cols-1 md:grid-cols-2 lg:grid-cols-4 gap-4">
        <TrendCard
          title="Requests Today"
          value={data.requestsToday}
          icon={<Activity className="w-4 h-4 text-muted-foreground" />}
          formatValue={formatNumber}
        />
        <TrendCard
          title="Requests This Week"
          value={data.requestsThisWeek}
          icon={<TrendingUp className="w-4 h-4 text-muted-foreground" />}
          formatValue={formatNumber}
          description={
            data.weekOverWeekChangePercent != null
              ? `${data.weekOverWeekChangePercent >= 0 ? '+' : ''}${data.weekOverWeekChangePercent.toFixed(1)}% vs last period`
              : undefined
          }
        />
        <TrendCard
          title="Requests This Month"
          value={data.requestsThisMonth}
          previousValue={data.requestsLastMonth}
          icon={<TrendingUp className="w-4 h-4 text-muted-foreground" />}
          formatValue={formatNumber}
        />
        <Card>
          <CardHeader className="flex flex-row items-center justify-between pb-2">
            <CardTitle className="text-sm font-medium text-muted-foreground">7-Day Trend</CardTitle>
          </CardHeader>
          <CardContent>
            <div className="flex items-center justify-between">
              <Sparkline data={dailyRequests} width={100} height={32} className="text-primary" />
              <div className="text-right">
                <div className="text-xs text-muted-foreground">Peak</div>
                <div className="text-sm font-medium">
                  {formatNumber(Math.max(...dailyRequests.map((d) => d.requestCount), 0))}
                </div>
              </div>
            </div>
          </CardContent>
        </Card>
      </div>
      <div className="grid grid-cols-1 md:grid-cols-2 gap-4">
        <TrendCard
          title="Peak Connections Today"
          value={data.peakConnectionsToday}
          icon={<Radio className="w-4 h-4 text-muted-foreground" />}
          description="Current active SSE connections"
        />
        <TrendCard
          title="Peak Connections This Week"
          value={data.peakConnectionsThisWeek}
          icon={<Radio className="w-4 h-4 text-muted-foreground" />}
        />
      </div>
    </div>
  );
}
