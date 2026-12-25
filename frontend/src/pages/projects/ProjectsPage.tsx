import { useState } from 'react';
import { Link, useParams } from 'react-router-dom';
import { useQuery, useQueryClient } from '@tanstack/react-query';
import { PageHeader } from '@/components/layout';
import { Button } from '@/components/ui/button';
import { Card, CardContent } from '@/components/ui/card';
import { Table, TableBody, TableCell, TableHead, TableHeader, TableRow } from '@/components/ui/table';
import { Skeleton } from '@/components/ui/skeleton';
import { Alert, AlertDescription } from '@/components/ui/alert';
import { CreateProjectDialog } from '@/components/projects';
import { getProjects } from '@/api/projects';
import { getOrganization } from '@/api/organizations';
import { ApiError } from '@/api/client';
import { Plus, FolderKanban } from 'lucide-react';

export function ProjectsPage() {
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
  const error = orgError instanceof ApiError ? orgError.message : orgError ? 'Failed to load projects' : '';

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
        <Card>
          <CardContent className="p-0">
            <Table>
              <TableHeader>
                <TableRow>
                  <TableHead>Name</TableHead>
                  <TableHead>Key</TableHead>
                </TableRow>
              </TableHeader>
              <TableBody>
                {[1, 2, 3].map((i) => (
                  <TableRow key={i}>
                    <TableCell><Skeleton className="h-4 w-32" /></TableCell>
                    <TableCell><Skeleton className="h-4 w-24" /></TableCell>
                  </TableRow>
                ))}
              </TableBody>
            </Table>
          </CardContent>
        </Card>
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

  return (
    <div>
      <PageHeader
        title="Projects"
        description={organization ? `Projects in ${organization.data.name}` : 'Manage your projects'}
        actions={
          <Button className="bg-primary hover:bg-primary-dark" onClick={() => { setIsCreateOpen(true); }}>
            <Plus className="w-4 h-4" />
            New Project
          </Button>
        }
      />

      {projects.length === 0 ? (
        <Card className="text-center py-12">
          <CardContent>
            <FolderKanban className="w-16 h-16 mx-auto text-primary mb-4" />
            <h3 className="text-lg font-medium text-foreground mb-2">No projects yet</h3>
            <p className="text-muted-foreground mb-4">
              Create your first project to start managing feature flags.
            </p>
            <Button className="bg-primary hover:bg-primary-dark" onClick={() => { setIsCreateOpen(true); }}>
              <Plus className="w-4 h-4" />
              Create Project
            </Button>
          </CardContent>
        </Card>
      ) : (
        <Card>
          <CardContent className="p-0">
            <Table>
              <TableHeader>
                <TableRow>
                  <TableHead>Name</TableHead>
                </TableRow>
              </TableHeader>
              <TableBody>
                {projects.map((project) => (
                  <TableRow key={project.id} className="cursor-pointer hover:bg-muted/50">
                    <TableCell>
                      <Link
                        to={`/orgs/${orgId}/projects/${project.id}`}
                        className="text-foreground hover:text-primary font-medium"
                      >
                        {project.data.name}
                      </Link>
                    </TableCell>
                  </TableRow>
                ))}
              </TableBody>
            </Table>
          </CardContent>
        </Card>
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
