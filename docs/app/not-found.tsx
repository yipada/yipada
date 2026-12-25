import Link from 'next/link';

export default function NotFound() {
  return (
    <div className="min-h-screen bg-fd-background flex items-center justify-center px-6">
      <div className="max-w-lg w-full rounded-lg border border-fd-border bg-fd-card p-8 font-mono">
        <p className="text-sm text-fd-muted-foreground mb-4">
          <span className="text-fd-primary">&gt;</span> GET page <span className="text-fd-error">404</span>
        </p>
        <h1 className="text-2xl font-bold text-fd-foreground mb-3">Flag not found</h1>
        <p className="font-sans text-fd-muted-foreground mb-8">
          This page doesn&apos;t exist, and there&apos;s no feature flag to bring it back.
        </p>
        <Link
          href="/docs"
          className="inline-flex items-center h-10 px-4 rounded-md text-sm font-medium bg-brand-signal text-brand-ink hover:bg-brand-signal-light transition-colors focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-fd-ring focus-visible:ring-offset-2 focus-visible:ring-offset-fd-card"
        >
          Return to docs
        </Link>
      </div>
    </div>
  );
}
