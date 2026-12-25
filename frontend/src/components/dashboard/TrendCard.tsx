import { Card, CardContent, CardHeader, CardTitle } from '@/components/ui/card';
import { ArrowDown, ArrowUp, Minus } from 'lucide-react';
import { cn } from '@/lib/utils';

interface TrendCardProps {
  title: string;
  value: number;
  previousValue?: number;
  icon?: React.ReactNode;
  description?: string;
  formatValue?: (value: number) => string;
}

export function TrendCard({
  title,
  value,
  previousValue,
  icon,
  description,
  formatValue = (v) => v.toLocaleString(),
}: TrendCardProps) {
  const change = previousValue !== undefined && previousValue > 0
    ? ((value - previousValue) / previousValue) * 100
    : undefined;

  const isPositive = change !== undefined && change > 0;
  const isNegative = change !== undefined && change < 0;
  const isNeutral = change !== undefined && change === 0;

  return (
    <Card>
      <CardHeader className="flex flex-row items-center justify-between pb-2">
        <CardTitle className="text-sm font-medium text-muted-foreground">{title}</CardTitle>
        {icon}
      </CardHeader>
      <CardContent>
        <div className="flex items-baseline gap-2">
          <span className="text-2xl font-semibold">{formatValue(value)}</span>
          {change !== undefined && (
            <span
              className={cn(
                'flex items-center text-xs font-medium',
                isPositive && 'text-success',
                isNegative && 'text-destructive',
                isNeutral && 'text-muted-foreground'
              )}
            >
              {isPositive && <ArrowUp className="w-3 h-3 mr-0.5" />}
              {isNegative && <ArrowDown className="w-3 h-3 mr-0.5" />}
              {isNeutral && <Minus className="w-3 h-3 mr-0.5" />}
              {Math.abs(change).toFixed(1)}%
            </span>
          )}
        </div>
        {description && (
          <p className="text-xs text-muted-foreground mt-1">{description}</p>
        )}
      </CardContent>
    </Card>
  );
}
