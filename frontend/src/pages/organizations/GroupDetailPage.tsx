import { EmptyState } from '@/components/ui/empty-state';
import { useState, useEffect, useMemo, useRef } from 'react';
import { Link, useParams, useSearchParams } from 'react-router-dom';
import { useQuery, useQueryClient } from '@tanstack/react-query';
import { usePermissions } from '@/lib/permissions-context';
import { Button } from '@/components/ui/button';
import { Card, CardContent, CardHeader, CardTitle, CardDescription } from '@/components/ui/card';
import { Table, TableBody, TableCell, TableHead, TableHeader, TableRow } from '@/components/ui/table';
import { Badge } from '@/components/ui/badge';
import { Dialog, DialogContent, DialogDescription, DialogFooter, DialogHeader, DialogTitle, DialogTrigger } from '@/components/ui/dialog';
import { Input } from '@/components/ui/input';
import { Label } from '@/components/ui/label';
import { Checkbox } from '@/components/ui/checkbox';
import { Skeleton } from '@/components/ui/skeleton';
import { Alert, AlertDescription } from '@/components/ui/alert';
import { useToast } from '@/hooks/use-toast';
import { getGroup, updateGroup, getGroupMembers, addGroupMembers, removeGroupMember, getGroupPermissions, updateGroupPermissions } from '@/api/groups';
import { getOrgMembers } from '@/api/organizations';
import { getProjects } from '@/api/projects';
import { getEnvironments } from '@/api/environments';
import { ApiError } from '@/api/client';
import type { Group, GroupMember, GroupPermission, GroupPermissionEntry, OrgMemberInfo, Project, Environment, PaginatedGroupMembersResponse } from '@/api/types';
import { Users, Shield, UserPlus, Trash2, Edit2, ArrowLeft, Building2, FolderKanban, Search, Check, ChevronLeft, ChevronRight } from 'lucide-react';
import { cn } from '@/lib/utils';

type SubTab = 'members' | 'permissions';

const MEMBER_PAGE_SIZE = 15;

// Individual permission actions matching backend Action enum
interface PermissionAction {
  key: string;
  displayName: string;
  description: string;
}

// Organization-level actions
const ORG_ACTIONS: PermissionAction[] = [
  { key: 'org:read', displayName: 'View Organization', description: 'View organization details' },
  { key: 'org:manage', displayName: 'Manage Organization', description: 'Update and delete organization' },
  { key: 'org:member_manage', displayName: 'Manage Members', description: 'Invite, remove, and manage member groups' },
  { key: 'org:project_create', displayName: 'Create Projects', description: 'Create new projects' },
  { key: 'org:analytics_read', displayName: 'View Analytics', description: 'View organization usage analytics and SDK insights' },
];

// Project-level actions
const PROJECT_ACTIONS: PermissionAction[] = [
  { key: 'project:read', displayName: 'View Project', description: 'View project, flags, segments, environments, rules, and API keys' },
  { key: 'project:manage', displayName: 'Manage Project', description: 'Update and delete project' },
  { key: 'project:env_create', displayName: 'Create Environments', description: 'Create new environments' },
  { key: 'project:flag_manage', displayName: 'Manage Flags', description: 'Create, update, and delete flags' },
  { key: 'project:segment_manage', displayName: 'Manage Segments', description: 'Create, update, and delete segments' },
  { key: 'project:audit_log_read', displayName: 'View Audit Log', description: 'View audit log entries' },
];

// Environment-level actions
const ENV_ACTIONS: PermissionAction[] = [
  { key: 'env:manage', displayName: 'Manage Environment', description: 'Update and delete environment' },
  { key: 'env:flag_rule_manage', displayName: 'Manage Flag Rules', description: 'Update flag rules and toggle flags' },
  { key: 'env:api_key_manage', displayName: 'Manage API Keys', description: 'Create and revoke API keys' },
];

