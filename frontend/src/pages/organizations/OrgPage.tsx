import { EmptyState } from '@/components/ui/empty-state';
import { useState } from 'react';
import { Link, useParams, useLocation, useNavigate } from 'react-router-dom';
import { useQuery, useQueryClient } from '@tanstack/react-query';
import { Button } from '@/components/ui/button';
import { Card, CardContent, CardDescription, CardHeader, CardTitle } from '@/components/ui/card';
import { Input } from '@/components/ui/input';
import { Label } from '@/components/ui/label';
import { ConfirmDeleteDialog } from '@/components/ui/confirm-delete-dialog';
import { Skeleton } from '@/components/ui/skeleton';
import { Alert, AlertDescription } from '@/components/ui/alert';
import { useToast } from '@/hooks/use-toast';
import { usePermissions } from '@/lib/permissions-context';
import { CreateProjectDialog } from '@/components/projects';
import { TeamPage } from './TeamPage';
import { GroupsPage } from './GroupsPage';
import { OrgAnalyticsTab } from './OrgAnalyticsTab';
import { getOrganization, updateOrganization, deleteOrganization } from '@/api/organizations';
import { getProjects } from '@/api/projects';
import { ApiError } from '@/api/client';
import { Select, SelectContent, SelectItem, SelectTrigger, SelectValue } from '@/components/ui/select';
import { FolderKanban, ArrowRight, Plus, Users, Shield, Trash2, Settings, BarChart3 } from 'lucide-react';
import { cn } from '@/lib/utils';
import { NavMark } from '@/components/layout/NavMark';

type Tab = 'projects' | 'team' | 'groups' | 'analytics' | 'settings';

const TABS: { id: Tab; label: string; path: string; icon: React.ReactNode }[] = [
  { id: 'projects', label: 'Projects', path: '', icon: <FolderKanban className="w-4 h-4" /> },
  { id: 'team', label: 'Team', path: '/team', icon: <Users className="w-4 h-4" /> },
  { id: 'groups', label: 'Groups / Permissions', path: '/groups', icon: <Shield className="w-4 h-4" /> },
  { id: 'analytics', label: 'Analytics', path: '/analytics', icon: <BarChart3 className="w-4 h-4" /> },
  { id: 'settings', label: 'Settings', path: '/settings', icon: <Settings className="w-4 h-4" /> },
];

