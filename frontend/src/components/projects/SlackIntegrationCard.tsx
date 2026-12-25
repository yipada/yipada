import { useQuery } from '@tanstack/react-query';
import { Link } from 'react-router-dom';
import { listSlackIntegrations } from '@/api/slack';
import { ApiError } from '@/api/client';
import { Badge } from '@/components/ui/badge';
import { Button } from '@/components/ui/button';
import { Card, CardContent, CardDescription, CardHeader, CardTitle } from '@/components/ui/card';
import { Skeleton } from '@/components/ui/skeleton';

interface SlackIntegrationCardProps {
  orgId: number;
  projectId: number;
}

function SlackIcon({ className }: { className?: string }) {
  return (
    <svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 128 128" className={className}>
      <path d="M26.9 80.4a13.4 13.4 0 1 1-13.4-13.4h13.4v13.4z" fill="#E01E5A" />
      <path d="M33.6 80.4a13.4 13.4 0 1 1 26.8 0v33.6a13.4 13.4 0 1 1-26.8 0V80.4z" fill="#E01E5A" />
      <path d="M47 26.9a13.4 13.4 0 1 1 13.4-13.4v13.4H47z" fill="#36C5F0" />
      <path d="M47 33.6a13.4 13.4 0 1 1 0 26.8H13.4a13.4 13.4 0 1 1 0-26.8H47z" fill="#36C5F0" />
      <path d="M100.6 47a13.4 13.4 0 1 1 13.4 13.4h-13.4V47z" fill="#2EB67D" />
      <path d="M93.9 47a13.4 13.4 0 1 1-26.8 0V13.4a13.4 13.4 0 1 1 26.8 0V47z" fill="#2EB67D" />
      <path d="M80.5 100.6a13.4 13.4 0 1 1-13.4 13.4v-13.4h13.4z" fill="#ECB22E" />
      <path d="M80.5 93.9a13.4 13.4 0 1 1 0-26.8h33.6a13.4 13.4 0 1 1 0 26.8H80.5z" fill="#ECB22E" />
    </svg>
  );
}

export function SlackIntegrationCard({ orgId, projectId }: SlackIntegrationCardProps) {
  const { data, isLoading, error } = useQuery({
    queryKey: ['slackIntegrations', orgId, projectId],
    queryFn: () => listSlackIntegrations(orgId, projectId),
  });

  const count = data?.length ?? 0;
  const hasError = error instanceof ApiError;
  const helperText = hasError
    ? 'Could not load Slack integration count right now.'
    : null;

  return (
    <Card className="h-full">
      <CardHeader className="flex flex-col gap-4 sm:flex-row sm:items-start sm:justify-between">
        <div className="flex min-w-0 items-start gap-4">
          <SlackIcon className="h-16 w-auto shrink-0" />
          <div className="min-w-0">
            <CardTitle className="text-xl">Slack</CardTitle>
            <CardDescription className="mt-1">Post flag change notifications to Slack channels.</CardDescription>
          </div>
        </div>
        <div className="flex shrink-0 flex-col items-start gap-3 sm:items-end">
          {isLoading ? (
            <Skeleton className="h-6 w-12" />
          ) : (
            <Badge variant={count > 0 ? 'secondary' : 'outline'}>
              {count}
            </Badge>
          )}
          <Button asChild variant="outline" size="sm" className="w-fit">
            <Link to={`/orgs/${orgId}/projects/${projectId}/integrations/slack`}>Configure</Link>
          </Button>
        </div>
      </CardHeader>
      {helperText && (
        <CardContent>
          <p className="text-sm text-muted-foreground">{helperText}</p>
        </CardContent>
      )}
    </Card>
  );
}
