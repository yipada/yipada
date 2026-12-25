import { COLOR_OPTIONS } from '@/lib/color-utils';
import { useState } from 'react';
import { useParams } from 'react-router-dom';
import { useQuery, useQueryClient } from '@tanstack/react-query';
import { PageHeader } from '@/components/layout';
import { Button } from '@/components/ui/button';
import { Card, CardContent } from '@/components/ui/card';
import { Dialog, DialogContent, DialogDescription, DialogFooter, DialogHeader, DialogTitle, DialogTrigger } from '@/components/ui/dialog';
import { Input } from '@/components/ui/input';
import { Label } from '@/components/ui/label';
import { Select, SelectContent, SelectItem, SelectTrigger, SelectValue } from '@/components/ui/select';
import { Table, TableBody, TableCell, TableHead, TableHeader, TableRow } from '@/components/ui/table';
import { Skeleton } from '@/components/ui/skeleton';
import { Alert, AlertDescription } from '@/components/ui/alert';
import { useToast } from '@/hooks/use-toast';
import { getProject } from '@/api/projects';
import { getEnvironments, createEnvironment } from '@/api/environments';
import { ApiError } from '@/api/client';
import { Plus } from 'lucide-react';
import { EmptyState } from '@/components/ui/empty-state';

export function EnvironmentsPage() {
  const { orgId, projectId } = useParams<{ orgId: string; projectId: string }>();
  const { toast } = useToast();
  const queryClient = useQueryClient();

  // Create environment dialog
  const [isDialogOpen, setIsDialogOpen] = useState(false);
  const [envName, setEnvName] = useState('');
  const [envDescription, setEnvDescription] = useState('');
  const [envColor, setEnvColor] = useState(COLOR_OPTIONS[0].value);
  const [envError, setEnvError] = useState('');
  const [isCreating, setIsCreating] = useState(false);

  const { data: project, isLoading: isProjectLoading, error: projectError } = useQuery({
    queryKey: ['project', orgId, projectId],
    queryFn: () => getProject(Number(orgId), Number(projectId)),
    enabled: !!orgId && !!projectId,
  });

  const { data: environments = [], isLoading: isEnvsLoading } = useQuery({
    queryKey: ['environments', orgId, projectId],
    queryFn: () => getEnvironments(Number(orgId), Number(projectId)),
    enabled: !!orgId && !!projectId,
  });

  const isLoading = isProjectLoading || isEnvsLoading;
  const error = projectError instanceof ApiError ? projectError.message : projectError ? 'Failed to load environments' : '';

  const resetForm = () => {
    setEnvName('');
    setEnvDescription('');
    setEnvColor(COLOR_OPTIONS[0].value);
    setEnvError('');
  };

  const handleCreate = async (e: React.SubmitEvent<HTMLFormElement>) => {
    e.preventDefault();
    if (!orgId || !projectId) return;

    setEnvError('');
    setIsCreating(true);

    try {
      await createEnvironment(Number(orgId), Number(projectId), {
        name: envName,
        description: envDescription || undefined,
        color: envColor,
        sortOrder: 0,
      });
      toast({ title: 'Environment created', description: `${envName} has been created.`, variant: 'success' });
      setIsDialogOpen(false);
      resetForm();
      void queryClient.invalidateQueries({ queryKey: ['environments', orgId, projectId] });
    } catch (err) {
      setEnvError(err instanceof ApiError ? err.message : 'Failed to create environment');
    } finally {
      setIsCreating(false);
    }
  };

  if (isLoading) {
    return (
      <div>
        <div className="mb-6">
          <Skeleton className="h-8 w-48 mb-2" />
          <Skeleton className="h-4 w-32" />
        </div>
        <Skeleton className="h-64 w-full" />
      </div>
    );
  }

  if (error || !project) {
    return (
      <Alert variant="destructive">
        <AlertDescription>{error || 'Project not found'}</AlertDescription>
      </Alert>
    );
  }

  return (
    <div>
      <PageHeader
        title="Environments"
        description={`Deployment environments for ${project.data.name}`}
        actions={
          <Dialog open={isDialogOpen} onOpenChange={(open) => {
            setIsDialogOpen(open);
            if (!open) resetForm();
          }}>
            <DialogTrigger asChild>
              <Button className="bg-primary hover:bg-primary-dark">
                <Plus className="w-4 h-4" />
                New Environment
              </Button>
            </DialogTrigger>
            <DialogContent>
              <form onSubmit={handleCreate}>
                <DialogHeader>
                  <DialogTitle>Create Environment</DialogTitle>
                  <DialogDescription>
                    Add a new environment like development, staging, or production.
                  </DialogDescription>
                </DialogHeader>
                <div className="space-y-4 py-4">
                  {envError && (
                    <Alert variant="destructive">
                      <AlertDescription>{envError}</AlertDescription>
                    </Alert>
                  )}
                  <div className="space-y-2">
                    <Label htmlFor="envName">Name</Label>
                    <Input
                      id="envName"
                      placeholder="Production"
                      value={envName}
                      onChange={(e) => { setEnvName(e.target.value); }}
                      required
                    />
                  </div>
                  <div className="space-y-2">
                    <Label htmlFor="envDescription">Description (optional)</Label>
                    <Input
                      id="envDescription"
                      placeholder="Production environment for live users"
                      value={envDescription}
                      onChange={(e) => { setEnvDescription(e.target.value); }}
                    />
                  </div>
                  <div className="space-y-2">
                    <Label>Color</Label>
                    <Select value={envColor} onValueChange={setEnvColor}>
                      <SelectTrigger>
                        <SelectValue>
                          <div className="flex items-center gap-2">
                            <div
                              className="w-4 h-4 rounded-[2px]"
                              style={{ backgroundColor: envColor }}
                            />
                            {COLOR_OPTIONS.find(c => c.value === envColor)?.label}
                          </div>
                        </SelectValue>
                      </SelectTrigger>
                      <SelectContent>
                        {COLOR_OPTIONS.map((color) => (
                          <SelectItem key={color.value} value={color.value}>
                            <div className="flex items-center gap-2">
                              <div
                                className="w-4 h-4 rounded-[2px]"
                                style={{ backgroundColor: color.value }}
                              />
                              {color.label}
                            </div>
                          </SelectItem>
                        ))}
                      </SelectContent>
                    </Select>
                  </div>
                </div>
                <DialogFooter>
                  <Button type="button" variant="outline" onClick={() => { setIsDialogOpen(false); }}>
                    Cancel
                  </Button>
                  <Button type="submit" className="bg-primary hover:bg-primary-dark" disabled={isCreating}>
                    {isCreating ? 'Creating...' : 'Create'}
                  </Button>
                </DialogFooter>
              </form>
            </DialogContent>
          </Dialog>
        }
      />

      {environments.length === 0 ? (
        <Card>
          <CardContent className="p-0">
            <EmptyState
              title="No environments yet"
              description="Create environments like development, staging, and production to configure flag rules."
            >
              <Button className="bg-primary hover:bg-primary-dark" onClick={() => { setIsDialogOpen(true); }}>
                <Plus className="w-4 h-4" />
                Create Environment
              </Button>
            </EmptyState>
          </CardContent>
        </Card>
      ) : (
        <Card>
          <CardContent className="p-0">
            <Table>
              <TableHeader>
                <TableRow>
                  <TableHead className="w-12"></TableHead>
                  <TableHead>Name</TableHead>
                  <TableHead>Description</TableHead>
                </TableRow>
              </TableHeader>
              <TableBody>
                {environments.map((env) => (
                  <TableRow key={env.id}>
                    <TableCell>
                      <div
                        className="w-4 h-4 rounded-[2px]"
                        style={{ backgroundColor: env.data.color }}
                        title={env.data.name}
                      />
                    </TableCell>
                    <TableCell className="font-medium">{env.data.name}</TableCell>
                    <TableCell className="text-muted-foreground">
                      {env.data.description ?? '—'}
                    </TableCell>
                  </TableRow>
                ))}
              </TableBody>
            </Table>
          </CardContent>
        </Card>
      )}
    </div>
  );
}
