import { Card, CardContent, CardHeader, CardTitle } from '@/components/ui/card';
import type { TopListsSection as TopListsSectionData } from '@/api/types';

interface TopListsSectionProps {
  data: TopListsSectionData;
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

export function TopListsSection({ data }: TopListsSectionProps) {
  const topOrgs = data.topOrgsByRequests ?? [];
  const topProjects = data.topProjectsByRequests ?? [];
  const hasData = topOrgs.length > 0 || topProjects.length > 0;

  if (!hasData) {
    return null;
  }

  const maxOrgRequests = Math.max(...topOrgs.map((o) => o.requestCount), 1);
  const maxProjectRequests = Math.max(...topProjects.map((p) => p.requestCount), 1);

  return (
    <div className="space-y-4">
      <h2 className="text-lg font-semibold">Top Lists</h2>
      <div className="grid grid-cols-1 md:grid-cols-2 gap-4">
        <Card>
          <CardHeader className="pb-3">
            <CardTitle className="text-sm font-medium">Top Organizations by Requests</CardTitle>
          </CardHeader>
          <CardContent>
            {topOrgs.length === 0 ? (
              <p className="text-sm text-muted-foreground">No data available</p>
            ) : (
              <div className="space-y-3">
                {topOrgs.map((org) => (
                  <div key={org.organizationId} className="space-y-1">
                    <div className="flex items-center justify-between text-sm">
                      <span className="font-medium truncate pr-2">{org.organizationName}</span>
                      <span className="text-muted-foreground flex-shrink-0">
                        {formatNumber(org.requestCount)}
                      </span>
                    </div>
                    <div className="h-1.5 bg-muted overflow-hidden">
                      <div
                        className="h-full bg-chart-1 transition-all"
                        style={{
                          width: `${(org.requestCount / maxOrgRequests) * 100}%`,
                        }}
                      />
                    </div>
                  </div>
                ))}
              </div>
            )}
          </CardContent>
        </Card>
        <Card>
          <CardHeader className="pb-3">
            <CardTitle className="text-sm font-medium">Top Projects by Requests</CardTitle>
          </CardHeader>
          <CardContent>
            {topProjects.length === 0 ? (
              <p className="text-sm text-muted-foreground">No data available</p>
            ) : (
              <div className="space-y-3">
                {topProjects.map((project) => (
                  <div key={project.projectId} className="space-y-1">
                    <div className="flex items-center justify-between text-sm">
                      <div className="flex-1 min-w-0 pr-2">
                        <span className="font-medium truncate block">{project.projectName}</span>
                        <span className="text-xs text-muted-foreground truncate block">
                          {project.organizationName}
                        </span>
                      </div>
                      <span className="text-muted-foreground flex-shrink-0">
                        {formatNumber(project.requestCount)}
                      </span>
                    </div>
                    <div className="h-1.5 bg-muted overflow-hidden">
                      <div
                        className="h-full bg-chart-1 transition-all"
                        style={{
                          width: `${(project.requestCount / maxProjectRequests) * 100}%`,
                        }}
                      />
                    </div>
                  </div>
                ))}
              </div>
            )}
          </CardContent>
        </Card>
      </div>
    </div>
  );
}
