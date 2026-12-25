import type { DailyRequestCount } from '@/api/types';

interface SparklineProps {
  data: DailyRequestCount[];
  width?: number;
  height?: number;
  className?: string;
}

export function Sparkline({ data, width = 120, height = 32, className }: SparklineProps) {
  if (data.length === 0) {
    return (
      <svg width={width} height={height} className={className}>
        <line
          x1={0}
          y1={height / 2}
          x2={width}
          y2={height / 2}
          stroke="currentColor"
          strokeOpacity={0.2}
          strokeDasharray="4,4"
        />
      </svg>
    );
  }

  const values = data.map((d) => d.requestCount);
  const max = Math.max(...values, 1);
  const min = Math.min(...values);
  const range = max - min || 1;

  const padding = 2;
  const graphWidth = width - padding * 2;
  const graphHeight = height - padding * 2;

  const points = values.map((value, index) => {
    const x = padding + (index / (values.length - 1 || 1)) * graphWidth;
    const y = padding + graphHeight - ((value - min) / range) * graphHeight;
    return `${x},${y}`;
  });

  const pathD = `M ${points.join(' L ')}`;

  // Create area fill path
  const areaD = `${pathD} L ${padding + graphWidth},${padding + graphHeight} L ${padding},${padding + graphHeight} Z`;

  return (
    <svg width={width} height={height} className={className}>
      {/* Area fill */}
      <path d={areaD} fill="currentColor" fillOpacity={0.1} />
      {/* Line */}
      <path d={pathD} fill="none" stroke="currentColor" strokeWidth={1.5} strokeLinecap="round" strokeLinejoin="round" />
      {/* End dot */}
      {values.length > 0 && (
        <circle
          cx={padding + graphWidth}
          cy={padding + graphHeight - ((values[values.length - 1] - min) / range) * graphHeight}
          r={2}
          fill="currentColor"
        />
      )}
    </svg>
  );
}
