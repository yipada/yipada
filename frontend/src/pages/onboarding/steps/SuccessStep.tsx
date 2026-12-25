import { useNavigate } from 'react-router-dom';
import { Button } from '@/components/ui/button';
import { Card, CardContent, CardDescription, CardHeader, CardTitle } from '@/components/ui/card';
import { useOnboarding, dismissOnboarding } from '@/lib/onboarding-context';
import { CheckCircle2, Flag, Users, BookOpen, ArrowRight } from 'lucide-react';

export function SuccessStep() {
  const navigate = useNavigate();
  const { state, reset } = useOnboarding();

  const handleGoToDashboard = () => {
    dismissOnboarding();
    reset();
    // Navigate to the project flags page
    if (state.organizationId && state.projectId) {
      void navigate(`/orgs/${state.organizationId}/projects/${state.projectId}/flags`, { replace: true });
    } else {
      void navigate('/', { replace: true });
    }
  };

  const nextSteps = [
    {
      icon: Flag,
      title: 'Create targeting rules',
      description: 'Target specific users or groups with your flags',
      action: () => {
        if (state.organizationId && state.projectId && state.flagId) {
          void navigate(`/orgs/${state.organizationId}/projects/${state.projectId}/flags/${state.flagId}`);
        }
      },
    },
    {
      icon: Users,
      title: 'Invite your team',
      description: 'Collaborate with teammates on feature releases',
      action: () => {
        if (state.organizationId) {
          void navigate(`/orgs/${state.organizationId}/team`);
        }
      },
    },
    {
      icon: BookOpen,
      title: 'Read the docs',
      description: 'Learn about advanced features and best practices',
      action: () => {
        window.open('https://docs.yipada.dev', '_blank');
      },
    },
  ];

  return (
    <div className="w-full max-w-2xl mx-auto space-y-6">
      {/* Success message */}
      <Card className="text-center">
        <CardHeader className="pb-4">
          <div className="mx-auto w-12 h-12 rounded-md border border-border flex items-center justify-center mb-4">
            <CheckCircle2 className="w-5 h-5 text-primary" />
          </div>
          <CardTitle className="text-2xl">You're all set!</CardTitle>
          <CardDescription className="text-base">
            Your flag is ready. Connect your SDK when you're ready to start evaluating.
          </CardDescription>
        </CardHeader>
        <CardContent>
          <div className="rounded-lg border border-border bg-surface p-4 text-left">
            <h4 className="text-sm font-medium mb-3">What we created:</h4>
            <ul className="space-y-2 text-sm text-muted-foreground">
              <li className="flex items-center gap-2">
                <CheckCircle2 className="w-4 h-4 text-primary" />
                Organization: <span className="text-foreground font-medium">{state.organizationName}</span>
              </li>
              <li className="flex items-center gap-2">
                <CheckCircle2 className="w-4 h-4 text-primary" />
                Project: <span className="text-foreground font-medium">{state.projectName}</span>
              </li>
              <li className="flex items-center gap-2">
                <CheckCircle2 className="w-4 h-4 text-primary" />
                Flag: <span className="text-foreground font-mono">{state.flagKey}</span>
              </li>
              {state.environmentIds?.production && state.environmentIds.production > 0 && (
                <li className="flex items-center gap-2">
                  <CheckCircle2 className="w-4 h-4 text-primary" />
                  Environment: <span className="text-foreground font-medium">Production</span>
                </li>
              )}
              {state.environmentIds?.development && state.environmentIds.development > 0 && (
                <li className="flex items-center gap-2">
                  <CheckCircle2 className="w-4 h-4 text-primary" />
                  Environment: <span className="text-foreground font-medium">Development</span>
                </li>
              )}
            </ul>
          </div>
        </CardContent>
      </Card>

      {/* Next steps */}
      <Card>
        <CardHeader>
          <CardTitle className="text-lg">Next steps</CardTitle>
        </CardHeader>
        <CardContent className="space-y-3">
          {nextSteps.map((step) => (
            <button
              key={step.title}
              type="button"
              onClick={step.action}
              className="w-full flex items-center gap-4 p-4 rounded-lg border border-border bg-surface hover:bg-surface-elevated transition-colors text-left group"
            >
              <div className="w-10 h-10 rounded-lg bg-primary/10 flex items-center justify-center shrink-0">
                <step.icon className="w-5 h-5 text-primary" />
              </div>
              <div className="flex-1 min-w-0">
                <h4 className="text-sm font-medium text-foreground">{step.title}</h4>
                <p className="text-xs text-muted-foreground">{step.description}</p>
              </div>
              <ArrowRight className="w-4 h-4 text-muted-foreground group-hover:text-primary transition-colors" />
            </button>
          ))}
        </CardContent>
      </Card>

      {/* Go to Dashboard */}
      <Button
        size="lg"
        className="w-full bg-primary hover:bg-primary-dark"
        onClick={handleGoToDashboard}
      >
        Go to Dashboard
      </Button>
    </div>
  );
}
