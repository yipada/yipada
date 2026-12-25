import { cn } from '@/lib/utils';

interface LogoProps {
  size?: 'sm' | 'md' | 'lg';
  className?: string;
}

// Mark height and wordmark size keep the logo's own proportions (64px mark to 76px text)
const sizes = {
  sm: { mark: 'h-[18px]', text: 'text-[21px]', gap: 'gap-[7px]' },
  md: { mark: 'h-[26px]', text: 'text-[31px]', gap: 'gap-[9px]' },
  lg: { mark: 'h-[36px]', text: 'text-[43px]', gap: 'gap-[12px]' },
};

export function Logo({ size = 'md', className }: LogoProps) {
  const s = sizes[size];

  return (
    <div className={cn('flex items-center', s.gap, className)}>
      <svg viewBox="0 0 96 56" className={cn('w-auto shrink-0', s.mark)} aria-hidden="true">
        <rect width="96" height="56" rx="28" fill="#12B76A" />
        <circle cx="68" cy="28" r="20" fill="#FFFFFF" />
        <path
          d="M63 19 L73 28 L63 37"
          fill="none"
          stroke="#12B76A"
          strokeWidth="5"
          strokeLinecap="round"
          strokeLinejoin="round"
        />
      </svg>
      <span className={cn('font-mono font-bold leading-none tracking-[-0.04em] text-foreground', s.text)}>yipada</span>
    </div>
  );
}
