import { useQuery } from '@tanstack/react-query';
import { Link } from 'react-router-dom';
import { listProjectWebhooks } from '@/api/webhooks';
import { ApiError } from '@/api/client';
import { Button } from '@/components/ui/button';
import { Badge } from '@/components/ui/badge';
import { Card, CardContent, CardDescription, CardHeader, CardTitle } from '@/components/ui/card';
import { Skeleton } from '@/components/ui/skeleton';
import webhooksIcon from '@/assets/webhooks-icon.svg';

interface ProjectWebhookIntegrationCardProps {
  orgId: number;
  projectId: number;
}

export function ProjectWebhookIntegrationCard({ orgId, projectId }: ProjectWebhookIntegrationCardProps) {
  const { data, isLoading, error } = useQuery({
    queryKey: ['projectWebhooks', orgId, projectId],
    queryFn: () => listProjectWebhooks(orgId, projectId),
  });

  const count = data?.length ?? 0;
  const hasError = error instanceof ApiError;
  const helperText = hasError
    ? 'Could not load webhook count right now.'
    : null;

  return (
    <Card className="h-full">
      <CardHeader className="flex flex-col gap-4 sm:flex-row sm:items-start sm:justify-between">
        <div className="flex min-w-0 items-start gap-4">
          <img src={webhooksIcon} alt="Webhooks icon" className="h-16 w-auto shrink-0" />
          <div className="min-w-0">
            <CardTitle className="text-xl">Webhooks</CardTitle>
            <CardDescription className="mt-1">Deliver project and environment events to external endpoints.</CardDescription>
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
            <Link to={`/orgs/${orgId}/projects/${projectId}/integrations/webhooks`}>Configure</Link>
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
