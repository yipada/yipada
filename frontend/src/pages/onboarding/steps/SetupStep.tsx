import { useState, useEffect } from 'react';
import { Button } from '@/components/ui/button';
import { Card, CardContent, CardDescription, CardHeader, CardTitle } from '@/components/ui/card';
import { Input } from '@/components/ui/input';
import { Label } from '@/components/ui/label';
import { Alert, AlertDescription } from '@/components/ui/alert';
import { useOnboarding } from '@/lib/onboarding-context';
import { useAuth } from '@/lib/auth-context';
import { createOrganization } from '@/api/organizations';
import { createProject } from '@/api/projects';
import { createEnvironment } from '@/api/environments';
import { ApiError } from '@/api/client';
import { generateColorFromName } from '@/lib/color-utils';
import { Building2, FolderKanban, Layers, Loader2, Clock, Zap } from 'lucide-react';

export function SetupStep() {
  const { user } = useAuth();
  const { state, setStep, setOrganization, setProject, setEnvironments } = useOnboarding();

  // If org was already created (e.g. page refresh mid-onboarding), skip to next step
  useEffect(() => {
    if (state.organizationId) {
      setStep('flag');
    }
  }, [state.organizationId, setStep]);

  // Form state with smart defaults
  const defaultOrgName = user?.firstName ? `${user.firstName}'s Organization` : 'My Organization';
  const [orgName, setOrgName] = useState(defaultOrgName);
  const [projectName, setProjectName] = useState('My App');

  const [isSubmitting, setIsSubmitting] = useState(false);
  const [error, setError] = useState('');

  const handleSubmit = async (e: React.SubmitEvent<HTMLFormElement>) => {
    e.preventDefault();
    setError('');
    setIsSubmitting(true);

    try {
      // Step 1: Create organization
      const orgId = await createOrganization({ name: orgName });
      setOrganization(orgId, orgName);

      // Step 2: Create project
      const projectColor = generateColorFromName(projectName);
      const projectId = await createProject(orgId, { name: projectName, color: projectColor, flagKeyStyle: 'Kebab' });
      setProject(projectId, projectName);

      // Step 3: Always create both environments
      const envIds: { production: number; development: number } = {
        production: 0,
        development: 0,
      };

      envIds.development = await createEnvironment(orgId, projectId, {
        name: 'Development',
        color: '#5b86c0',
        sortOrder: 0,
      });

      envIds.production = await createEnvironment(orgId, projectId, {
        name: 'Production',
        color: '#c9655a',
        sortOrder: 1,
      });

      setEnvironments(envIds);

      // Move to next step
      setStep('flag');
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
        <div className="flex items-center justify-center gap-6 text-sm text-muted-foreground mb-4">
          <div className="flex items-center gap-2">
            <Clock className="w-4 h-4 text-primary" />
            <span>~2 minutes</span>
          </div>
          <div className="flex items-center gap-2">
            <Zap className="w-4 h-4 text-primary" />
            <span>3 steps</span>
          </div>
        </div>
        <CardTitle className="text-xl">Let's get your first feature flag working</CardTitle>
        <CardDescription>
          We'll create your organization, project, and environments in one go
        </CardDescription>
      </CardHeader>
      <CardContent>
        <form onSubmit={handleSubmit} className="space-y-6">
          {error && (
            <Alert variant="destructive">
              <AlertDescription>{error}</AlertDescription>
            </Alert>
          )}

          {/* Organization */}
          <div className="space-y-2">
            <Label htmlFor="orgName" className="flex items-center gap-2">
              <Building2 className="w-4 h-4 text-muted-foreground" />
              Organization name
            </Label>
            <Input
              id="orgName"
              value={orgName}
              onChange={(e) => setOrgName(e.target.value)}
              placeholder="My Organization"
              required
              disabled={isSubmitting}
            />
            <p className="text-xs text-muted-foreground">
              Your company or team name
            </p>
          </div>

          {/* Project */}
          <div className="space-y-2">
            <Label htmlFor="projectName" className="flex items-center gap-2">
              <FolderKanban className="w-4 h-4 text-muted-foreground" />
              Project name
            </Label>
            <Input
              id="projectName"
              value={projectName}
              onChange={(e) => setProjectName(e.target.value)}
              placeholder="My App"
              required
              disabled={isSubmitting}
            />
            <p className="text-xs text-muted-foreground">
              Your application or service name
            </p>
          </div>

          {/* Environments (read-only preview) */}
          <div className="space-y-3">
            <Label className="flex items-center gap-2">
              <Layers className="w-4 h-4 text-muted-foreground" />
              Environments
            </Label>
            <div className="rounded-lg border border-border bg-surface p-4 space-y-2">
              <div className="flex items-center gap-2 text-sm">
                <span className="w-2.5 h-2.5 rounded-[2px] bg-[#5b86c0]" />
                <span>Development</span>
              </div>
              <div className="flex items-center gap-2 text-sm">
                <span className="w-2.5 h-2.5 rounded-[2px] bg-[#c9655a]" />
                <span>Production</span>
              </div>
            </div>
            <p className="text-xs text-muted-foreground">
              You can change the environments later
            </p>
          </div>

          <Button
            type="submit"
            className="w-full bg-primary hover:bg-primary-dark"
            disabled={isSubmitting}
          >
            {isSubmitting ? (
              <>
                <Loader2 className="w-4 h-4 animate-spin" />
                Setting up...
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
