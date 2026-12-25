import { TrendCard } from './TrendCard';
import type { GrowthMetricsSection as GrowthMetricsSectionData } from '@/api/types';
import { Building2, Users, Flag } from 'lucide-react';

interface GrowthMetricsSectionProps {
  data: GrowthMetricsSectionData;
}

export function GrowthMetricsSection({ data }: GrowthMetricsSectionProps) {
  return (
    <div className="space-y-4">
      <h2 className="text-lg font-semibold">Growth Metrics</h2>
      <div className="grid grid-cols-1 md:grid-cols-3 gap-4">
        <TrendCard
          title="New Organizations"
          value={data.newOrgsThisMonth}
          previousValue={data.newOrgsLastMonth}
          icon={<Building2 className="w-4 h-4 text-muted-foreground" />}
          description="This month"
        />
        <TrendCard
          title="New Users"
          value={data.newUsersThisMonth}
          previousValue={data.newUsersLastMonth}
          icon={<Users className="w-4 h-4 text-muted-foreground" />}
          description="This month"
        />
        <TrendCard
          title="New Flags"
          value={data.newFlagsThisMonth}
          previousValue={data.newFlagsLastMonth}
          icon={<Flag className="w-4 h-4 text-muted-foreground" />}
          description="This month"
        />
      </div>
    </div>
  );
}
