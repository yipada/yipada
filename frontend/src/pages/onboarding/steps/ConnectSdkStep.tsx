import { useState, useEffect, useRef, useCallback } from 'react';
import { Button } from '@/components/ui/button';
import { Card, CardContent, CardDescription, CardHeader, CardTitle } from '@/components/ui/card';
import { ResponsiveTabs } from '@/components/ui/responsive-tabs';
import { Alert, AlertDescription } from '@/components/ui/alert';
import { Skeleton } from '@/components/ui/skeleton';
import { useOnboarding } from '@/lib/onboarding-context';
import { getApiKeyStatus } from '@/api/api-keys';
import { getProjectTelemetry } from '@/api/telemetry';
import { ApiError } from '@/api/client';
import { Code, CheckCircle2, ExternalLink, Loader2 } from 'lucide-react';
import { getSnippets, type SdkTab } from '@/lib/sdk-snippets';
import { OtherSdkContent } from '@/components/shared/OtherSdkContent';
import { SdkSnippetContent } from '@/components/shared/SdkSnippetContent';

const sdkTabs = [
  { value: 'javascript', label: 'JavaScript' },
  { value: 'python', label: 'Python' },
  { value: 'go', label: 'Go' },
  { value: 'java', label: 'Java' },
  { value: 'other', label: 'Other' },
];

type ConnectionStatus = 'waiting' | 'connected';

