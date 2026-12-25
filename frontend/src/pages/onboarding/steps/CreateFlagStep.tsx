import { useState, useEffect } from 'react';
import { Button } from '@/components/ui/button';
import { Card, CardContent, CardDescription, CardHeader, CardTitle } from '@/components/ui/card';
import { Input } from '@/components/ui/input';
import { Label } from '@/components/ui/label';
import { Switch } from '@/components/ui/switch';
import { Alert, AlertDescription } from '@/components/ui/alert';
import { useOnboarding } from '@/lib/onboarding-context';
import { createFlag } from '@/api/flags';
import { updateFlagRules } from '@/api/rules';
import { ApiError } from '@/api/client';
import { Flag, Loader2, Info } from 'lucide-react';
import { nameToKey } from '@/lib/key-styles';

export function CreateFlagStep() {
  const { state, setStep, setFlag } = useOnboarding();

  // If flag was already created (e.g. page refresh mid-onboarding), skip to next step
  useEffect(() => {
    if (state.flagId) {
      setStep('sdk');
    }
  }, [state.flagId, setStep]);

  const [flagName, setFlagName] = useState('New Feature');
  const [flagKey, setFlagKey] = useState('new-feature');
  const [description, setDescription] = useState('');
  const [productionEnabled, setProductionEnabled] = useState(false);
  const [developmentEnabled, setDevelopmentEnabled] = useState(true);

  const [isSubmitting, setIsSubmitting] = useState(false);
  const [error, setError] = useState('');

  // Auto-generate key from name
  useEffect(() => {
    setFlagKey(nameToKey(flagName, 'Kebab'));
  }, [flagName]);

  const hasProduction = state.environmentIds?.production && state.environmentIds.production > 0;
  const hasDevelopment = state.environmentIds?.development && state.environmentIds.development > 0;

  const handleSubmit = async (e: React.SubmitEvent<HTMLFormElement>) => {
    e.preventDefault();
    setError('');

    if (!state.organizationId || !state.projectId) {
      setError('Missing organization or project. Please go back and complete setup.');
      return;
    }

    setIsSubmitting(true);

    try {
      // Create the flag
      const flagId = await createFlag(state.organizationId, state.projectId, {
        key: flagKey,
        name: flagName,
        description: description || undefined,
        flagValueType: 'Boolean',
      });

      setFlag(flagId, flagKey);

      // Set rules for each environment
      const orgId = state.organizationId;
      const projectId = state.projectId;

      // Update production environment rules
      if (hasProduction && state.environmentIds) {
        await updateFlagRules(orgId, projectId, flagId, state.environmentIds.production, {
          enabled: productionEnabled,
          defaultValue: 'true',
          matchRules: [],
        });
      }

      // Update development environment rules
      if (hasDevelopment && state.environmentIds) {
        await updateFlagRules(orgId, projectId, flagId, state.environmentIds.development, {
          enabled: developmentEnabled,
          defaultValue: 'true', // Default to true in dev for easier testing
          matchRules: [],
        });
      }


      // Move to next step
      setStep('sdk');
    } catch (err) {
      if (err instanceof ApiError) {
        setError(err.message);
      } else {
        setError('Something went wrong. Please try again.');
      }
    } finally {
      setIsSubmitting(false);
    }
  };

  return (
    <Card className="w-full max-w-lg mx-auto">
      <CardHeader>
        <CardTitle className="text-xl flex items-center gap-2">
          <Flag className="w-5 h-5 text-primary" />
          Create Your First Flag
        </CardTitle>
        <CardDescription>
          Feature flags let you toggle features on or off without deploying code
        </CardDescription>
      </CardHeader>
      <CardContent>
        <form onSubmit={handleSubmit} className="space-y-6">
          {error && (
            <Alert variant="destructive">
              <AlertDescription>{error}</AlertDescription>
            </Alert>
          )}

          {/* Flag name */}
          <div className="space-y-2">
            <Label htmlFor="flagName">Flag name</Label>
            <Input
              id="flagName"
              value={flagName}
              onChange={(e) => setFlagName(e.target.value)}
              placeholder="New Feature"
              required
              disabled={isSubmitting}
            />
          </div>

          {/* Flag key (auto-generated, read-only) */}
          <div className="space-y-2">
            <Label htmlFor="flagKey">Flag key</Label>
            <div className="flex items-center rounded-md border border-border bg-surface px-3 py-2">
              <code className="text-sm text-muted-foreground font-mono">{flagKey}</code>
            </div>
            <p className="text-xs text-muted-foreground">
              Auto-generated from the name &mdash; you can change it later
            </p>
          </div>

          {/* Description (optional) */}
          <div className="space-y-2">
            <Label htmlFor="description">
              Description <span className="text-muted-foreground font-normal">(optional)</span>
            </Label>
            <Input
              id="description"
              value={description}
              onChange={(e) => setDescription(e.target.value)}
              placeholder="What does this flag control?"
              disabled={isSubmitting}
            />
          </div>

          {/* Environment toggles */}
          <div className="space-y-4">
            <Label>Environment settings</Label>
            <div className="space-y-3 rounded-lg border border-border p-4 bg-surface">
              {hasDevelopment && (
                <div className="flex items-center justify-between">
                  <div className="flex items-center gap-2">
                    <span className="w-2.5 h-2.5 rounded-[2px] bg-[#5b86c0]" />
                    <span className="text-sm font-medium">Development</span>
                  </div>
                  <div className="flex items-center gap-2">
                    <span className="text-sm text-muted-foreground">
                      {developmentEnabled ? 'on' : 'off'}
                    </span>
                    <Switch
                      checked={developmentEnabled}
                      onCheckedChange={setDevelopmentEnabled}
                      disabled={isSubmitting}
                    />
                  </div>
                </div>
              )}

              {hasProduction && (
                <div className="flex items-center justify-between">
                  <div className="flex items-center gap-2">
                    <span className="w-2.5 h-2.5 rounded-[2px] bg-[#c9655a]" />
                    <span className="text-sm font-medium">Production</span>
                  </div>
                  <div className="flex items-center gap-2">
                    <span className="text-sm text-muted-foreground">
                      {productionEnabled ? 'on' : 'off'}
                    </span>
                    <Switch
                      checked={productionEnabled}
                      onCheckedChange={setProductionEnabled}
                      disabled={isSubmitting}
                    />
                  </div>
                </div>
              )}
            </div>

            {hasProduction && !productionEnabled && (
              <div className="flex items-start gap-2 text-xs text-muted-foreground">
                <Info className="w-4 h-4 mt-0.5 shrink-0" />
                <span>
                  Keeping production OFF is a safe default. You can enable it later when ready.
                </span>
              </div>
            )}
          </div>

          <Button
            type="submit"
            className="w-full bg-primary hover:bg-primary-dark"
            disabled={isSubmitting}
          >
            {isSubmitting ? (
              <>
                <Loader2 className="w-4 h-4 animate-spin" />
                Creating flag...
              </>
            ) : (
              'Continue'
            )}
          </Button>
        </form>
      </CardContent>
    </Card>
  );
}