export function OrgPage() {
  const { orgId } = useParams<{ orgId: string }>();
  const location = useLocation();
  const navigate = useNavigate();
  const { toast } = useToast();
  const queryClient = useQueryClient();
  const { can, canManageOrg, canCreateProject, canManageMembers, canManageGroups } = usePermissions();

  const [isCreateOpen, setIsCreateOpen] = useState(false);

  // Settings form state
  const [orgName, setOrgName] = useState('');
  const [isSaving, setIsSaving] = useState(false);

  // Delete dialog
  const [isDeleteOpen, setIsDeleteOpen] = useState(false);
  const [isDeleting, setIsDeleting] = useState(false);

  // Determine active tab from URL
  const getActiveTab = (): Tab => {
    if (location.pathname.includes('/team')) return 'team';
    if (location.pathname.includes('/groups')) return 'groups';
    if (location.pathname.includes('/analytics')) return 'analytics';
    if (location.pathname.includes('/settings')) return 'settings';
    return 'projects';
  };
  const activeTab = getActiveTab();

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

  // Update orgName when organization data loads
  const currentOrgName = organization?.data.name ?? '';
  if (orgName === '' && currentOrgName !== '') {
    setOrgName(currentOrgName);
  }

  const isLoading = isOrgLoading || isProjectsLoading;
  const error = orgError instanceof ApiError ? orgError.message : orgError ? 'Failed to load organization' : '';

  const refetchData = async () => {
    await queryClient.invalidateQueries({ queryKey: ['projects', orgId] });
  };

  const handleSaveSettings = async () => {
    if (!orgId || !organization) return;

    setIsSaving(true);
    try {
      await updateOrganization(Number(orgId), { name: orgName });
      await queryClient.invalidateQueries({ queryKey: ['organization', orgId] });
      toast({ title: 'Settings saved', description: 'Organization settings have been updated.', variant: 'success' });
    } catch (err) {
      toast({
        title: 'Error',
        description: err instanceof ApiError ? err.message : 'Failed to save settings',
        variant: 'destructive',
      });
    } finally {
      setIsSaving(false);
    }
  };

  const handleDelete = async () => {
    if (!orgId) return;

    setIsDeleting(true);
    try {
      await deleteOrganization(Number(orgId));
      toast({ title: 'Organization deleted', description: 'The organization has been deleted.', variant: 'success' });
      void navigate('/');
    } catch (err) {
      toast({
        title: 'Error',
        description: err instanceof ApiError ? err.message : 'Failed to delete organization',
        variant: 'destructive',
      });
    } finally {
      setIsDeleting(false);
    }
  };

  if (isLoading) {
    return (
      <div>
        <Skeleton className="h-10 w-64 mb-6" />
        <Skeleton className="h-48 w-full" />
      </div>
    );
  }

  if (error || !organization) {
    return (
      <Alert variant="destructive">
        <AlertDescription>{error || 'Organization not found'}</AlertDescription>
      </Alert>
    );
  }

  return (
    <div>
      {/* Mobile: Tab Dropdown */}
      <div className="sm:hidden mb-4">
        <Select
          value={activeTab}
          onValueChange={(value) => {
            const tab = TABS.find(t => t.id === value);
            if (tab) void navigate(`/orgs/${orgId}${tab.path}`);
          }}
        >
          <SelectTrigger className="w-full">
            <SelectValue>
              <div className="flex items-center gap-2">
                {TABS.find(t => t.id === activeTab)?.icon}
                {TABS.find(t => t.id === activeTab)?.label}
              </div>
            </SelectValue>
          </SelectTrigger>
          <SelectContent>
            {TABS.filter(tab => {
              if (tab.id === 'team' && !canManageMembers) return false;
              if (tab.id === 'groups' && !canManageGroups) return false;
              if (tab.id === 'analytics' && !can('org:analytics_read')) return false;
              if (tab.id === 'settings' && !canManageOrg) return false;
              return true;
            }).map((tab) => (
              <SelectItem key={tab.id} value={tab.id}>
                <div className="flex items-center gap-2">
                  {tab.icon}
                  {tab.label}
                </div>
              </SelectItem>
            ))}
          </SelectContent>
        </Select>
      </div>

      {/* Desktop: Tab Navigation */}
      <div className="hidden sm:block border-b border-border mb-6">
        <div className="flex gap-7">
          {TABS.filter(tab => {
            // Hide tabs based on permissions
            if (tab.id === 'team' && !canManageMembers) return false;
            if (tab.id === 'groups' && !canManageGroups) return false;
            if (tab.id === 'analytics' && !can('org:analytics_read')) return false;
            if (tab.id === 'settings' && !canManageOrg) return false;
            return true;
          }).map((tab) => (
            <Link
              key={tab.id}
              to={`/orgs/${orgId}${tab.path}`}
              className={cn(
                'pb-3 text-sm font-medium border-b-2 -mb-px transition-colors flex items-center gap-1.5 whitespace-nowrap',
                activeTab === tab.id
                  ? 'text-foreground border-primary'
                  : 'text-muted-foreground border-transparent hover:text-foreground'
              )}
            >
              <NavMark active={activeTab === tab.id} />
              {tab.label}
            </Link>
          ))}
        </div>
      </div>

      {/* Tab Content */}
      {activeTab === 'projects' && (
        <div>
          <div className="mb-6 flex items-center justify-between">
            <div>
              <h1 className="text-lg font-semibold">{organization.data.name}</h1>
            </div>
            {canCreateProject && (
              <Button className="bg-primary hover:bg-primary-dark" onClick={() => { setIsCreateOpen(true); }}>
                <Plus className="w-4 h-4" />
                New Project
              </Button>
            )}
          </div>

          {projects.length === 0 ? (
            <Card>
<EmptyState title="No projects yet">
{canCreateProject && (
                  <Button className="bg-primary hover:bg-primary-dark" onClick={() => { setIsCreateOpen(true); }}>
                    <Plus className="w-4 h-4" />
                    Create your first project
                  </Button>
                )}
</EmptyState>
</Card>
          ) : (
            <div className="grid grid-cols-1 md:grid-cols-2 lg:grid-cols-3 gap-4">
              {projects.map((project) => (
                <Link key={project.id} to={`/orgs/${orgId}/projects/${project.id}`}>
                  <Card
                    className="hover:border-ring transition-colors cursor-pointer group"
                  >
                    <CardHeader className="flex flex-row items-center gap-3 space-y-0">
                      <span
                        className="w-3 h-3 rounded-[2px] shrink-0"
                        style={{ backgroundColor: project.data.color }}
                      />
                      <CardTitle className="flex items-center justify-between text-base flex-1">
                        {project.data.name}
                        <ArrowRight className="w-4 h-4 text-muted-foreground group-hover:text-foreground transition-colors" />
                      </CardTitle>
                    </CardHeader>
                  </Card>
                </Link>
              ))}
            </div>
          )}

          {orgId && (
            <CreateProjectDialog
              orgId={orgId}
              open={isCreateOpen}
              onOpenChange={setIsCreateOpen}
              onSuccess={refetchData}
            />
          )}
        </div>
      )}

      {activeTab === 'team' && <TeamPage />}

      {activeTab === 'groups' && <GroupsPage />}

      {activeTab === 'analytics' && <OrgAnalyticsTab />}

      {activeTab === 'settings' && (
        <div className="space-y-6 max-w-2xl">
          <div className="mb-6">
            <h1 className="text-lg font-semibold">Organization Settings</h1>
            <p className="text-muted-foreground text-sm">Manage your organization configuration</p>
          </div>

          {/* General Settings */}
          <Card>
            <CardHeader>
              <CardTitle>General</CardTitle>
              <CardDescription>Update your organization details</CardDescription>
            </CardHeader>
            <CardContent className="space-y-4">
              <div className="space-y-2">
                <Label htmlFor="orgName">Organization Name</Label>
                <Input
                  id="orgName"
                  value={orgName}
                  onChange={(e) => { setOrgName(e.target.value); }}
                />
              </div>
              <Button
                className="bg-primary hover:bg-primary-dark"
                onClick={handleSaveSettings}
                disabled={isSaving}
              >
                {isSaving ? 'Saving...' : 'Save Changes'}
              </Button>
            </CardContent>
          </Card>

          {/* Danger Zone */}
          <Card className="border-destructive/50">
            <CardHeader>
              <CardTitle className="text-destructive">Danger Zone</CardTitle>
              <CardDescription>Irreversible actions for this organization</CardDescription>
            </CardHeader>
            <CardContent>
              <div className="flex flex-wrap items-center justify-between gap-3">
                <div>
                  <p className="font-mono text-sm font-medium">Delete this organization</p>
                  <p className="text-sm text-muted-foreground">
                    This will permanently delete all projects, environments, flags, and rules.
                  </p>
                </div>
                <Button variant="destructive" onClick={() => { setIsDeleteOpen(true); }}>
                  <Trash2 className="w-4 h-4" />
                  Delete Organization
                </Button>
                <ConfirmDeleteDialog
                  open={isDeleteOpen}
                  onOpenChange={setIsDeleteOpen}
                  title="Delete Organization"
                  description={`Are you sure you want to delete "${organization.data.name}"? This will delete all projects, environments, flags, and rules. This action cannot be undone.`}
                  confirmText={organization.data.name}
                  onConfirm={handleDelete}
                  isDeleting={isDeleting}
                />
              </div>
            </CardContent>
          </Card>
        </div>
      )}
    </div>
  );
}
