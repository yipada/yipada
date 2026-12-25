import Link from 'next/link';

export function DocsLogo() {
  return (
    <Link href="/" className="flex items-center gap-[9px]" aria-label="Yipada docs">
      <svg viewBox="0 0 96 56" className="h-[22px] w-auto shrink-0" aria-hidden="true">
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
      <span className="font-mono font-bold leading-none tracking-[-0.04em] text-[26px] text-fd-foreground">yipada</span>
      <span className="text-sm text-fd-muted-foreground">/ docs</span>
    </Link>
  );
}
