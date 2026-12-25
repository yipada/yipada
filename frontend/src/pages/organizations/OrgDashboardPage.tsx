import { useState } from 'react';
import { Link, useParams } from 'react-router-dom';
import { useQuery, useQueryClient } from '@tanstack/react-query';
import { PageHeader } from '@/components/layout';
import { Button } from '@/components/ui/button';
import { Card, CardContent, CardHeader, CardTitle } from '@/components/ui/card';
import { Skeleton } from '@/components/ui/skeleton';
import { Alert, AlertDescription } from '@/components/ui/alert';
import { CreateProjectDialog } from '@/components/projects';
import { getOrganization } from '@/api/organizations';
import { getProjects } from '@/api/projects';
import { ApiError } from '@/api/client';
import { FolderKanban, ArrowRight, Plus } from 'lucide-react';

export function OrgDashboardPage() {
  const { orgId } = useParams<{ orgId: string }>();
  const queryClient = useQueryClient();
  const [isCreateOpen, setIsCreateOpen] = useState(false);

  const { data: organization, isLoading: isOrgLoading, error: orgError } = useQuery({
    queryKey: ['organization', orgId],
    queryFn: () => getOrganization(Number(orgId)),
    enabled: !!orgId,
  });

  const { data: projects = [], isLoading: isProjectsLoading } = useQuery({
    queryKey: ['projects', orgId],
    queryFn: () => getProjects(Number(orgId)),
    enabled: !!orgId,
  });

  const isLoading = isOrgLoading || isProjectsLoading;
  const error = orgError instanceof ApiError ? orgError.message : orgError ? 'Failed to load organization' : '';

  const refetchData = async () => {
    await queryClient.invalidateQueries({ queryKey: ['projects', orgId] });
  };

  if (isLoading) {
    return (
      <div>
        <div className="mb-6">
          <Skeleton className="h-8 w-48 mb-2" />
          <Skeleton className="h-4 w-32" />
        </div>
        <Skeleton className="h-48 w-full" />
      </div>
    );
  }

  if (error) {
    return (
      <Alert variant="destructive">
        <AlertDescription>{error}</AlertDescription>
      </Alert>
    );
  }

  if (!organization) {
    return (
      <Alert variant="destructive">
        <AlertDescription>Organization not found</AlertDescription>
      </Alert>
    );
  }

  return (
    <div>
      <PageHeader
        title={organization.data.name}
        actions={
          <Button className="bg-primary hover:bg-primary-dark" onClick={() => { setIsCreateOpen(true); }}>
            <Plus className="w-4 h-4" />
            New Project
          </Button>
        }
      />

      {/* Projects List */}
      <div className="mb-4 flex items-center justify-between">
        <h2 className="text-lg font-semibold">Projects</h2>
        <Link to={`/orgs/${orgId}/projects`} className="text-sm text-primary hover:underline">
          View all
        </Link>
      </div>

      {projects.length === 0 ? (
        <Card className="text-center py-8">
          <CardContent>
            <FolderKanban className="w-16 h-16 mx-auto text-primary mb-4" />
            <p className="text-muted-foreground mb-4">No projects yet</p>
            <Button className="bg-primary hover:bg-primary-dark" onClick={() => { setIsCreateOpen(true); }}>
              <Plus className="w-4 h-4" />
              Create your first project
            </Button>
          </CardContent>
        </Card>
      ) : (
        <div className="grid grid-cols-1 md:grid-cols-2 lg:grid-cols-3 gap-4">
          {projects.slice(0, 6).map((project) => (
            <Link key={project.id} to={`/orgs/${orgId}/projects/${project.id}`}>
              <Card className="hover:border-primary transition-colors cursor-pointer group">
                <CardHeader>
                  <CardTitle className="flex items-center justify-between text-base">
                    {project.data.name}
                    <ArrowRight className="w-4 h-4 text-muted-foreground group-hover:text-primary transition-colors" />
                  </CardTitle>
                </CardHeader>
              </Card>
            </Link>
          ))}
        </div>
      )}

      {/* Create Project Dialog */}
      {orgId && (
        <CreateProjectDialog
          orgId={orgId}
          open={isCreateOpen}
          onOpenChange={setIsCreateOpen}
          onSuccess={refetchData}
        />
      )}
    </div>
  );
}