export function ConnectSdkStep() {
  const { state, setStep, setApiKey } = useOnboarding();

  const [selectedLanguage, setSelectedLanguage] = useState<SdkTab>('javascript');
  const [localApiKey, setLocalApiKey] = useState('');
  const [isLoading, setIsLoading] = useState(true);
  const [error, setError] = useState('');
  const [connectionStatus, setConnectionStatus] = useState<ConnectionStatus>('waiting');
  const [showSkipOption, setShowSkipOption] = useState(false);

  // Store IDs in variables to use as stable dependencies
  const orgId = state.organizationId;
  const projectId = state.projectId;
  const devEnvId = state.environmentIds?.development;

  const pollRef = useRef<ReturnType<typeof setInterval> | null>(null);
  const skipTimerRef = useRef<ReturnType<typeof setTimeout> | null>(null);

  // Fetch API key on mount
  useEffect(() => {
    if (!orgId || !projectId || !devEnvId) {
      setError('Missing required data. Please go back and complete previous steps.');
      setIsLoading(false);
      return;
    }

    const fetchOrgId = orgId;
    const fetchProjectId = projectId;
    const fetchDevEnvId = devEnvId;
    let cancelled = false;

    async function fetchApiKey() {
      try {
        const status = await getApiKeyStatus(fetchOrgId, fetchProjectId, fetchDevEnvId);
        if (!cancelled) {
          setLocalApiKey(status.token);
          setApiKey(status.token);
          setIsLoading(false);
        }
      } catch (err) {
        if (!cancelled) {
          if (err instanceof ApiError) {
            setError(err.message);
          } else {
            setError('Failed to fetch API key');
          }
          setIsLoading(false);
        }
      }
    }

    void fetchApiKey();
    return () => { cancelled = true; };
    // eslint-disable-next-line react-hooks/exhaustive-deps -- setApiKey is a stable operation but not a stable reference
  }, [orgId, projectId, devEnvId]);

  // Poll for SDK connection
  const checkTelemetry = useCallback(async () => {
    if (!orgId || !projectId) return;
    try {
      const telemetry = await getProjectTelemetry(orgId, projectId);
      if ((telemetry.records?.length ?? 0) > 0 || (telemetry.summary?.length ?? 0) > 0) {
        setConnectionStatus('connected');
      }
    } catch {
      // Silently ignore polling errors
    }
  }, [orgId, projectId]);

  useEffect(() => {
    if (isLoading || error || connectionStatus === 'connected') return;

    // Start polling (first check after delay to avoid burst with other page requests)
    pollRef.current = setInterval(() => { void checkTelemetry(); }, 5000);

    // Show skip option after 10 seconds
    skipTimerRef.current = setTimeout(() => {
      setShowSkipOption(true);
    }, 10000);

    return () => {
      if (pollRef.current) clearInterval(pollRef.current);
      if (skipTimerRef.current) clearTimeout(skipTimerRef.current);
    };
  }, [isLoading, error, connectionStatus, checkTelemetry]);

  // Stop polling when connected
  useEffect(() => {
    if (connectionStatus === 'connected' && pollRef.current) {
      clearInterval(pollRef.current);
      pollRef.current = null;
    }
  }, [connectionStatus]);

  const handleContinue = () => {
    setStep('success');
  };

  const handleSkipConnection = () => {
    setStep('success');
  };

  if (isLoading) {
    return (
      <Card className="w-full max-w-2xl mx-auto">
        <CardHeader>
          <Skeleton className="h-6 w-48" />
          <Skeleton className="h-4 w-64 mt-2" />
        </CardHeader>
        <CardContent className="space-y-4">
          <Skeleton className="h-10 w-full" />
          <Skeleton className="h-40 w-full" />
          <Skeleton className="h-40 w-full" />
        </CardContent>
      </Card>
    );
  }

  if (error) {
    return (
      <Card className="w-full max-w-2xl mx-auto">
        <CardContent className="pt-6">
          <Alert variant="destructive">
            <AlertDescription>{error}</AlertDescription>
          </Alert>
        </CardContent>
      </Card>
    );
  }

  const snippets = getSnippets(localApiKey, state.flagKey ?? 'new-feature');

  return (
    <Card className="w-full max-w-2xl mx-auto">
      <CardHeader>
        <CardTitle className="text-xl flex items-center gap-2">
          <Code className="w-5 h-5 text-primary" />
          Connect Your SDK
        </CardTitle>
        <CardDescription>
          Add Yipada to your application using the code snippets below
        </CardDescription>
      </CardHeader>
      <CardContent className="space-y-6">
        {/* Language selector */}
        <ResponsiveTabs tabs={sdkTabs} value={selectedLanguage} onValueChange={(v) => setSelectedLanguage(v as SdkTab)} breakpoint="md">
          <div className="mt-4">
            {selectedLanguage === 'other' && <OtherSdkContent />}
            {selectedLanguage !== 'other' && (
              <SdkSnippetContent language={selectedLanguage} snippets={snippets[selectedLanguage]} />
            )}
          </div>
        </ResponsiveTabs>

        {/* API Key - only on "other" tab where snippets don't include it */}
        {selectedLanguage === 'other' && (
          <div className="rounded-lg border border-border bg-surface p-4">
            <div className="flex items-start gap-3">
              <CheckCircle2 className="w-5 h-5 text-primary mt-0.5" />
              <div className="space-y-1">
                <p className="text-sm font-medium">Development API Key</p>
                <p className="text-xs text-muted-foreground font-mono break-all">
                  {localApiKey}
                </p>
                <p className="text-xs text-muted-foreground mt-2">
                  Use this key when configuring the SDK for your chosen language
                </p>
              </div>
            </div>
          </div>
        )}

        {/* Connection status */}
        {connectionStatus === 'connected' ? (
          <div className="rounded-lg border border-success/40 bg-success/10 p-4">
            <div className="flex items-center gap-3">
              <CheckCircle2 className="w-6 h-6 text-success" />
              <div>
                <p className="text-sm font-medium text-foreground">Connected!</p>
                <p className="text-xs text-success">
                  We received your first SDK request
                </p>
              </div>
            </div>
          </div>
        ) : (
          <div className="rounded-lg border border-border bg-surface p-4">
            <div className="flex items-center gap-3">
              <Loader2 className="w-5 h-5 text-muted-foreground animate-spin" />
              <div>
                <p className="text-sm font-medium">Waiting for first request...</p>
                <p className="text-xs text-muted-foreground">
                  Run the code snippet above, and we'll detect it automatically
                </p>
              </div>
            </div>
          </div>
        )}

        {/* Actions */}
        <div className="flex flex-col gap-3 pt-2">
          {connectionStatus === 'connected' ? (
            <Button
              className="w-full bg-primary hover:bg-primary-dark"
              onClick={handleContinue}
            >
              Continue
            </Button>
          ) : (
            <>
              {showSkipOption && (
                <Button
                  variant="outline"
                  className="w-full"
                  onClick={handleSkipConnection}
                >
                  Continue without connecting
                </Button>
              )}
            </>
          )}
          <a
            href="https://docs.yipada.dev/docs/sdks"
            target="_blank"
            rel="noopener noreferrer"
            className="flex items-center justify-center gap-1.5 text-sm text-muted-foreground hover:text-foreground transition-colors"
          >
            View full SDK documentation
            <ExternalLink className="w-3.5 h-3.5" />
          </a>
        </div>
      </CardContent>
    </Card>
  );
}
