import { ExternalLink } from 'lucide-react';

export function OtherSdkContent() {
  return (
    <div className="rounded-lg border border-border bg-surface p-6 space-y-3">
      <p className="text-sm">
        Yipada is built on the{' '}
        <a
          href="https://openfeature.dev"
          target="_blank"
          rel="noopener noreferrer"
          className="text-primary hover:underline"
        >
          OpenFeature
        </a>{' '}
        standard, so you can use any OpenFeature-compatible SDK with the
        Yipada provider for your language.
      </p>
      <p className="text-sm text-muted-foreground">
        Check our documentation for the full list of supported languages,
        framework-specific guides, and advanced configuration options.
      </p>
      <a
        href="https://docs.yipada.dev/docs/sdks"
        target="_blank"
        rel="noopener noreferrer"
        className="inline-flex items-center gap-1.5 text-sm font-medium text-primary hover:underline"
      >
        Browse SDK documentation
        <ExternalLink className="w-3.5 h-3.5" />
      </a>
    </div>
  );
}
