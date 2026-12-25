import { useState } from 'react';
import { Link, useLocation, useParams, useNavigate } from 'react-router-dom';
import { useQuery, useQueryClient } from '@tanstack/react-query';
import { useAuth } from '@/lib/auth-context';
import { Button } from '@/components/ui/button';
import {
  DropdownMenu,
  DropdownMenuContent,
  DropdownMenuItem,
  DropdownMenuLabel,
  DropdownMenuSeparator,
  DropdownMenuTrigger,
} from '@/components/ui/dropdown-menu';
import { Dialog, DialogContent, DialogDescription, DialogFooter, DialogHeader, DialogTitle } from '@/components/ui/dialog';
import { Input } from '@/components/ui/input';
import { Label } from '@/components/ui/label';
import { Alert, AlertDescription } from '@/components/ui/alert';
import { useToast } from '@/hooks/use-toast';
import { LogOut, User, ChevronRight, Settings, Plus, ChevronDown, FileText, Shield } from 'lucide-react';
import { Logo } from '@/components/shared/Logo';
import { getOrganization, getOrganizations, createOrganization } from '@/api/organizations';
import { getProject } from '@/api/projects';
import { ApiError } from '@/api/client';

interface BreadcrumbItem {
  label: string;
  href: string;
}

export function Header() {
  const { user, logout } = useAuth();
  const navigate = useNavigate();
  const { pathname } = useLocation();
  const { toast } = useToast();
  const queryClient = useQueryClient();
  const { orgId, projectId } = useParams();

  // Create org dialog state
  const [isCreateOpen, setIsCreateOpen] = useState(false);
  const [createName, setCreateName] = useState('');
  const [createError, setCreateError] = useState('');
  const [isCreating, setIsCreating] = useState(false);

  // Fetch all organizations for the switcher
  const { data: allOrgs = [] } = useQuery({
    queryKey: ['organizations'],
    queryFn: getOrganizations,
  });

  // Fetch current organization
  const { data: org } = useQuery({
    queryKey: ['organization', orgId],
    queryFn: () => getOrganization(Number(orgId)),
    enabled: !!orgId,
  });

  // Fetch current project
  const { data: project } = useQuery({
    queryKey: ['project', orgId, projectId],
    queryFn: () => getProject(Number(orgId), Number(projectId)),
    enabled: !!orgId && !!projectId,
  });

  const handleLogout = () => {
    void logout();
    void navigate('/login');
  };

  const handleCreateOrg = async (e: React.SubmitEvent<HTMLFormElement>) => {
    e.preventDefault();
    setCreateError('');
    setIsCreating(true);

    try {
      const newOrgId = await createOrganization({ name: createName });
      toast({
        title: 'Organization created',
        description: `${createName} has been created successfully.`,
        variant: 'success',
      });
      setIsCreateOpen(false);
      setCreateName('');
      // Refresh org list
      await queryClient.invalidateQueries({ queryKey: ['organizations'] });
      void navigate(`/orgs/${newOrgId}`);
    } catch (err) {
      if (err instanceof ApiError) {
        setCreateError(err.message);
      } else {
        setCreateError('Failed to create organization');
      }
    } finally {
      setIsCreating(false);
    }
  };

  // Always show dropdown since users can create orgs
  const showOrgDropdown = allOrgs.length > 0;

  // Build breadcrumbs
  const breadcrumbs: BreadcrumbItem[] = [];

  if (org) {
    breadcrumbs.push({
      label: org.data.name,
      href: `/orgs/${orgId}`,
    });
  }

  if (project) {
    breadcrumbs.push({
      label: project.data.name,
      href: `/orgs/${orgId}/projects/${projectId}/flags`,
    });
  }

  // Last part of the path: which section of the project or organization is open
  const section = (projectId ? pathname.split('/')[5] ?? 'flags' : orgId ? pathname.split('/')[3] : undefined)?.replaceAll('-', ' ');

  return (
    <header className="h-14 bg-card border-b border-border flex items-center justify-between px-3 sm:px-6">
      {/* Logo + Breadcrumbs */}
      <div className="flex items-center gap-3">
        {/* Logo with org switcher dropdown */}
        {showOrgDropdown ? (
          <DropdownMenu>
            <DropdownMenuTrigger asChild>
              <button className="flex items-center gap-1 hover:opacity-80 transition-opacity">
                <Logo size="sm" />
                <ChevronDown className="w-4 h-4 text-muted-foreground" />
              </button>
            </DropdownMenuTrigger>
            <DropdownMenuContent align="start" className="w-56">
              {/* Mobile-only: Show current context */}
              {(org ?? project) && (
                <>
                  <DropdownMenuLabel className="sm:hidden">Current</DropdownMenuLabel>
                  {org && (
                    <DropdownMenuItem
                      onClick={() => navigate(`/orgs/${orgId}`)}
                      className="cursor-pointer sm:hidden"
                    >
                      <ChevronRight className="w-4 h-4 text-muted-foreground" />
                      {org.data.name}
                    </DropdownMenuItem>
                  )}
                  {project && (
                    <DropdownMenuItem
                      onClick={() => navigate(`/orgs/${orgId}/projects/${projectId}/flags`)}
                      className="cursor-pointer sm:hidden pl-8"
                    >
                      <ChevronRight className="w-4 h-4 text-muted-foreground" />
                      {project.data.name}
                    </DropdownMenuItem>
                  )}
                  <DropdownMenuSeparator className="sm:hidden" />
                </>
              )}
              <DropdownMenuLabel>Organizations</DropdownMenuLabel>
              <DropdownMenuSeparator />
              {allOrgs.map((o) => (
                <DropdownMenuItem
                  key={o.id}
                  onClick={() => navigate(`/orgs/${o.id}`)}
                  className="cursor-pointer"
                >
                  {orgId && Number(orgId) === o.id && (
                    <span aria-label="Current organization" className="w-[1ch] text-primary">&gt;</span>
                  )}
                  {(!orgId || Number(orgId) !== o.id) && (
                    <span className="w-[1ch]" />
                  )}
                  {o.data.name}
                </DropdownMenuItem>
              ))}
              <DropdownMenuSeparator />
              <DropdownMenuItem
                onClick={() => { setIsCreateOpen(true); }}
                className="cursor-pointer"
              >
                <Plus className="w-4 h-4" />
                Create Organization
              </DropdownMenuItem>
            </DropdownMenuContent>
          </DropdownMenu>
        ) : (
          <Link to={orgId ? `/orgs/${orgId}` : '/'} className="hover:opacity-80 transition-opacity">
            <Logo size="sm" />
          </Link>
        )}

        {/* Path - hidden on mobile, shown in dropdown instead */}
        <nav aria-label="Breadcrumb" className="hidden sm:flex items-center min-w-0 text-sm">
          {breadcrumbs.map((crumb) => (
            <span key={crumb.href} className="flex items-center min-w-0">
              <span aria-hidden="true" className="px-1.5 text-muted-foreground/60">/</span>
              <Link to={crumb.href} className="truncate text-foreground hover:text-primary transition-colors">
                {crumb.label}
              </Link>
            </span>
          ))}
          {section && (
            <span className="flex items-center text-muted-foreground whitespace-nowrap">
              <span aria-hidden="true" className="px-1.5 text-muted-foreground/60">/</span>
              {section}
            </span>
          )}
        </nav>
      </div>

      {/* Right side */}
      <div className="flex items-center gap-2">
        {/* Docs link */}
        <a
          href="https://docs.yipada.dev"
          target="_blank"
          rel="noopener noreferrer"
          className="text-muted-foreground hover:text-foreground transition-colors p-2"
          title="Documentation"
        >
          <FileText className="w-4 h-4" />
        </a>
        {/* User dropdown */}
        <DropdownMenu>
          <DropdownMenuTrigger asChild>
            <Button variant="ghost" className="flex items-center gap-2 px-2 sm:px-3">
              <User className="w-4 h-4" />
              <span className="text-sm hidden sm:inline">
                {user?.firstName} {user?.lastName}
              </span>
            </Button>
          </DropdownMenuTrigger>
          <DropdownMenuContent align="end" className="w-56">
            <DropdownMenuLabel>
              <div className="flex flex-col">
                <span>{user?.firstName} {user?.lastName}</span>
                <span className="text-xs text-muted-foreground font-normal">{user?.email}</span>
              </div>
            </DropdownMenuLabel>
            <DropdownMenuSeparator />
            <DropdownMenuItem onClick={() => navigate('/settings')} className="cursor-pointer">
              <Settings className="w-4 h-4" />
              Settings
            </DropdownMenuItem>
            {user?.isSystemAdmin && (
              <>
                <DropdownMenuSeparator />
                <DropdownMenuItem onClick={() => navigate('/admin')} className="cursor-pointer">
                  <Shield className="w-4 h-4" />
                  System Admin
                </DropdownMenuItem>
              </>
            )}
            <DropdownMenuSeparator />
            <DropdownMenuItem onClick={handleLogout} className="text-destructive cursor-pointer">
              <LogOut className="w-4 h-4" />
              Log out
            </DropdownMenuItem>
          </DropdownMenuContent>
        </DropdownMenu>
      </div>

      {/* Create Organization Dialog */}
      <Dialog open={isCreateOpen} onOpenChange={setIsCreateOpen}>
        <DialogContent>
          <form onSubmit={handleCreateOrg}>
            <DialogHeader>
              <DialogTitle>Create Organization</DialogTitle>
              <DialogDescription>
                Add a new organization to manage projects and feature flags.
              </DialogDescription>
            </DialogHeader>
            <div className="space-y-4 py-4">
              {createError && (
                <Alert variant="destructive">
                  <AlertDescription>{createError}</AlertDescription>
                </Alert>
              )}
              <div className="space-y-2">
                <Label htmlFor="orgName">Name</Label>
                <Input
                  id="orgName"
                  placeholder="My Organization"
                  value={createName}
                  onChange={(e) => { setCreateName(e.target.value); }}
                  required
                />
              </div>
            </div>
            <DialogFooter>
              <Button type="button" variant="outline" onClick={() => { setIsCreateOpen(false); }}>
                Cancel
              </Button>
              <Button type="submit" className="bg-primary hover:bg-primary-dark" disabled={isCreating}>
                {isCreating ? 'Creating...' : 'Create'}
              </Button>
            </DialogFooter>
          </form>
        </DialogContent>
      </Dialog>
    </header>
  );
}