export function GroupDetailPage() {
  const { orgId, groupId } = useParams<{ orgId: string; groupId: string }>();
  const [searchParams, setSearchParams] = useSearchParams();
  const { canManageGroups } = usePermissions();
  const { toast } = useToast();

  const activeTab: SubTab = (searchParams.get('tab') as SubTab | null) ?? 'members';

  // Member search & pagination
  const [searchInput, setSearchInput] = useState('');
  const [memberSearch, setMemberSearch] = useState('');
  const [memberPage, setMemberPage] = useState(0);

  // Debounce search input
  useEffect(() => {
    const timer = setTimeout(() => {
      setMemberSearch(searchInput);
      setMemberPage(0);
    }, 300);
    return () => clearTimeout(timer);
  }, [searchInput]);

  // Group data
  const [group, setGroup] = useState<Group | null>(null);
  const [permissions, setPermissions] = useState<GroupPermission[]>([]);

  // Available data for selects
  const [orgMembers, setOrgMembers] = useState<OrgMemberInfo[]>([]);
  const [projects, setProjects] = useState<Project[]>([]);
  const [environments, setEnvironments] = useState<Record<number, Environment[]>>({});

  // Edit group dialog
  const [isEditOpen, setIsEditOpen] = useState(false);
  const [editName, setEditName] = useState('');
  const [editDescription, setEditDescription] = useState('');
  const [isSaving, setIsSaving] = useState(false);

  // Add member dialog
  const [isAddMemberOpen, setIsAddMemberOpen] = useState(false);
  const [selectedUserIds, setSelectedUserIds] = useState<Set<number>>(() => new Set());
  const [memberSearchQuery, setMemberSearchQuery] = useState('');
  const [isAddingMember, setIsAddingMember] = useState(false);

  // Remove member dialog
  const [memberToRemove, setMemberToRemove] = useState<GroupMember | null>(null);
  const [isRemovingMember, setIsRemovingMember] = useState(false);

  // Permissions state
  const [selectedProjectId, setSelectedProjectId] = useState<number | null>(null);
  const [selectedEnvId, setSelectedEnvId] = useState<number | null>(null);
  const [isSavingPermissions, setIsSavingPermissions] = useState(false);

  // Track enabled actions locally for UI
  // Key format: "scope:action" for org, "scope:projectId:action" for project, "scope:projectId:envId:action" for env
  const [enabledActions, setEnabledActions] = useState<Set<string>>(() => new Set());

  // Track if initial project selection has been done (to avoid re-selecting when user clicks "All Projects")
  const hasInitializedProjectRef = useRef(false);
  // Track if initial environment selection has been done (to avoid re-selecting when user clicks "All Environments")
  const hasInitializedEnvRef = useRef(false);

  const queryClient = useQueryClient();

  // Fetch group data
  const { data: groupData, isLoading: isGroupLoading, error: groupError } = useQuery({
    queryKey: ['group', orgId, groupId],
    queryFn: () => getGroup(Number(orgId), Number(groupId)),
    enabled: !!orgId && !!groupId,
  });

  // Fetch group members (paginated)
  const { data: membersData, isLoading: isMembersLoading } = useQuery({
    queryKey: ['groupMembers', orgId, groupId, memberSearch, memberPage],
    queryFn: () => getGroupMembers(Number(orgId), Number(groupId), {
      search: memberSearch || undefined,
      limit: MEMBER_PAGE_SIZE,
      offset: memberPage * MEMBER_PAGE_SIZE,
    }),
    enabled: !!orgId && !!groupId,
    placeholderData: (prev: PaginatedGroupMembersResponse | undefined) => prev,
  });
  const members = membersData?.items ?? [];
  const totalMembers = membersData?.total ?? 0;
  const totalMemberPages = Math.ceil(totalMembers / MEMBER_PAGE_SIZE);

  // Fetch group permissions
  const { data: permissionsData = [] } = useQuery({
    queryKey: ['groupPermissions', orgId, groupId],
    queryFn: () => getGroupPermissions(Number(orgId), Number(groupId)),
    enabled: !!orgId && !!groupId,
  });

  // Fetch org members (all, for add-member dialog)
  const { data: orgMembersResponse } = useQuery({
    queryKey: ['orgMembers', orgId],
    queryFn: () => getOrgMembers(Number(orgId), { limit: 1000 }),
    enabled: !!orgId,
  });
  // Fetch projects
  const { data: projectsData = [] } = useQuery({
    queryKey: ['projects', orgId],
    queryFn: () => getProjects(Number(orgId)),
    enabled: !!orgId,
  });

  // Update local state from query data
  useEffect(() => {
    if (groupData && !group) {
      setGroup(groupData);
      setEditName(groupData.name);
      setEditDescription(groupData.description ?? '');
    }
  }, [groupData, group]);

  useEffect(() => {
    if (permissionsData.length > 0 || permissions.length > 0) {
      setPermissions(permissionsData);
    }
  }, [permissionsData, permissions.length]);

  useEffect(() => {
    const items = orgMembersResponse?.items ?? [];
    if (items.length > 0) {
      setOrgMembers(items);
    }
  }, [orgMembersResponse]);

  useEffect(() => {
    if (projectsData.length > 0) {
      setProjects(projectsData);
      // Auto-select first project if available (only on initial load)
      if (!hasInitializedProjectRef.current) {
        setSelectedProjectId(projectsData[0].id);
        hasInitializedProjectRef.current = true;
      }
    }
  }, [projectsData]);

  // Reset environment initialization when project changes (so first env is auto-selected for new project)
  useEffect(() => {
    hasInitializedEnvRef.current = false;
  }, [selectedProjectId]);

  // Fetch environments when project changes
  const { data: envsForProject } = useQuery({
    queryKey: ['environments', orgId, selectedProjectId],
    queryFn: () => getEnvironments(Number(orgId), selectedProjectId ?? 0),
    enabled: !!orgId && !!selectedProjectId,
  });

  useEffect(() => {
    if (envsForProject && selectedProjectId) {
      setEnvironments(prev => ({ ...prev, [selectedProjectId]: envsForProject }));
      // Auto-select first environment only on initial load per project
      if (envsForProject.length > 0 && !hasInitializedEnvRef.current) {
        setSelectedEnvId(envsForProject[0].id);
        hasInitializedEnvRef.current = true;
      }
    }
  }, [envsForProject, selectedProjectId]);

  const isLoading = isGroupLoading || (!membersData && isMembersLoading);
  const error = groupError instanceof ApiError ? groupError.message : groupError ? 'Failed to load group details' : '';

  const refetchData = async () => {
    await Promise.all([
      queryClient.invalidateQueries({ queryKey: ['group', orgId, groupId] }),
      queryClient.invalidateQueries({ queryKey: ['groupMembers', orgId, groupId] }),
      queryClient.invalidateQueries({ queryKey: ['groupPermissions', orgId, groupId] }),
    ]);
  };

  // Build enabled actions from permissions
  // Key format: "org:{action}", "project-all:{action}", "project:{projectId}:{action}",
  //             "env-all:{action}", "env-project:{projectId}:{action}", "env:{projectId}:{envId}:{action}"
  const computeEnabledActions = useMemo(() => {
    const enabled = new Set<string>();

    for (const perm of permissions) {
      if (perm.scope === 'organization') {
        // Org-scoped permissions - action applies to whole org
        // For org actions: org:{action}
        // For project actions at org scope: project-all:{action}
        // For env actions at org scope: env-all:{action}
        if (perm.action.startsWith('org:')) {
          enabled.add(`org:${perm.action}`);
        } else if (perm.action.startsWith('project:')) {
          enabled.add(`project-all:${perm.action}`);
        } else if (perm.action.startsWith('env:')) {
          enabled.add(`env-all:${perm.action}`);
        }
      } else if (perm.scope === 'project' && perm.projectId) {
        // Project-scoped permissions
        // For project actions: project:{projectId}:{action}
        // For env actions at project scope: env-project:{projectId}:{action}
        if (perm.action.startsWith('project:')) {
          enabled.add(`project:${perm.projectId}:${perm.action}`);
        } else if (perm.action.startsWith('env:')) {
          enabled.add(`env-project:${perm.projectId}:${perm.action}`);
        }
      } else if (perm.scope === 'environment' && perm.projectId && perm.environmentId) {
        // Environment-scoped permissions: env:{projectId}:{envId}:{action}
        if (perm.action.startsWith('env:')) {
          enabled.add(`env:${perm.projectId}:${perm.environmentId}:${perm.action}`);
        }
      }
    }

    return enabled;
  }, [permissions]);

  useEffect(() => {
    setEnabledActions(computeEnabledActions);
  }, [computeEnabledActions]);

  const handleTabChange = (tab: SubTab) => {
    setSearchParams({ tab });
  };

  const handleEditGroup = async () => {
    if (!orgId || !groupId || !editName.trim()) return;

    setIsSaving(true);
    try {
      await updateGroup(Number(orgId), Number(groupId), {
        name: editName.trim(),
        description: editDescription.trim() || undefined,
      });
      await queryClient.invalidateQueries({ queryKey: ['group', orgId, groupId] });
      setGroup(group ? { ...group, name: editName.trim(), description: editDescription.trim() || undefined } : null);
      setIsEditOpen(false);
      toast({ title: 'Group updated', description: 'The group has been updated.', variant: 'success' });
    } catch (err) {
      toast({
        title: 'Error',
        description: err instanceof ApiError ? err.message : 'Failed to update group',
        variant: 'destructive',
      });
    } finally {
      setIsSaving(false);
    }
  };

  const handleAddMembers = async () => {
    if (!orgId || !groupId || selectedUserIds.size === 0) return;

    setIsAddingMember(true);
    try {
      const userIds = Array.from(selectedUserIds);
      const { addedCount } = await addGroupMembers(Number(orgId), Number(groupId), userIds);
      setIsAddMemberOpen(false);
      setSelectedUserIds(new Set());
      setMemberSearchQuery('');
      await refetchData();
      toast({
        title: addedCount === 1 ? 'Member added' : `${addedCount} members added`,
        description: addedCount === 1
          ? 'The member has been added to the group.'
          : `${addedCount} members have been added to the group.`,
        variant: 'success',
      });
    } catch (err) {
      toast({
        title: 'Error',
        description: err instanceof ApiError ? err.message : 'Failed to add members',
        variant: 'destructive',
      });
    } finally {
      setIsAddingMember(false);
    }
  };

  const toggleUserSelection = (userId: number) => {
    setSelectedUserIds(prev => {
      const next = new Set(prev);
      if (next.has(userId)) {
        next.delete(userId);
      } else {
        next.add(userId);
      }
      return next;
    });
  };

  const handleRemoveMember = async () => {
    if (!orgId || !groupId || !memberToRemove) return;

    setIsRemovingMember(true);
    try {
      await removeGroupMember(Number(orgId), Number(groupId), memberToRemove.userId);
      await queryClient.invalidateQueries({ queryKey: ['groupMembers', orgId, groupId] });
      toast({ title: 'Member removed', description: 'The member has been removed from the group.', variant: 'success' });
      setMemberToRemove(null);
    } catch (err) {
      toast({
        title: 'Error',
        description: err instanceof ApiError ? err.message : 'Failed to remove member',
        variant: 'destructive',
      });
    } finally {
      setIsRemovingMember(false);
    }
  };

  // Key format for enabled actions:
  // - org:{action} - organization actions (e.g., org:org:read)
  // - project-all:{action} - project actions at org scope (e.g., project-all:project:read)
  // - project:{projectId}:{action} - project actions at specific project
  // - env-all:{action} - env actions at org scope (all envs in all projects)
  // - env-project:{projectId}:{action} - env actions at project scope (all envs in project)
  // - env:{projectId}:{envId}:{action} - env actions at specific environment

  const toggleAction = (action: string, scope: 'organization' | 'project-all' | 'project' | 'env-all' | 'env-project' | 'environment', projectId?: number, envId?: number) => {
    let key: string;
    if (scope === 'organization') {
      key = `org:${action}`;
    } else if (scope === 'project-all') {
      key = `project-all:${action}`;
    } else if (scope === 'project') {
      key = `project:${projectId}:${action}`;
    } else if (scope === 'env-all') {
      key = `env-all:${action}`;
    } else if (scope === 'env-project') {
      key = `env-project:${projectId}:${action}`;
    } else {
      key = `env:${projectId}:${envId}:${action}`;
    }

    setEnabledActions(prev => {
      const newSet = new Set(prev);
      if (newSet.has(key)) {
        newSet.delete(key);
      } else {
        newSet.add(key);
      }
      return newSet;
    });
  };

  const isActionEnabled = (action: string, scope: 'organization' | 'project-all' | 'project' | 'env-all' | 'env-project' | 'environment', projectId?: number, envId?: number) => {
    let key: string;
    if (scope === 'organization') {
      key = `org:${action}`;
    } else if (scope === 'project-all') {
      key = `project-all:${action}`;
    } else if (scope === 'project') {
      key = `project:${projectId}:${action}`;
    } else if (scope === 'env-all') {
      key = `env-all:${action}`;
    } else if (scope === 'env-project') {
      key = `env-project:${projectId}:${action}`;
    } else {
      key = `env:${projectId}:${envId}:${action}`;
    }
    return enabledActions.has(key);
  };

  // Permission count helpers
  const getAllProjectsPermissionCount = (): number => {
    return Array.from(enabledActions).filter(k => k.startsWith('project-all:')).length;
  };

  const getProjectPermissionCount = (projectId: number): number => {
    return Array.from(enabledActions).filter(k =>
      k.startsWith(`project:${projectId}:`)
    ).length;
  };

  const getProjectEnvsPermissionCount = (projectId: number): number => {
    return Array.from(enabledActions).filter(k => k.startsWith(`env-project:${projectId}:`)).length;
  };

  const getEnvPermissionCount = (projectId: number, envId: number): number => {
    return Array.from(enabledActions).filter(k =>
      k.startsWith(`env:${projectId}:${envId}:`)
    ).length;
  };


  const handleSavePermissions = async () => {
    if (!orgId || !groupId) return;

    setIsSavingPermissions(true);
    try {
      // Convert enabledActions to permission entries
      const permissionEntries: GroupPermissionEntry[] = [];

      for (const key of enabledActions) {
        // Key format: "scope:...action" where action is like "org:read" or "project:manage"
        if (key.startsWith('org:')) {
          // org:{action} -> org scope (no projectId/envId)
          // Extract action: everything after "org:"
          const action = key.slice(4); // Remove "org:" prefix
          permissionEntries.push({ action });
        } else if (key.startsWith('project-all:')) {
          // project-all:{action} -> org scope for project/env actions (all projects)
          const action = key.slice(12); // Remove "project-all:" prefix
          permissionEntries.push({ action });
        } else if (key.startsWith('project:')) {
          // project:{projectId}:{action} -> project scope
          const rest = key.slice(8); // Remove "project:" prefix
          const colonIdx = rest.indexOf(':');
          const projectId = Number(rest.slice(0, colonIdx));
          const action = rest.slice(colonIdx + 1);
          permissionEntries.push({ action, projectId });
        } else if (key.startsWith('env-all:')) {
          // env-all:{action} -> org scope for env actions (all envs in all projects)
          const action = key.slice(8); // Remove "env-all:" prefix
          permissionEntries.push({ action });
        } else if (key.startsWith('env-project:')) {
          // env-project:{projectId}:{action} -> project scope for env actions
          const rest = key.slice(12); // Remove "env-project:" prefix
          const colonIdx = rest.indexOf(':');
          const projectId = Number(rest.slice(0, colonIdx));
          const action = rest.slice(colonIdx + 1);
          permissionEntries.push({ action, projectId });
        } else if (key.startsWith('env:')) {
          // env:{projectId}:{envId}:{action} -> environment scope
          const rest = key.slice(4); // Remove "env:" prefix
          const firstColon = rest.indexOf(':');
          const projectId = Number(rest.slice(0, firstColon));
          const rest2 = rest.slice(firstColon + 1);
          const secondColon = rest2.indexOf(':');
          const environmentId = Number(rest2.slice(0, secondColon));
          const action = rest2.slice(secondColon + 1);
          permissionEntries.push({ action, projectId, environmentId });
        }
      }

      await updateGroupPermissions(Number(orgId), Number(groupId), { permissions: permissionEntries });
      toast({ title: 'Permissions saved', description: 'Group permissions have been updated.', variant: 'success' });
      // Refresh to get actual state from backend
      await refetchData();
    } catch (err) {
      toast({
        title: 'Error',
        description: err instanceof ApiError ? err.message : 'Failed to save permissions',
        variant: 'destructive',
      });
    } finally {
      setIsSavingPermissions(false);
    }
  };

  // Filter out users who are already members
  const availableUsers = orgMembers.filter(m => !members.some(gm => gm.userId === m.userId));

  const filteredAvailableUsers = useMemo(() => {
    if (!memberSearchQuery.trim()) return availableUsers;
    const query = memberSearchQuery.toLowerCase();
    return availableUsers.filter(user =>
      user.firstName.toLowerCase().includes(query) ||
      user.lastName.toLowerCase().includes(query) ||
      user.email.toLowerCase().includes(query) ||
      `${user.firstName} ${user.lastName}`.toLowerCase().includes(query)
    );
  }, [availableUsers, memberSearchQuery]);

  // Get current project's environments
  const currentEnvs = selectedProjectId ? (environments[selectedProjectId] ?? []) : [];

  if (isLoading) {
    return (
      <div>
        <Skeleton className="h-8 w-64 mb-2" />
        <Skeleton className="h-4 w-48 mb-6" />
        <Skeleton className="h-64 w-full" />
      </div>
    );
  }

  if (error || !group) {
    return (
      <Alert variant="destructive">
        <AlertDescription>{error || 'Group not found'}</AlertDescription>
      </Alert>
    );
  }

  return (
    <div>
      {/* Back link and header */}
      <div className="mb-6">
        <Link
          to={`/orgs/${orgId}/groups`}
          className="inline-flex items-center gap-1 text-sm text-muted-foreground hover:text-foreground mb-4"
        >
          <ArrowLeft className="w-4 h-4" />
          Back to Groups
        </Link>
        <div className="flex items-center justify-between">
          <div>
            <div className="flex items-center gap-2">
              <h1 className="text-lg font-semibold">{group.name}</h1>
              {group.isProtected && (
                <Badge variant="secondary" className="font-normal">
                  <Shield className="w-3 h-3 mr-1" />
                  Protected
                </Badge>
              )}
            </div>
            {group.description && (
              <p className="text-sm text-muted-foreground">{group.description}</p>
            )}
          </div>
          {!group.isProtected && canManageGroups && (
            <Dialog open={isEditOpen} onOpenChange={setIsEditOpen}>
              <DialogTrigger asChild>
                <Button variant="outline">
                  <Edit2 className="w-4 h-4" />
                  Edit
                </Button>
              </DialogTrigger>
              <DialogContent>
                <form onSubmit={(e) => { e.preventDefault(); void handleEditGroup(); }}>
                  <DialogHeader>
                    <DialogTitle>Edit Group</DialogTitle>
                    <DialogDescription>Update the group name and description.</DialogDescription>
                  </DialogHeader>
                  <div className="space-y-4 py-4">
                    <div className="space-y-2">
                      <Label htmlFor="edit-name">Name</Label>
                      <Input
                        id="edit-name"
                        value={editName}
                        onChange={(e) => { setEditName(e.target.value); }}
                      />
                    </div>
                    <div className="space-y-2">
                      <Label htmlFor="edit-description">Description (optional)</Label>
                      <Input
                        id="edit-description"
                        value={editDescription}
                        onChange={(e: React.ChangeEvent<HTMLInputElement>) => { setEditDescription(e.target.value); }}
                      />
                    </div>
                  </div>
                  <DialogFooter>
                    <Button type="button" variant="outline" onClick={() => { setIsEditOpen(false); }}>
                      Cancel
                    </Button>
                    <Button type="submit" className="bg-primary hover:bg-primary-dark" disabled={isSaving || !editName.trim()}>
                      {isSaving ? 'Saving...' : 'Save'}
                    </Button>
                  </DialogFooter>
                </form>
              </DialogContent>
            </Dialog>
          )}
        </div>
      </div>

      {/* Tab Navigation */}
      <div className="border-b border-border mb-6">
        <div className="flex gap-6">
          <button
            onClick={() => { handleTabChange('members'); }}
            className={cn(
              'pb-3 text-sm font-medium border-b-2 -mb-px transition-colors flex items-center gap-2',
              activeTab === 'members'
                ? 'text-foreground border-primary'
                : 'text-muted-foreground border-transparent hover:text-foreground'
            )}
          >
            <Users className="w-4 h-4" />
            Members
            <Badge variant="secondary" className="ml-1">{totalMembers}</Badge>
          </button>
          <button
            onClick={() => { handleTabChange('permissions'); }}
            className={cn(
              'pb-3 text-sm font-medium border-b-2 -mb-px transition-colors flex items-center gap-2',
              activeTab === 'permissions'
                ? 'text-foreground border-primary'
                : 'text-muted-foreground border-transparent hover:text-foreground'
            )}
          >
            <Shield className="w-4 h-4" />
            Permissions
          </button>
        </div>
      </div>

      {/* Members Tab */}
      {activeTab === 'members' && (
        <div>
          {canManageGroups && (
            <div className="flex justify-end mb-4">
              <Dialog open={isAddMemberOpen} onOpenChange={(open) => {
                setIsAddMemberOpen(open);
                if (!open) {
                  setSelectedUserIds(new Set());
                  setMemberSearchQuery('');
                }
              }}>
                <DialogTrigger asChild>
                  <Button className="bg-primary hover:bg-primary-dark">
                    <UserPlus className="w-4 h-4" />
                    Add Members
                  </Button>
                </DialogTrigger>
              <DialogContent className="sm:max-w-lg">
                <DialogHeader>
                  <DialogTitle>Add Members to Group</DialogTitle>
                  <DialogDescription>
                    Select team members to add to this group. They will inherit all permissions assigned to this group.
                  </DialogDescription>
                </DialogHeader>
                <div className="space-y-3 py-4">
                  <div className="relative">
                    <Search className="absolute left-3 top-1/2 -translate-y-1/2 w-4 h-4 text-muted-foreground" />
                    <Input
                      placeholder="Search by name or email..."
                      value={memberSearchQuery}
                      onChange={(e) => setMemberSearchQuery(e.target.value)}
                      className="pl-9"
                    />
                  </div>
                  {selectedUserIds.size > 0 && (
                    <p className="text-sm text-muted-foreground">
                      {selectedUserIds.size} member{selectedUserIds.size !== 1 ? 's' : ''} selected
                    </p>
                  )}
                  <div className="border rounded-md max-h-64 overflow-y-auto">
                    {availableUsers.length === 0 ? (
                      <p className="text-sm text-muted-foreground p-4 text-center">
                        All team members are already in this group
                      </p>
                    ) : filteredAvailableUsers.length === 0 ? (
                      <p className="text-sm text-muted-foreground p-4 text-center">
                        No members match your search
                      </p>
                    ) : (
                      filteredAvailableUsers.map((user) => (
                        <button
                          key={user.userId}
                          type="button"
                          onClick={() => toggleUserSelection(user.userId)}
                          className={cn(
                            'w-full flex items-center gap-3 px-3 py-2.5 text-left text-sm hover:bg-muted/50 transition-colors border-b last:border-b-0',
                            selectedUserIds.has(user.userId) && 'bg-primary/5'
                          )}
                        >
                          <div className={cn(
                            'flex-shrink-0 w-5 h-5 rounded border flex items-center justify-center transition-colors',
                            selectedUserIds.has(user.userId)
                              ? 'bg-primary border-primary text-primary-foreground'
                              : 'border-input'
                          )}>
                            {selectedUserIds.has(user.userId) && <Check className="w-3 h-3" />}
                          </div>
                          <div className="min-w-0 flex-1">
                            <p className="font-medium truncate">{user.firstName} {user.lastName}</p>
                            <p className="text-xs text-muted-foreground truncate">{user.email}</p>
                          </div>
                        </button>
                      ))
                    )}
                  </div>
                </div>
                <DialogFooter>
                  <Button variant="outline" onClick={() => { setIsAddMemberOpen(false); }}>
                    Cancel
                  </Button>
                  <Button className="bg-primary hover:bg-primary-dark" onClick={handleAddMembers} disabled={isAddingMember || selectedUserIds.size === 0}>
                    {isAddingMember ? 'Adding...' : selectedUserIds.size <= 1 ? 'Add Member' : `Add ${selectedUserIds.size} Members`}
                  </Button>
                </DialogFooter>
              </DialogContent>
            </Dialog>
          </div>
          )}

          {/* Search */}
          {(totalMembers > 0 || memberSearch || searchInput) && (
            <div className="relative mb-4 max-w-sm">
              <Search className="absolute left-3 top-1/2 -translate-y-1/2 w-4 h-4 text-muted-foreground" />
              <Input
                placeholder="Search members..."
                value={searchInput}
                onChange={(e) => { setSearchInput(e.target.value); }}
                className="pl-9"
              />
            </div>
          )}

          {totalMembers === 0 && !memberSearch ? (
            <Card>
<EmptyState title="No members yet" description="Add team members to this group to grant them the group's permissions.">
{canManageGroups && (
                  <Button className="bg-primary hover:bg-primary-dark" onClick={() => { setIsAddMemberOpen(true); }}>
                    <UserPlus className="w-4 h-4" />
                    Add your first member
                  </Button>
                )}
</EmptyState>
</Card>
          ) : totalMembers === 0 && memberSearch ? (
            <Card>
              <CardContent className="py-12 text-center">
                <p className="text-muted-foreground">No members matching &quot;{memberSearch}&quot;</p>
              </CardContent>
            </Card>
          ) : (
            <>
              <Card>
                <Table>
                  <TableHeader>
                    <TableRow>
                      <TableHead>Name</TableHead>
                      <TableHead>Email</TableHead>
                      {canManageGroups && <TableHead className="w-16"></TableHead>}
                    </TableRow>
                  </TableHeader>
                  <TableBody>
                    {members.map((member) => {
                      const isLastMemberInProtectedGroup = group.isProtected && totalMembers === 1;
                      return (
                        <TableRow key={member.userId}>
                          <TableCell className="font-medium">
                            {member.firstName} {member.lastName}
                          </TableCell>
                          <TableCell className="text-muted-foreground">
                            {member.email}
                          </TableCell>
                          {canManageGroups && (
                            <TableCell>
                              <Button
                                variant="ghost"
                                size="icon"
                                className={cn(
                                  "text-muted-foreground",
                                  !isLastMemberInProtectedGroup && "hover:text-destructive"
                                )}
                                onClick={() => { setMemberToRemove(member); }}
                                disabled={isLastMemberInProtectedGroup}
                                title={isLastMemberInProtectedGroup ? "Cannot remove the last member from a protected group" : undefined}
                              >
                                <Trash2 className="w-4 h-4" />
                              </Button>
                            </TableCell>
                          )}
                        </TableRow>
                      );
                    })}
                  </TableBody>
                </Table>
              </Card>

              {/* Pagination */}
              {totalMembers > 0 && (
                <div className="flex items-center justify-between mt-4">
                  <span className="text-sm text-muted-foreground">
                    Showing {memberPage * MEMBER_PAGE_SIZE + 1}-{Math.min((memberPage + 1) * MEMBER_PAGE_SIZE, totalMembers)} of {totalMembers} members
                  </span>
                  {totalMemberPages > 1 && (
                    <div className="flex items-center gap-1">
                      <Button
                        variant="outline"
                        size="sm"
                        onClick={() => { setMemberPage(p => p - 1); }}
                        disabled={memberPage === 0 || isMembersLoading}
                      >
                        <ChevronLeft className="w-4 h-4" />
                        Previous
                      </Button>
                      <span className="text-sm text-muted-foreground px-2 whitespace-nowrap">
                        Page {memberPage + 1} of {totalMemberPages}
                      </span>
                      <Button
                        variant="outline"
                        size="sm"
                        onClick={() => { setMemberPage(p => p + 1); }}
                        disabled={memberPage >= totalMemberPages - 1 || isMembersLoading}
                      >
                        Next
                        <ChevronRight className="w-4 h-4" />
                      </Button>
                    </div>
                  )}
                </div>
              )}
            </>
          )}
        </div>
      )}

      {/* Permissions Tab */}
      {activeTab === 'permissions' && (
        <div className="space-y-6">
          {/* Protected group notice */}
          {group.isProtected && (
            <Alert>
              <Shield className="h-4 w-4" />
              <AlertDescription>
                This is a protected group. Permissions cannot be modified.
              </AlertDescription>
            </Alert>
          )}

          {/* Organization Permissions */}
          <Card>
            <CardHeader>
              <div className="flex items-center gap-2">
                <Building2 className="w-5 h-5 text-muted-foreground" />
                <CardTitle className="text-lg">Organization Permissions</CardTitle>
              </div>
              <CardDescription>Permissions that apply across the entire organization</CardDescription>
            </CardHeader>
            <CardContent>
              <div className="space-y-4">
                {ORG_ACTIONS.map((action) => (
                  <div key={action.key} className="flex items-start space-x-3">
                    <Checkbox
                      id={`org-${action.key}`}
                      checked={isActionEnabled(action.key, 'organization')}
                      onCheckedChange={() => { toggleAction(action.key, 'organization'); }}
                      disabled={group.isProtected || !canManageGroups}
                    />
                    <div className="grid gap-1 leading-none">
                      <label
                        htmlFor={`org-${action.key}`}
                        className={cn(
                          "text-sm font-medium leading-none cursor-pointer",
                          (group.isProtected || !canManageGroups) && "opacity-70 cursor-not-allowed"
                        )}
                      >
                        {action.displayName}
                      </label>
                      <p className="text-sm text-muted-foreground">
                        {action.description}
                      </p>
                    </div>
                  </div>
                ))}
              </div>
            </CardContent>
          </Card>

          {/* Project & Environment Permissions */}
          <Card>
            <CardHeader>
              <div className="flex items-center gap-2">
                <FolderKanban className="w-5 h-5 text-muted-foreground" />
                <CardTitle className="text-lg">Project Permissions</CardTitle>
              </div>
              <CardDescription>Configure permissions for projects and their environments</CardDescription>
            </CardHeader>
            <CardContent>
              {projects.length === 0 ? (
                <p className="text-sm text-muted-foreground">No projects available</p>
              ) : (
                <>
                  {/* Project Tabs */}
                  <div className="border-b border-border mb-6">
                    <div className="flex gap-1 flex-wrap">
                      {/* All Projects tab */}
                      <button
                        onClick={() => {
                          setSelectedProjectId(null);
                          setSelectedEnvId(null);
                        }}
                        className={cn(
                          'pb-2 px-4 text-sm font-medium border-b-2 -mb-px transition-colors',
                          selectedProjectId === null
                            ? 'border-primary text-foreground'
                            : 'border-transparent text-muted-foreground hover:text-foreground'
                        )}
                      >
                        All Projects
                        <Badge variant="secondary" className="ml-2">
                          {getAllProjectsPermissionCount()}
                        </Badge>
                      </button>
                      {projects.map((project) => {
                        const count = getProjectPermissionCount(project.id);
                        return (
                          <button
                            key={project.id}
                            onClick={() => {
                              setSelectedProjectId(project.id);
                              setSelectedEnvId(null);
                            }}
                            className={cn(
                              'pb-2 px-4 text-sm font-medium border-b-2 -mb-px transition-colors',
                              selectedProjectId === project.id
                                ? 'border-primary text-foreground'
                                : 'border-transparent text-muted-foreground hover:text-foreground'
                            )}
                          >
                            {project.data.name}
                            <Badge variant="secondary" className="ml-2">
                              {count}
                            </Badge>
                          </button>
                        );
                      })}
                    </div>
                  </div>

                  {/* All Projects selected */}
                  {selectedProjectId === null && (
                    <>
                      {/* Project-level permissions at org scope */}
                      <div className="mb-8">
                        <h4 className="text-sm font-medium mb-4 text-muted-foreground">Project-Level Permissions (All Projects)</h4>
                        <div className="space-y-4">
                          {PROJECT_ACTIONS.map((action) => (
                            <div key={action.key} className="flex items-start space-x-3">
                              <Checkbox
                                id={`project-all-${action.key}`}
                                checked={isActionEnabled(action.key, 'project-all')}
                                onCheckedChange={() => { toggleAction(action.key, 'project-all'); }}
                                disabled={group.isProtected || !canManageGroups}
                              />
                              <div className="grid gap-1 leading-none">
                                <label
                                  htmlFor={`project-all-${action.key}`}
                                  className={cn(
                                    "text-sm font-medium leading-none cursor-pointer",
                                    (group.isProtected || !canManageGroups) && "opacity-70 cursor-not-allowed"
                                  )}
                                >
                                  {action.displayName}
                                </label>
                                <p className="text-sm text-muted-foreground">
                                  {action.description}
                                </p>
                              </div>
                            </div>
                          ))}
                        </div>
                      </div>

                      {/* Environment permissions at org scope */}
                      <div>
                        <h4 className="text-sm font-medium mb-4 text-muted-foreground">Environment Permissions (All Environments)</h4>
                        <div className="space-y-4">
                          {ENV_ACTIONS.map((action) => (
                            <div key={action.key} className="flex items-start space-x-3">
                              <Checkbox
                                id={`env-all-${action.key}`}
                                checked={isActionEnabled(action.key, 'env-all')}
                                onCheckedChange={() => { toggleAction(action.key, 'env-all'); }}
                                disabled={group.isProtected || !canManageGroups}
                              />
                              <div className="grid gap-1 leading-none">
                                <label
                                  htmlFor={`env-all-${action.key}`}
                                  className={cn(
                                    "text-sm font-medium leading-none cursor-pointer",
                                    (group.isProtected || !canManageGroups) && "opacity-70 cursor-not-allowed"
                                  )}
                                >
                                  {action.displayName}
                                </label>
                                <p className="text-sm text-muted-foreground">
                                  {action.description}
                                </p>
                              </div>
                            </div>
                          ))}
                        </div>
                      </div>
                    </>
                  )}

                  {/* Specific project selected */}
                  {selectedProjectId !== null && (
                    <>
                      {/* Project-level permissions */}
                      <div className="mb-8">
                        <h4 className="text-sm font-medium mb-4 text-muted-foreground">Project-Level Permissions</h4>
                        <div className="space-y-4">
                          {PROJECT_ACTIONS.map((action) => (
                            <div key={action.key} className="flex items-start space-x-3">
                              <Checkbox
                                id={`project-${selectedProjectId}-${action.key}`}
                                checked={isActionEnabled(action.key, 'project', selectedProjectId)}
                                onCheckedChange={() => { toggleAction(action.key, 'project', selectedProjectId); }}
                                disabled={group.isProtected || !canManageGroups}
                              />
                              <div className="grid gap-1 leading-none">
                                <label
                                  htmlFor={`project-${selectedProjectId}-${action.key}`}
                                  className={cn(
                                    "text-sm font-medium leading-none cursor-pointer",
                                    (group.isProtected || !canManageGroups) && "opacity-70 cursor-not-allowed"
                                  )}
                                >
                                  {action.displayName}
                                </label>
                                <p className="text-sm text-muted-foreground">
                                  {action.description}
                                </p>
                              </div>
                            </div>
                          ))}
                        </div>
                      </div>

                      {/* Environment section */}
                      <div>
                        <h4 className="text-sm font-medium mb-4 text-muted-foreground">Environment Permissions</h4>
                        {currentEnvs.length === 0 ? (
                          <p className="text-sm text-muted-foreground">No environments in this project</p>
                        ) : (
                          <>
                            {/* Environment Tabs */}
                            <div className="border-b border-border mb-4">
                              <div className="flex gap-1 flex-wrap">
                                {/* All Environments tab */}
                                <button
                                  onClick={() => { setSelectedEnvId(null); }}
                                  className={cn(
                                    'pb-2 px-3 text-sm font-medium border-b-2 -mb-px transition-colors',
                                    selectedEnvId === null
                                      ? 'border-primary text-foreground'
                                      : 'border-transparent text-muted-foreground hover:text-foreground'
                                  )}
                                >
                                  All Environments
                                  <Badge variant="secondary" className="ml-2">
                                    {getProjectEnvsPermissionCount(selectedProjectId)}
                                  </Badge>
                                </button>
                                {currentEnvs.map((env) => {
                                  const count = getEnvPermissionCount(selectedProjectId, env.id);
                                  return (
                                    <button
                                      key={env.id}
                                      onClick={() => { setSelectedEnvId(env.id); }}
                                      className={cn(
                                        'pb-2 px-3 text-sm font-medium border-b-2 -mb-px transition-colors',
                                        selectedEnvId === env.id
                                          ? 'border-primary text-foreground'
                                          : 'border-transparent text-muted-foreground hover:text-foreground'
                                      )}
                                    >
                                      {env.data.name}
                                      <Badge variant="secondary" className="ml-2">
                                        {count}
                                      </Badge>
                                    </button>
                                  );
                                })}
                              </div>
                            </div>

                            {/* All Environments in this project */}
                            {selectedEnvId === null && (
                              <div className="space-y-4">
                                {ENV_ACTIONS.map((action) => (
                                  <div key={action.key} className="flex items-start space-x-3">
                                    <Checkbox
                                      id={`env-project-${selectedProjectId}-${action.key}`}
                                      checked={isActionEnabled(action.key, 'env-project', selectedProjectId)}
                                      onCheckedChange={() => { toggleAction(action.key, 'env-project', selectedProjectId); }}
                                      disabled={group.isProtected || !canManageGroups}
                                    />
                                    <div className="grid gap-1 leading-none">
                                      <label
                                        htmlFor={`env-project-${selectedProjectId}-${action.key}`}
                                        className={cn(
                                          "text-sm font-medium leading-none cursor-pointer",
                                          (group.isProtected || !canManageGroups) && "opacity-70 cursor-not-allowed"
                                        )}
                                      >
                                        {action.displayName}
                                      </label>
                                      <p className="text-sm text-muted-foreground">
                                        {action.description}
                                      </p>
                                    </div>
                                  </div>
                                ))}
                              </div>
                            )}

                            {/* Specific environment */}
                            {selectedEnvId !== null && (
                              <div className="space-y-4">
                                {ENV_ACTIONS.map((action) => (
                                  <div key={action.key} className="flex items-start space-x-3">
                                    <Checkbox
                                      id={`env-${selectedProjectId}-${selectedEnvId}-${action.key}`}
                                      checked={isActionEnabled(action.key, 'environment', selectedProjectId, selectedEnvId)}
                                      onCheckedChange={() => { toggleAction(action.key, 'environment', selectedProjectId, selectedEnvId); }}
                                      disabled={group.isProtected || !canManageGroups}
                                    />
                                    <div className="grid gap-1 leading-none">
                                      <label
                                        htmlFor={`env-${selectedProjectId}-${selectedEnvId}-${action.key}`}
                                        className={cn(
                                          "text-sm font-medium leading-none cursor-pointer",
                                          (group.isProtected || !canManageGroups) && "opacity-70 cursor-not-allowed"
                                        )}
                                      >
                                        {action.displayName}
                                      </label>
                                      <p className="text-sm text-muted-foreground">
                                        {action.description}
                                      </p>
                                    </div>
                                  </div>
                                ))}
                              </div>
                            )}
                          </>
                        )}
                      </div>
                    </>
                  )}
                </>
              )}
            </CardContent>
          </Card>

          {/* Save button - hidden for protected groups or users without permission */}
          {!group.isProtected && canManageGroups && (
            <div className="flex justify-end">
              <Button className="bg-primary hover:bg-primary-dark" onClick={handleSavePermissions} disabled={isSavingPermissions}>
                {isSavingPermissions ? 'Saving...' : 'Save Permissions'}
              </Button>
            </div>
          )}
        </div>
      )}

      {/* Remove Member Confirmation Dialog */}
      <Dialog open={!!memberToRemove} onOpenChange={(open) => !open && setMemberToRemove(null)}>
        <DialogContent>
          <DialogHeader>
            <DialogTitle>Remove Member</DialogTitle>
            <DialogDescription>
              Are you sure you want to remove {memberToRemove?.firstName} {memberToRemove?.lastName} from this group? They will lose any permissions granted through this group.
            </DialogDescription>
          </DialogHeader>
          <DialogFooter>
            <Button variant="outline" onClick={() => { setMemberToRemove(null); }}>
              Cancel
            </Button>
            <Button variant="destructive" onClick={handleRemoveMember} disabled={isRemovingMember}>
              {isRemovingMember ? 'Removing...' : 'Remove'}
            </Button>
          </DialogFooter>
        </DialogContent>
      </Dialog>
    </div>
  );
}
