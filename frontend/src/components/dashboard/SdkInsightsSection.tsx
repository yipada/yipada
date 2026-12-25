import { Card, CardContent, CardHeader, CardTitle } from '@/components/ui/card';
import type { SdkInsightsSection as SdkInsightsSectionData } from '@/api/types';
import { Code2, Layers } from 'lucide-react';
import { generateColorFromName } from '@/lib/color-utils';

interface SdkInsightsSectionProps {
  data: SdkInsightsSectionData;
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

export function SdkInsightsSection({ data }: SdkInsightsSectionProps) {
  const distribution = data.sdkDistribution ?? [];
  const hasData = distribution.length > 0;

  return (
    <div className="space-y-4">
      <h2 className="text-lg font-semibold">SDK Insights</h2>
      <div className="grid grid-cols-1 md:grid-cols-2 gap-4">
        <Card>
          <CardHeader className="pb-3">
            <CardTitle className="text-sm font-medium flex items-center gap-2">
              <Code2 className="w-4 h-4 text-muted-foreground" />
              SDK Distribution
            </CardTitle>
          </CardHeader>
          <CardContent>
            {!hasData ? (
              <p className="text-sm text-muted-foreground">No SDK usage data available</p>
            ) : (
              <div className="space-y-3">
                {/* Stacked bar */}
                <div className="h-2 bg-muted overflow-hidden flex">
                  {distribution.map((sdk, index) => (
                    <div
                      key={sdk.sdkName}
                      className="h-full"
                      style={{
                        width: `${sdk.percentage}%`,
                        backgroundColor: generateColorFromName(sdk.sdkName),
                        marginLeft: index > 0 ? '1px' : undefined,
                      }}
                      title={`${sdk.sdkName}: ${sdk.percentage.toFixed(1)}%`}
                    />
                  ))}
                </div>
                {/* Legend */}
                <div className="grid grid-cols-2 gap-2 text-sm">
                  {distribution.map((sdk) => (
                    <div key={sdk.sdkName} className="flex items-center gap-2">
                      <div
                        className="w-3 h-3 rounded-sm flex-shrink-0"
                        style={{ backgroundColor: generateColorFromName(sdk.sdkName) }}
                      />
                      <span className="truncate">{sdk.sdkName}</span>
                      <span className="text-muted-foreground ml-auto">
                        {sdk.percentage.toFixed(1)}%
                      </span>
                    </div>
                  ))}
                </div>
              </div>
            )}
          </CardContent>
        </Card>
        <Card>
          <CardHeader className="pb-3">
            <CardTitle className="text-sm font-medium flex items-center gap-2">
              <Layers className="w-4 h-4 text-muted-foreground" />
              SDK Details
            </CardTitle>
          </CardHeader>
          <CardContent className="space-y-4">
            <div>
              <div className="text-2xl font-semibold">{data.uniqueSdkVersionCount}</div>
              <p className="text-sm text-muted-foreground">Unique SDK versions in use</p>
            </div>
            {hasData && (
              <div className="space-y-2">
                <p className="text-xs text-muted-foreground uppercase font-medium">By Request Count</p>
                <div className="space-y-1">
                  {distribution.slice(0, 5).map((sdk) => (
                    <div key={sdk.sdkName} className="flex items-center justify-between text-sm">
                      <span className="flex items-center gap-2">
                        <div
                          className="w-2 h-2 rounded-[2px] flex-shrink-0"
                          style={{ backgroundColor: generateColorFromName(sdk.sdkName) }}
                        />
                        {sdk.sdkName}
                      </span>
                      <span className="text-muted-foreground">{formatNumber(sdk.requestCount)}</span>
                    </div>
                  ))}
                </div>
              </div>
            )}
          </CardContent>
        </Card>
      </div>
    </div>
  );
}
