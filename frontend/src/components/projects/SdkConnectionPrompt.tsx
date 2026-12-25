import { useState } from 'react';
import { useQuery } from '@tanstack/react-query';
import { Card, CardContent } from '@/components/ui/card';
import { ResponsiveTabs } from '@/components/ui/responsive-tabs';
import { getProjectTelemetry } from '@/api/telemetry';
import { getApiKeyStatus } from '@/api/api-keys';
import { getSnippets, type SdkTab } from '@/lib/sdk-snippets';
import type { Environment } from '@/api/types';
import { Code, ChevronDown, ChevronUp, ExternalLink, X } from 'lucide-react';
import { OtherSdkContent } from '@/components/shared/OtherSdkContent';
import { SdkSnippetContent } from '@/components/shared/SdkSnippetContent';

const sdkTabs = [
  { value: 'javascript', label: 'JavaScript' },
  { value: 'python', label: 'Python' },
  { value: 'go', label: 'Go' },
  { value: 'java', label: 'Java' },
  { value: 'other', label: 'Other' },
];

interface SdkConnectionPromptProps {
  orgId: number;
  projectId: number;
  environments: Environment[];
}

const DISMISS_KEY_PREFIX = 'yipada_sdk_prompt_dismissed_';
const DISMISS_DURATION_MS = 48 * 60 * 60 * 1000; // 48 hours

function isDismissed(projectId: number): boolean {
  try {
    const raw = localStorage.getItem(`${DISMISS_KEY_PREFIX}${projectId}`);
    if (!raw) return false;
    const dismissedAt = Number(raw);
    if (Date.now() - dismissedAt < DISMISS_DURATION_MS) return true;
    // Expired — clean up
    localStorage.removeItem(`${DISMISS_KEY_PREFIX}${projectId}`);
    return false;
  } catch {
    return false;
  }
}

function dismiss(projectId: number): void {
  try {
    localStorage.setItem(`${DISMISS_KEY_PREFIX}${projectId}`, String(Date.now()));
  } catch { /* ignore */ }
}

export function SdkConnectionPrompt({ orgId, projectId, environments }: SdkConnectionPromptProps) {
  const [isExpanded, setIsExpanded] = useState(false);
  const [selectedLanguage, setSelectedLanguage] = useState<SdkTab>('javascript');
  const [isDismissedLocal, setIsDismissedLocal] = useState(() => isDismissed(projectId));

  const { data: telemetry, isLoading: isTelemetryLoading } = useQuery({
    queryKey: ['telemetry', orgId, projectId],
    queryFn: () => getProjectTelemetry(orgId, projectId),
    refetchInterval: 30_000,
  });

  const firstEnv = environments[0] as Environment | undefined;

  const { data: apiKeyStatus } = useQuery({
    queryKey: ['apiKeyStatus', orgId, projectId, firstEnv?.id],
    // eslint-disable-next-line @typescript-eslint/no-non-null-assertion -- guarded by `enabled`
    queryFn: () => getApiKeyStatus(orgId, projectId, firstEnv!.id),
    enabled: isExpanded && firstEnv != null,
  });

  const handleDismiss = () => {
    dismiss(projectId);
    setIsDismissedLocal(true);
  };

  // Don't show while telemetry is still loading
  if (isTelemetryLoading) {
    return null;
  }

  // Hide when dismissed
  if (isDismissedLocal) {
    return null;
  }

  // Hide when telemetry data exists (SDK is connected)
  if (telemetry && ((telemetry.records?.length ?? 0) > 0 || (telemetry.summary?.length ?? 0) > 0)) {
    return null;
  }

  const apiKey = apiKeyStatus?.token ?? '';
  const snippets = getSnippets(apiKey, 'my-feature');

  return (
    <Card className="border-l-2 border-l-primary mb-6">
      <CardContent className="p-0 relative">
        <button
          onClick={() => setIsExpanded(!isExpanded)}
          className="w-full flex items-center justify-between p-4 pr-12 text-left hover:bg-muted/50 transition-colors"
        >
          <div className="flex items-center gap-3">
            <Code className="w-5 h-5 text-primary shrink-0" />
            <div>
              <h3 className="text-sm font-medium">Connect your SDK</h3>
              <p className="text-xs text-muted-foreground">
                Your flags are configured but no SDK requests have been received yet
              </p>
            </div>
          </div>
          <div className="flex items-center gap-2 shrink-0">
            {!isExpanded && (
              <span className="text-xs font-medium text-primary">Quick Start</span>
            )}
            {isExpanded ? (
              <ChevronUp className="w-4 h-4 text-muted-foreground" />
            ) : (
              <ChevronDown className="w-4 h-4 text-muted-foreground" />
            )}
          </div>
        </button>

        <button
          type="button"
          onClick={(e) => { e.stopPropagation(); handleDismiss(); }}
          className="absolute top-[22px] right-3 p-1 rounded-sm text-muted-foreground hover:text-foreground transition-colors"
          aria-label="Dismiss"
        >
          <X className="w-4 h-4" />
        </button>

        {isExpanded && (
          <div className="px-4 pb-4 space-y-4 border-t border-border pt-4">
            <ResponsiveTabs tabs={sdkTabs} value={selectedLanguage} onValueChange={(v) => setSelectedLanguage(v as SdkTab)} breakpoint="md">
              <div className="mt-4">
                {selectedLanguage === 'other' && <OtherSdkContent />}
                {selectedLanguage !== 'other' && (
                  <SdkSnippetContent language={selectedLanguage} snippets={snippets[selectedLanguage]} />
                )}
              </div>
            </ResponsiveTabs>

            {selectedLanguage === 'other' && apiKey && (
              <div className="rounded-lg border border-border bg-surface p-3">
                <p className="text-xs text-muted-foreground mb-1">
                  {firstEnv?.data.name ?? 'Environment'} API Key
                </p>
                <p className="text-xs font-mono break-all text-foreground">{apiKey}</p>
              </div>
            )}

            <a
              href="https://docs.yipada.dev/docs/sdks"
              target="_blank"
              rel="noopener noreferrer"
              className="inline-flex items-center gap-1.5 text-sm text-muted-foreground hover:text-foreground transition-colors"
            >
              View full SDK documentation
              <ExternalLink className="w-3.5 h-3.5" />
            </a>
          </div>
        )}
      </CardContent>
    </Card>
  );
}
