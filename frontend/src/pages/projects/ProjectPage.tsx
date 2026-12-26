import { COLOR_OPTIONS } from '@/lib/color-utils';
import React, { useState, useEffect, useRef, useCallback } from 'react';
import { Link, useParams, useLocation, useNavigate } from 'react-router-dom';
import { useQuery, useQueryClient } from '@tanstack/react-query';
import { usePermissions } from '@/lib/permissions-context';
import { DndContext, closestCenter, KeyboardSensor, PointerSensor, useSensor, useSensors } from '@dnd-kit/core';
import type { DragEndEvent } from '@dnd-kit/core';
import { arrayMove, SortableContext, sortableKeyboardCoordinates, useSortable, horizontalListSortingStrategy } from '@dnd-kit/sortable';
import { CSS } from '@dnd-kit/utilities';
import { Button } from '@/components/ui/button';
import { Card, CardContent, CardDescription, CardHeader, CardTitle } from '@/components/ui/card';
import { Dialog, DialogContent, DialogDescription, DialogFooter, DialogHeader, DialogTitle, DialogTrigger } from '@/components/ui/dialog';
import { ConfirmDeleteDialog } from '@/components/ui/confirm-delete-dialog';
import { ConfirmActionDialog } from '@/components/ui/confirm-action-dialog';
import { Input } from '@/components/ui/input';
import { Label } from '@/components/ui/label';
import { Table, TableBody, TableCell, TableHead, TableHeader, TableRow } from '@/components/ui/table';
import { Badge } from '@/components/ui/badge';
import { Skeleton } from '@/components/ui/skeleton';
import { Alert, AlertDescription } from '@/components/ui/alert';
import { Select, SelectContent, SelectItem, SelectTrigger, SelectValue } from '@/components/ui/select';
import { useToast } from '@/hooks/use-toast';
import { getProject, updateProject, deleteProject } from '@/api/projects';
import { getFlags, createFlag } from '@/api/flags';
import { listDeletedFlags, restoreFlag } from '@/api/flag-versions';
import { getEnvironments, createEnvironment, updateEnvironment, deleteEnvironment, reorderEnvironments } from '@/api/environments';
import { getApiKeyStatus, rotateApiKey, abortApiKeyRotation, completeApiKeyRotation } from '@/api/api-keys';
import { getAuditLog } from '@/api/audit-log';
import { getSegments, createSegment, deleteSegment } from '@/api/segments';
import { getFlagEnabledStatus, getFlagRules, updateFlagRules } from '@/api/rules';
import { getDefaultValueForType } from '@/lib/flag-defaults';
import { ApiError } from '@/api/client';
import type { FlagValueType, FlagKeyStyle, Environment, ApiKeyStatusResponse, RotateApiKeyResponse, AuditEntry, AuditEntityType, Segment, FlagRules } from '@/api/types';
import { Switch } from '@/components/ui/switch';
import { EmptyState } from '@/components/ui/empty-state';
import { ColorPicker } from '@/components/ui/color-picker';
import { SdkConnectionPrompt } from '@/components/projects/SdkConnectionPrompt';
import { ProjectWebhookIntegrationCard } from '@/components/projects/ProjectWebhookIntegrationCard';
import { SlackIntegrationCard } from '@/components/projects/SlackIntegrationCard';
import { SlackIntegrationsPage } from '@/components/projects/SlackIntegrationsPage';
import { SlackEditorForm } from '@/components/projects/SlackEditorForm';
import { AddToSlackButton } from '@/components/projects/SlackCreateDialog';
import { ProjectWebhookEditorPage } from '@/components/projects/ProjectWebhookEditorPage';
import { ProjectWebhooksCard } from '@/components/projects/ProjectWebhooksCard';
import { ProjectWebhookCreateDialog } from '@/components/projects/ProjectWebhookCreateDialog';
import { Plus, Flag, Layers, Users, History, Trash2, Blocks, Settings, GripVertical, Pencil, Copy, Check, RefreshCw, ChevronRight, ChevronDown, ChevronLeft, Eye, EyeOff, Goal, Percent, Search, RotateCcw, Key } from 'lucide-react';
import { InfoTooltip } from '@/components/ui/info-tooltip';
import { copyText } from '@/lib/copy-text';
import { cn } from '@/lib/utils';
import { NavMark } from '@/components/layout/NavMark';
import { nameToKey, sanitizeKey, keyPlaceholder, FLAG_KEY_STYLES } from '@/lib/key-styles';
import webhooksIcon from '@/assets/webhooks-icon.svg';
import { formatRelativeTime, formatCountdown } from '@/lib/date';

type Tab = 'flags' | 'environments' | 'segments' | 'audit-log' | 'integrations' | 'settings';

const FLAG_PAGE_SIZE = 15;

const TABS: { id: Tab; label: string; path: string; icon: React.ReactNode }[] = [
  { id: 'flags', label: 'Feature Flags', path: '', icon: <Flag className="w-4 h-4" /> },
  { id: 'environments', label: 'Environments', path: '/environments', icon: <Layers className="w-4 h-4" /> },
  { id: 'segments', label: 'Segments', path: '/segments', icon: <Users className="w-4 h-4" /> },
  { id: 'audit-log', label: 'Audit Log', path: '/audit-log', icon: <History className="w-4 h-4" /> },
  { id: 'integrations', label: 'Integrations', path: '/integrations', icon: <Blocks className="w-4 h-4" /> },
  { id: 'settings', label: 'Settings', path: '/settings', icon: <Settings className="w-4 h-4" /> },
];

const AUDIT_BADGE: Record<string, 'default' | 'secondary' | 'destructive'> = {
  Create: 'default',
  Update: 'secondary',
  Delete: 'destructive',
};

interface SortableEnvTabProps {
  env: Environment;
  isSelected: boolean;
  onClick: () => void;
}

function SortableEnvTab({ env, isSelected, onClick }: SortableEnvTabProps) {
  const {
    attributes,
    listeners,
    setNodeRef,
    transform,
    transition,
    isDragging,
  } = useSortable({ id: env.id });

  const style = {
    transform: CSS.Transform.toString(transform),
    transition,
    opacity: isDragging ? 0.5 : 1,
  };

  return (
    <div
      ref={setNodeRef}
      style={{
        ...style,
        borderBottomColor: isSelected ? env.data.color : 'transparent',
      }}
      className={cn(
        'flex items-center border-b-2 border-r border-r-border -mb-px transition-colors',
        isSelected
          ? 'text-foreground'
          : 'text-muted-foreground hover:text-foreground hover:bg-muted/50',
        isDragging && 'bg-muted'
      )}
    >
      {/* Drag handle - separate from click area */}
      <button
        className="pl-3 pr-2 py-2.5 cursor-grab active:cursor-grabbing"
        {...attributes}
        {...listeners}
      >
        <GripVertical className="w-3 h-3 text-muted-foreground" />
      </button>
      {/* Clickable tab area */}
      <button
        onClick={onClick}
        className="pr-5 py-2.5 text-sm font-medium transition-colors flex items-center gap-2"
      >
        <div
          className="w-2.5 h-2.5 rounded-[2px]"
          style={{ backgroundColor: env.data.color }}
        />
        <span>{env.data.name}</span>
      </button>
    </div>
  );
}

export function ProjectPage() {
  const { orgId, projectId, webhookId, slackId } = useParams<{ orgId: string; projectId: string; webhookId?: string; slackId?: string }>();
  const location = useLocation();
  const navigate = useNavigate();
  const { can } = usePermissions();
  const { toast } = useToast();
  const queryClient = useQueryClient();

  // Permission checks
  const canCreateFlag = can('project:flag_manage', projectId ? Number(projectId) : undefined);
  const canCreateEnv = can('project:env_create', projectId ? Number(projectId) : undefined);
  const canManageEnv = can('env:manage', projectId ? Number(projectId) : undefined);
  const canCreateSegment = can('project:segment_manage', projectId ? Number(projectId) : undefined);
  const canManageSegment = can('project:segment_manage', projectId ? Number(projectId) : undefined);
  const canManageApiKey = can('env:api_key_manage', projectId ? Number(projectId) : undefined);
  const canReadAuditLog = can('project:audit_log_read', projectId ? Number(projectId) : undefined);
  const canUpdateProject = can('project:manage', projectId ? Number(projectId) : undefined);
  const canDeleteProject = can('project:manage', projectId ? Number(projectId) : undefined);

  // Flag search & pagination
  const [searchInput, setSearchInput] = useState('');
  const [flagSearch, setFlagSearch] = useState('');
  const [flagPage, setFlagPage] = useState(0);

  // Active/Archived flag view toggle
  const [flagView, setFlagView] = useState<'active' | 'archived'>('active');
  const [archivedSearchInput, setArchivedSearchInput] = useState('');
  const [archivedSearch, setArchivedSearch] = useState('');
  const [archivedPage, setArchivedPage] = useState(0);
  const [restoringFlagId, setRestoringFlagId] = useState<number | null>(null);

  // Debounce search input
  useEffect(() => {
    const timer = setTimeout(() => {
      setFlagSearch(searchInput);
      setFlagPage(0);
    }, 300);
    return () => clearTimeout(timer);
  }, [searchInput]);

  // Debounce archived search input
  useEffect(() => {
    const timer = setTimeout(() => {
      setArchivedSearch(archivedSearchInput);
      setArchivedPage(0);
    }, 300);
    return () => clearTimeout(timer);
  }, [archivedSearchInput]);

  // React Query for project, flags, environments
  const { data: project, isLoading: isProjectLoading, error: projectError } = useQuery({
    queryKey: ['project', orgId, projectId],
    queryFn: () => getProject(Number(orgId), Number(projectId)),
    enabled: !!orgId && !!projectId,
  });

  const { data: flagsData, isLoading: isFlagsLoading } = useQuery({
    queryKey: ['flags', orgId, projectId, flagSearch, flagPage],
    queryFn: () => getFlags(Number(orgId), Number(projectId), {
      search: flagSearch || undefined,
      limit: FLAG_PAGE_SIZE,
      offset: flagPage * FLAG_PAGE_SIZE,
    }),
    enabled: !!orgId && !!projectId,
    placeholderData: (prev) => prev,
  });

  const flags = flagsData?.items ?? [];
  const totalFlags = flagsData?.total ?? 0;
  const totalFlagPages = Math.ceil(totalFlags / FLAG_PAGE_SIZE);

  const { data: environments = [], isLoading: isEnvsLoading } = useQuery({
    queryKey: ['environments', orgId, projectId],
    queryFn: () => getEnvironments(Number(orgId), Number(projectId)),
    enabled: !!orgId && !!projectId,
  });

  const { data: flagEnabledStatus = {} } = useQuery({
    queryKey: ['flagEnabledStatus', orgId, projectId],
    queryFn: async () => {
      const statuses = await getFlagEnabledStatus(Number(orgId), Number(projectId));
      const statusMap: Partial<Record<string, { enabled: boolean; hasTargetingRules: boolean; hasRollout: boolean }>> = {};
      for (const s of statuses) {
        statusMap[`${s.flagId}-${s.environmentId}`] = {
          enabled: s.enabled,
          hasTargetingRules: s.hasTargetingRules,
          hasRollout: s.hasRollout,
        };
      }
      return statusMap;
    },
    enabled: !!orgId && !!projectId,
  });

  // Archived flags query
  const { data: archivedFlagsData, isLoading: isArchivedFlagsLoading } = useQuery({
    queryKey: ['archivedFlags', orgId, projectId, archivedSearch, archivedPage],
    queryFn: () => listDeletedFlags(Number(orgId), Number(projectId), {
      search: archivedSearch || undefined,
      limit: FLAG_PAGE_SIZE,
      offset: archivedPage * FLAG_PAGE_SIZE,
    }),
    enabled: !!orgId && !!projectId && flagView === 'archived',
    placeholderData: (prev) => prev,
  });

  const archivedFlags = archivedFlagsData?.items ?? [];
  const totalArchivedFlags = archivedFlagsData?.total ?? 0;
  const totalArchivedPages = Math.ceil(totalArchivedFlags / FLAG_PAGE_SIZE);

  const isLoading = isProjectLoading || isFlagsLoading || isEnvsLoading;
  const error = projectError instanceof ApiError ? projectError.message : projectError ? 'Failed to load project' : '';

  const [copiedFlagKey, setCopiedFlagKey] = useState<string | null>(null);

  // Pending toggle for confirmation dialog
  const [pendingToggle, setPendingToggle] = useState<{
    flagId: number;
    flagName: string;
    flagKey: string;
    envId: number;
    envName: string;
    envColor: string;
    currentEnabled: boolean;
  } | null>(null);

  // Create flag dialog
  const [isFlagDialogOpen, setIsFlagDialogOpen] = useState(false);
  const [flagName, setFlagName] = useState('');
  const [flagKey, setFlagKey] = useState('');
  const [flagType, setFlagType] = useState<FlagValueType>('Boolean');
  const [flagDescription, setFlagDescription] = useState('');
  const [flagError, setFlagError] = useState('');
  const [isCreatingFlag, setIsCreatingFlag] = useState(false);

  // Create environment dialog
  const [isEnvDialogOpen, setIsEnvDialogOpen] = useState(false);
  const [envName, setEnvName] = useState('');
  const [envDescription, setEnvDescription] = useState('');
  const [envColor, setEnvColor] = useState(COLOR_OPTIONS[0].value);
  const [envError, setEnvError] = useState('');
  const [isCreatingEnv, setIsCreatingEnv] = useState(false);

  // Edit environment dialog
  const [editingEnv, setEditingEnv] = useState<Environment | null>(null);
  const [isEditEnvDialogOpen, setIsEditEnvDialogOpen] = useState(false);
  const [editEnvName, setEditEnvName] = useState('');
  const [editEnvDescription, setEditEnvDescription] = useState('');
  const [editEnvColor, setEditEnvColor] = useState<string>(COLOR_OPTIONS[0].value);
  const [editEnvError, setEditEnvError] = useState('');
  const [isSavingEnv, setIsSavingEnv] = useState(false);

  // Delete environment dialog
  const [envToDelete, setEnvToDelete] = useState<Environment | null>(null);
  const [isEnvDeleteDialogOpen, setIsEnvDeleteDialogOpen] = useState(false);
  const [isDeletingEnv, setIsDeletingEnv] = useState(false);

  // Delete project dialog
  const [isDeleteOpen, setIsDeleteOpen] = useState(false);
  const [isDeleting, setIsDeleting] = useState(false);

  // Project settings
  const [projectName, setProjectName] = useState('');
  const [projectColor, setProjectColor] = useState('');
  const [projectKeyStyle, setProjectKeyStyle] = useState<FlagKeyStyle>('Kebab');
  const [isSavingProject, setIsSavingProject] = useState(false);

  // Sync project settings with project data when it loads
  useEffect(() => {
    if (project?.data.name) {
      setProjectName(project.data.name);
    }
    if (project?.data.color) {
      setProjectColor(project.data.color);
    }
    if (project?.data.flagKeyStyle) {
      setProjectKeyStyle(project.data.flagKeyStyle);
    }
  }, [project?.data.name, project?.data.color, project?.data.flagKeyStyle]);

  // API Key state (per-environment)
  const [selectedEnvId, setSelectedEnvId] = useState<number | null>(null);
  const [apiKeyStatus, setApiKeyStatus] = useState<ApiKeyStatusResponse | null>(null);
  const [isLoadingApiKeyStatus, setIsLoadingApiKeyStatus] = useState(false);
  const [isTokenVisible, setIsTokenVisible] = useState(false);
  const [isRotating, setIsRotating] = useState(false);
  const [isAbortingRotation, setIsAbortingRotation] = useState(false);
  const [isAbortDialogOpen, setIsAbortDialogOpen] = useState(false);
  const [isCompletingRotation, setIsCompletingRotation] = useState(false);
  const [isCompleteDialogOpen, setIsCompleteDialogOpen] = useState(false);
  const [newlyRotatedToken, setNewlyRotatedToken] = useState<RotateApiKeyResponse | null>(null);
  const [isNewTokenVisible, setIsNewTokenVisible] = useState(false);
  // eslint-disable-next-line react-x/use-state -- value intentionally unused, setter triggers re-renders for countdown
  const [, setCountdownTick] = useState(0);

  // Audit log state
  const [auditLog, setAuditLog] = useState<AuditEntry[]>([]);
  const [isLoadingAuditLog, setIsLoadingAuditLog] = useState(false);
  const [auditLogHasMore, setAuditLogHasMore] = useState(true);
  const auditLogObserver = useRef<IntersectionObserver | null>(null);
  const [expandedAuditEntry, setExpandedAuditEntry] = useState<number | null>(null);

  // Segments state
  const [segments, setSegments] = useState<Segment[]>([]);
  const [isLoadingSegments, setIsLoadingSegments] = useState(false);
  const [isSegmentDialogOpen, setIsSegmentDialogOpen] = useState(false);
  const [segmentName, setSegmentName] = useState('');
  const [segmentDescription, setSegmentDescription] = useState('');
  const [segmentError, setSegmentError] = useState('');
  const [isCreatingSegment, setIsCreatingSegment] = useState(false);

  // Delete segment dialog
  const [segmentToDelete, setSegmentToDelete] = useState<Segment | null>(null);
  const [isSegmentDeleteDialogOpen, setIsSegmentDeleteDialogOpen] = useState(false);
  const [isDeletingSegment, setIsDeletingSegment] = useState(false);

  // Drag and drop sensors
  const sensors = useSensors(
    useSensor(PointerSensor),
    useSensor(KeyboardSensor, {
      coordinateGetter: sortableKeyboardCoordinates,
    })
  );

  const handleDragEnd = async (event: DragEndEvent) => {
    const { active, over } = event;

    if (over && active.id !== over.id) {
      const oldIndex = environments.findIndex((env) => env.id === active.id);
      const newIndex = environments.findIndex((env) => env.id === over.id);
      const newEnvironments = arrayMove(environments, oldIndex, newIndex);

      // Optimistically update the UI
      queryClient.setQueryData(['environments', orgId, projectId], newEnvironments);

      // Save to backend
      if (orgId && projectId) {
        try {
          await reorderEnvironments(
            Number(orgId),
            Number(projectId),
            newEnvironments.map((env) => env.id)
          );
        } catch (err) {
          // Revert on error
          queryClient.setQueryData(['environments', orgId, projectId], environments);
          toast({
            title: 'Error',
            description: err instanceof ApiError ? err.message : 'Failed to reorder environments',
            variant: 'destructive',
          });
        }
      }
    }
  };

  // Determine active tab from URL
  const getActiveTab = (): Tab => {
    if (location.pathname.includes('/environments')) return 'environments';
    if (location.pathname.includes('/segments')) return 'segments';
    if (location.pathname.includes('/audit-log')) return 'audit-log';
    if (location.pathname.includes('/integrations')) return 'integrations';
    if (location.pathname.includes('/settings')) return 'settings';
    return 'flags';
  };
  const activeTab = getActiveTab();
  const isWebhooksIntegrationPage = location.pathname.includes('/integrations/webhooks');
  const isWebhookCreatePage = location.pathname.includes('/integrations/webhooks/new');
  const isWebhookEditPage = /\/integrations\/webhooks\/\d+\/edit$/.test(location.pathname);
  const parsedWebhookId = webhookId != null ? Number(webhookId) : undefined;
  const isSlackIntegrationPage = location.pathname.includes('/integrations/slack') && !/\/integrations\/slack\/\d+\/edit$/.test(location.pathname);
  const isSlackEditPage = /\/integrations\/slack\/\d+\/edit$/.test(location.pathname);
  const parsedSlackId = slackId != null ? Number(slackId) : undefined;

  const handleCopyApiKey = async (apiKey: string) => {
    if (await copyText(apiKey)) {
      toast({ title: 'Copied', description: 'API key copied to clipboard', variant: 'success' });
    } else {
      toast({ title: 'Could not copy', description: 'Show the API key, select it and copy it by hand.', variant: 'destructive' });
    }
  };

  const handleCopyFlagKey = async (key: string, e: React.MouseEvent) => {
    e.stopPropagation();
    if (!await copyText(key)) {
      toast({ title: 'Could not copy', description: 'Select the flag key and copy it by hand.', variant: 'destructive' });
      return;
    }
    setCopiedFlagKey(key);
    toast({ title: 'Copied to clipboard', variant: 'success' });
    setTimeout(() => { setCopiedFlagKey(null); }, 2000);
  };

  const handleToggleClick = (
    flagId: number,
    flagName: string,
    flagKey: string,
    envId: number,
    envName: string,
    envColor: string,
    currentEnabled: boolean
  ) => {
    setPendingToggle({ flagId, flagName, flagKey, envId, envName, envColor, currentEnabled });
  };

  const handleToggleFlag = async (flagId: number, envId: number, currentEnabled: boolean) => {
    if (!orgId || !projectId) return;

    // Close dialog first
    setPendingToggle(null);

    const newEnabled = !currentEnabled;

    try {
      // Get current rules first
      const currentRules = await getFlagRules(Number(orgId), Number(projectId), flagId, envId);
      const flag = flags.find(f => f.id === flagId);
      const rulesToUpdate: FlagRules = currentRules ?? {
        defaultValue: getDefaultValueForType(flag?.data.flagValueType ?? 'Boolean'),
        matchRules: [],
        enabled: false,
      };
      rulesToUpdate.enabled = newEnabled;

      await updateFlagRules(Number(orgId), Number(projectId), flagId, envId, rulesToUpdate);
      toast({
        title: newEnabled ? 'Flag enabled' : 'Flag disabled',
        variant: 'success',
      });
      // Refresh flag status
      void queryClient.invalidateQueries({ queryKey: ['flagEnabledStatus', orgId, projectId] });
    } catch (err) {
      toast({
        title: 'Failed to update flag',
        description: err instanceof ApiError ? err.message : 'Unknown error',
        variant: 'destructive',
      });
    }
  };

  const handleCreateFlag = async (e: React.SubmitEvent<HTMLFormElement>) => {
    e.preventDefault();
    if (!orgId || !projectId) return;

    setFlagError('');
    setIsCreatingFlag(true);

    try {
      const flagId = await createFlag(Number(orgId), Number(projectId), {
        key: flagKey,
        name: flagName,
        flagValueType: flagType,
        description: flagDescription || undefined,
      });
      toast({ title: 'Flag created', description: `${flagName} has been created.`, variant: 'success' });
      setIsFlagDialogOpen(false);
      setFlagName('');
      setFlagKey('');
      setFlagType('Boolean');
      setFlagDescription('');
      // Invalidate the flags list so it's fresh when navigating back
      void queryClient.invalidateQueries({ queryKey: ['flags', orgId, projectId] });
      // Navigate to the flag rules page
      void navigate(`/orgs/${orgId}/projects/${projectId}/flags/${flagId}`);
    } catch (err) {
      setFlagError(err instanceof ApiError ? err.message : 'Failed to create feature flag');
    } finally {
      setIsCreatingFlag(false);
    }
  };

  const handleRestoreFlag = async (flagId: number) => {
    if (!orgId || !projectId) return;
    setRestoringFlagId(flagId);
    try {
      await restoreFlag(Number(orgId), Number(projectId), flagId);
      void queryClient.invalidateQueries({ queryKey: ['flags', orgId, projectId] });
      void queryClient.invalidateQueries({ queryKey: ['archivedFlags', orgId, projectId] });
      void queryClient.invalidateQueries({ queryKey: ['flagEnabledStatus', orgId, projectId] });
      toast({ title: 'Flag restored', description: 'The feature flag has been restored.', variant: 'success' });
    } catch (err) {
      toast({
        title: 'Error',
        description: err instanceof ApiError ? err.message : 'Failed to restore flag',
        variant: 'destructive',
      });
    } finally {
      setRestoringFlagId(null);
    }
  };

  const handleCreateEnv = async (e: React.SubmitEvent<HTMLFormElement>) => {
    e.preventDefault();
    if (!orgId || !projectId) return;

    setEnvError('');
    setIsCreatingEnv(true);

    try {
      await createEnvironment(Number(orgId), Number(projectId), {
        name: envName,
        description: envDescription || undefined,
        color: envColor,
        sortOrder: 0,
      });
      toast({ title: 'Environment created', description: `${envName} has been created.`, variant: 'success' });
      setIsEnvDialogOpen(false);
      setEnvName('');
      setEnvDescription('');
      setEnvColor(COLOR_OPTIONS[0].value);
      await queryClient.invalidateQueries({ queryKey: ['environments', orgId, projectId] });
    } catch (err) {
      setEnvError(err instanceof ApiError ? err.message : 'Failed to create environment');
    } finally {
      setIsCreatingEnv(false);
    }
  };

  const openEditEnvDialog = (env: Environment) => {
    setEditingEnv(env);
    setEditEnvName(env.data.name);
    setEditEnvDescription(env.data.description ?? '');
    setEditEnvColor(env.data.color);
    setEditEnvError('');
    setIsEditEnvDialogOpen(true);
  };

  const handleEditEnv = async (e: React.SubmitEvent<HTMLFormElement>) => {
    e.preventDefault();
    if (!orgId || !projectId || !editingEnv) return;

    setEditEnvError('');
    setIsSavingEnv(true);

    try {
      await updateEnvironment(Number(orgId), Number(projectId), editingEnv.id, {
        name: editEnvName,
        description: editEnvDescription || undefined,
        color: editEnvColor,
        sortOrder: editingEnv.data.sortOrder,
      });
      toast({ title: 'Environment updated', description: `${editEnvName} has been updated.`, variant: 'success' });
      setIsEditEnvDialogOpen(false);
      setEditingEnv(null);
      await queryClient.invalidateQueries({ queryKey: ['environments', orgId, projectId] });
    } catch (err) {
      setEditEnvError(err instanceof ApiError ? err.message : 'Failed to update environment');
    } finally {
      setIsSavingEnv(false);
    }
  };

  const openDeleteEnvDialog = (env: Environment) => {
    setEnvToDelete(env);
    setIsEnvDeleteDialogOpen(true);
  };

  const handleDeleteEnv = async () => {
    if (!orgId || !projectId || !envToDelete) return;

    setIsDeletingEnv(true);
    try {
      await deleteEnvironment(Number(orgId), Number(projectId), envToDelete.id);
      toast({ title: 'Environment deleted', description: `${envToDelete.data.name} has been deleted.`, variant: 'success' });
      setIsEnvDeleteDialogOpen(false);
      setEnvToDelete(null);
      await queryClient.invalidateQueries({ queryKey: ['environments', orgId, projectId] });
    } catch (err) {
      toast({
        title: 'Error',
        description: err instanceof ApiError ? err.message : 'Failed to delete environment',
        variant: 'destructive',
      });
    } finally {
      setIsDeletingEnv(false);
    }
  };

  const handleSaveProjectSettings = async () => {
    if (!orgId || !projectId || !project) return;

    setIsSavingProject(true);
    try {
      await updateProject(Number(orgId), Number(projectId), { name: projectName, color: projectColor, flagKeyStyle: projectKeyStyle });
      await queryClient.invalidateQueries({ queryKey: ['project', orgId, projectId] });
      toast({ title: 'Settings saved', description: 'Project settings have been updated.', variant: 'success' });
    } catch (err) {
      toast({
        title: 'Error',
        description: err instanceof ApiError ? err.message : 'Failed to save settings',
        variant: 'destructive',
      });
    } finally {
      setIsSavingProject(false);
    }
  };

  // Fetch segments when tab changes
  useEffect(() => {
    const fetchSegmentsData = async () => {
      if (!orgId || !projectId || activeTab !== 'segments') return;

      setIsLoadingSegments(true);
      try {
        const segs = await getSegments(Number(orgId), Number(projectId));
        setSegments(segs);
      } catch (err) {
        console.error('Failed to fetch segments:', err);
        setSegments([]);
      } finally {
        setIsLoadingSegments(false);
      }
    };
    void fetchSegmentsData();
  }, [orgId, projectId, activeTab]);

  const handleCreateSegment = async (e: React.SubmitEvent<HTMLFormElement>) => {
    e.preventDefault();
    if (!orgId || !projectId) return;

    setSegmentError('');
    setIsCreatingSegment(true);

    try {
      const segmentId = await createSegment(Number(orgId), Number(projectId), {
        name: segmentName,
        description: segmentDescription || undefined,
        rules: [],
      });
      toast({ title: 'Segment created', description: `${segmentName} has been created.`, variant: 'success' });
      setIsSegmentDialogOpen(false);
      setSegmentName('');
      setSegmentDescription('');
      // Navigate to the segment detail page
      void navigate(`/orgs/${orgId}/projects/${projectId}/segments/${segmentId}`);
    } catch (err) {
      setSegmentError(err instanceof ApiError ? err.message : 'Failed to create segment');
    } finally {
      setIsCreatingSegment(false);
    }
  };

  const openDeleteSegmentDialog = (segment: Segment) => {
    setSegmentToDelete(segment);
    setIsSegmentDeleteDialogOpen(true);
  };

  const handleDeleteSegment = async () => {
    if (!orgId || !projectId || !segmentToDelete) return;

    setIsDeletingSegment(true);
    try {
      await deleteSegment(Number(orgId), Number(projectId), segmentToDelete.id);
      toast({ title: 'Segment deleted', description: `${segmentToDelete.data.name} has been deleted.`, variant: 'success' });
      setIsSegmentDeleteDialogOpen(false);
      setSegmentToDelete(null);
      // Refresh segments
      const segs = await getSegments(Number(orgId), Number(projectId));
      setSegments(segs);
    } catch (err) {
      toast({
        title: 'Error',
        description: err instanceof ApiError ? err.message : 'Failed to delete segment',
        variant: 'destructive',
      });
    } finally {
      setIsDeletingSegment(false);
    }
  };

  // Fetch API key status when environment is selected
  const fetchApiKeyStatus = useCallback(async (envId: number) => {
    if (!orgId || !projectId) return;

    setIsLoadingApiKeyStatus(true);
    try {
      const status = await getApiKeyStatus(Number(orgId), Number(projectId), envId);
      setApiKeyStatus(status);
    } catch (err) {
      console.error('Failed to fetch API key status:', err);
      setApiKeyStatus(null);
    } finally {
      setIsLoadingApiKeyStatus(false);
    }
  }, [orgId, projectId]);

  useEffect(() => {
    if (selectedEnvId && activeTab === 'environments') {
      void fetchApiKeyStatus(selectedEnvId);
    }
  }, [selectedEnvId, activeTab, fetchApiKeyStatus]);

  // Real-time countdown update for rotation expiry
  useEffect(() => {
    if (!apiKeyStatus?.rotation || !selectedEnvId) return;

    const rotation = apiKeyStatus.rotation;
    const checkExpiry = () => {
      const validUntil = new Date(rotation.oldKeyValidUntil);
      const now = new Date();
      if (now >= validUntil) {
        // Timer expired - refresh to get updated status
        void fetchApiKeyStatus(selectedEnvId);
        return true;
      }
      return false;
    };

    // Check immediately in case already expired
    if (checkExpiry()) return;

    const interval = setInterval(() => {
      if (checkExpiry()) {
        clearInterval(interval);
      } else {
        setCountdownTick(t => t + 1);
      }
    }, 1000); // Update every second for smooth countdown

    return () => clearInterval(interval);
  }, [apiKeyStatus?.rotation, selectedEnvId, fetchApiKeyStatus]);

  // Set initial environment when entering environments tab
  useEffect(() => {
    if (activeTab === 'environments' && environments.length > 0 && !selectedEnvId) {
      setSelectedEnvId(environments[0].id);
    }
  }, [activeTab, environments, selectedEnvId]);

  const selectedEnv = environments.find(e => e.id === selectedEnvId) ?? null;

  // Fetch audit log when tab is selected
  const refreshAuditLog = useCallback(async () => {
    if (!orgId || !projectId) return;

    setIsLoadingAuditLog(true);
    setAuditLog([]);
    try {
      const entries = await getAuditLog(Number(orgId), Number(projectId), 50, 0);
      setAuditLog(entries);
      setAuditLogHasMore(entries.length === 50);
    } catch (err) {
      console.error('Failed to fetch audit log:', err);
    } finally {
      setIsLoadingAuditLog(false);
    }
  }, [orgId, projectId]);

  useEffect(() => {
    if (activeTab === 'audit-log') {
      void refreshAuditLog();
    }
  }, [activeTab, refreshAuditLog]);

  const loadMoreAuditLog = useCallback(async () => {
    if (!orgId || !projectId || isLoadingAuditLog || !auditLogHasMore) return;

    setIsLoadingAuditLog(true);
    try {
      const entries = await getAuditLog(Number(orgId), Number(projectId), 50, auditLog.length);
      setAuditLog(prev => [...prev, ...entries]);
      setAuditLogHasMore(entries.length === 50);
    } catch (err) {
      console.error('Failed to load more audit log:', err);
    } finally {
      setIsLoadingAuditLog(false);
    }
  }, [orgId, projectId, isLoadingAuditLog, auditLogHasMore, auditLog.length]);

  // Infinite scroll observer for audit log
  const lastAuditLogRef = useCallback((node: HTMLElement | null) => {
    if (isLoadingAuditLog) return;
    if (auditLogObserver.current) auditLogObserver.current.disconnect();

    auditLogObserver.current = new IntersectionObserver(entries => {
      if (entries[0].isIntersecting && auditLogHasMore) {
        void loadMoreAuditLog();
      }
    });

    if (node) auditLogObserver.current.observe(node);
  }, [isLoadingAuditLog, auditLogHasMore, loadMoreAuditLog]);

  const getEntityTypeLabel = (type: AuditEntityType): string => {
    switch (type) {
      case 'Flag': return 'Feature Flag';
      case 'FlagRules': return 'Flag Rules';
      case 'ApiKey': return 'API Key';
      default: return type;
    }
  };

  const getDetailsFromEntry = (entry: AuditEntry): string => {
    try {
      const value = entry.afterValue ?? entry.beforeValue;
      if (!value) return `ID: ${entry.entityId}`;
      const parsed = JSON.parse(value) as { name?: string; key?: string };
      return parsed.name ?? parsed.key ?? `ID: ${entry.entityId}`;
    } catch {
      return `ID: ${entry.entityId}`;
    }
  };

  const formatJsonValue = (value: string | undefined): React.ReactNode => {
    if (!value) return <span className="text-muted-foreground italic">No data</span>;
    try {
      const parsed: unknown = JSON.parse(value);
      return (
        <pre className="text-xs bg-muted p-3 rounded overflow-x-auto max-h-64 overflow-y-auto">
          {JSON.stringify(parsed, null, 2)}
        </pre>
      );
    } catch {
      return <pre className="text-xs bg-muted p-3 rounded">{value}</pre>;
    }
  };

  const handleRotateApiKey = async () => {
    if (!orgId || !projectId || !selectedEnvId) return;

    setIsRotating(true);
    try {
      const result = await rotateApiKey(Number(orgId), Number(projectId), selectedEnvId, { leewayHours: 24 });
      setNewlyRotatedToken(result);
      setIsNewTokenVisible(true);
      toast({ title: 'API key rotated', description: 'New key is active. Old key will remain valid for 24 hours.', variant: 'success' });
      // Refresh status
      await fetchApiKeyStatus(selectedEnvId);
    } catch (err) {
      toast({
        title: 'Error',
        description: err instanceof ApiError ? err.message : 'Failed to rotate API key',
        variant: 'destructive',
      });
    } finally {
      setIsRotating(false);
    }
  };

  const handleAbortRotation = async () => {
    if (!orgId || !projectId || !selectedEnvId) return;

    setIsAbortingRotation(true);
    try {
      const result = await abortApiKeyRotation(Number(orgId), Number(projectId), selectedEnvId);
      if (result.warning) {
        toast({ title: 'Rotation aborted', description: result.warning, variant: 'default' });
      } else {
        toast({ title: 'Rotation aborted', description: 'Old key has been restored as primary.', variant: 'success' });
      }
      setNewlyRotatedToken(null);
      // Refresh status
      await fetchApiKeyStatus(selectedEnvId);
    } catch (err) {
      toast({
        title: 'Error',
        description: err instanceof ApiError ? err.message : 'Failed to abort rotation',
        variant: 'destructive',
      });
    } finally {
      setIsAbortingRotation(false);
    }
  };

  const handleCompleteRotation = async () => {
    if (!orgId || !projectId || !selectedEnvId) return;

    setIsCompletingRotation(true);
    try {
      await completeApiKeyRotation(Number(orgId), Number(projectId), selectedEnvId);
      toast({ title: 'Rotation completed', description: 'Old key has been revoked immediately.', variant: 'success' });
      setNewlyRotatedToken(null);
      // Refresh status
      await fetchApiKeyStatus(selectedEnvId);
    } catch (err) {
      toast({
        title: 'Error',
        description: err instanceof ApiError ? err.message : 'Failed to complete rotation',
        variant: 'destructive',
      });
    } finally {
      setIsCompletingRotation(false);
    }
  };

  const handleDelete = async () => {
    if (!orgId || !projectId) return;

    setIsDeleting(true);
    try {
      await deleteProject(Number(orgId), Number(projectId));
      toast({ title: 'Project deleted', description: 'The project has been deleted.', variant: 'success' });
      void navigate(`/orgs/${orgId}`);
    } catch (err) {
      toast({
        title: 'Error',
        description: err instanceof ApiError ? err.message : 'Failed to delete project',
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
        <Skeleton className="h-96 w-full" />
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
      {/* Mobile: Tab Dropdown */}
      <div className="sm:hidden mb-4">
        <Select
          value={activeTab}
          onValueChange={(value) => {
            const tab = TABS.find(t => t.id === value);
            if (tab) void navigate(`/orgs/${orgId}/projects/${projectId}${tab.path}`);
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
            {TABS.filter((tab) => {
              if (tab.id === 'audit-log' && !canReadAuditLog) return false;
              if (tab.id === 'integrations' && !canUpdateProject) return false;
              if (tab.id === 'settings' && !canUpdateProject) return false;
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
          {TABS.filter((tab) => {
            // Filter tabs based on permissions
            if (tab.id === 'audit-log' && !canReadAuditLog) return false;
            if (tab.id === 'integrations' && !canUpdateProject) return false;
            if (tab.id === 'settings' && !canUpdateProject) return false;
            return true;
          }).map((tab) => (
            <Link
              key={tab.id}
              to={`/orgs/${orgId}/projects/${projectId}${tab.path}`}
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

      {/* Feature Flags Tab */}
      {activeTab === 'flags' && (
        <div>
          <SdkConnectionPrompt
            orgId={Number(orgId)}
            projectId={Number(projectId)}
            environments={environments}
          />

          <div className="mb-6 flex items-center justify-between">
            <div>
              <h2 className="text-lg font-semibold">Feature Flags</h2>
              <p className="text-sm text-muted-foreground">Manage flags for {project.data.name}</p>
            </div>
            {canCreateFlag && flagView === 'active' && (
              <Dialog open={isFlagDialogOpen} onOpenChange={(open) => {
                setIsFlagDialogOpen(open);
                if (!open) {
                  setFlagName('');
                  setFlagKey('');
                  setFlagType('Boolean');
                  setFlagDescription('');
                  setFlagError('');
                }
              }}>
                <DialogTrigger asChild>
                  <Button size="sm" className="bg-primary hover:bg-primary-dark">
                    <Plus className="w-4 h-4" />
                    <span className="hidden sm:inline">New Feature Flag</span>
                  </Button>
                </DialogTrigger>
              <DialogContent>
                <form onSubmit={handleCreateFlag}>
                  <DialogHeader>
                    <DialogTitle>Create Feature Flag</DialogTitle>
                    <DialogDescription>Add a new feature flag to control feature rollout.</DialogDescription>
                  </DialogHeader>
                  <div className="space-y-4 py-4">
                    {flagError && <Alert variant="destructive"><AlertDescription>{flagError}</AlertDescription></Alert>}
                    <div className="space-y-2">
                      <Label htmlFor="flagName">Name</Label>
                      <Input
                        id="flagName"
                        placeholder="My Feature"
                        value={flagName}
                        onChange={(e) => {
                          setFlagName(e.target.value);
                          setFlagKey(nameToKey(e.target.value, project.data.flagKeyStyle));
                        }}
                        required
                      />
                    </div>
                    <div className="space-y-2">
                      <div className="flex items-center gap-1.5">
                        <Label htmlFor="flagKey">Key</Label>
                        <InfoTooltip text="Key format can be changed in project settings" />
                      </div>
                      <Input
                        id="flagKey"
                        placeholder={keyPlaceholder(project.data.flagKeyStyle)}
                        value={flagKey}
                        onChange={(e) => { setFlagKey(sanitizeKey(e.target.value, project.data.flagKeyStyle)); }}
                        required
                      />
                      <p className="text-xs text-muted-foreground">Used in your code to reference this flag</p>
                    </div>
                    <div className="space-y-2">
                      <Label htmlFor="flagType">Type</Label>
                      <Select value={flagType} onValueChange={(v) => { setFlagType(v as FlagValueType); }}>
                        <SelectTrigger>
                          <SelectValue />
                        </SelectTrigger>
                        <SelectContent>
                          <SelectItem value="Boolean">Boolean</SelectItem>
                          <SelectItem value="String">String</SelectItem>
                          <SelectItem value="Integer">Integer</SelectItem>
                          <SelectItem value="Decimal">Decimal</SelectItem>
                          <SelectItem value="Object">Object (JSON)</SelectItem>
                        </SelectContent>
                      </Select>
                    </div>
                    <div className="space-y-2">
                      <Label htmlFor="flagDesc">Description (optional)</Label>
                      <Input
                        id="flagDesc"
                        placeholder="What this flag controls..."
                        value={flagDescription}
                        onChange={(e) => { setFlagDescription(e.target.value); }}
                      />
                    </div>
                  </div>
                  <DialogFooter>
                    <Button type="button" variant="outline" onClick={() => { setIsFlagDialogOpen(false); setFlagName(''); setFlagKey(''); setFlagType('Boolean'); setFlagDescription(''); setFlagError(''); }}>Cancel</Button>
                    <Button type="submit" className="bg-primary hover:bg-primary-dark" disabled={isCreatingFlag}>
                      {isCreatingFlag ? 'Creating...' : 'Create'}
                    </Button>
                  </DialogFooter>
                </form>
              </DialogContent>
            </Dialog>
            )}
          </div>

          {/* Search (full-width on small, inline on wide) */}
          {flagView === 'active' && (totalFlags > 0 || flagSearch || searchInput) && (
            <div className="relative mb-3 sm:hidden">
              <Search className="absolute left-3 top-1/2 -translate-y-1/2 w-4 h-4 text-muted-foreground" />
              <Input
                placeholder="Search flags..."
                value={searchInput}
                onChange={(e) => setSearchInput(e.target.value)}
                className="pl-9"
              />
            </div>
          )}
          {flagView === 'archived' && (
            <div className="relative mb-3 sm:hidden">
              <Search className="absolute left-3 top-1/2 -translate-y-1/2 w-4 h-4 text-muted-foreground" />
              <Input
                placeholder="Search archived..."
                value={archivedSearchInput}
                onChange={(e) => setArchivedSearchInput(e.target.value)}
                className="pl-9"
              />
            </div>
          )}

          {/* Active / Archived toggle + search (inline on wide) + pagination */}
          <div className="mb-4 flex items-center justify-between gap-3">
            <div className="flex items-center gap-3">
              <div className="inline-flex items-center rounded-lg border border-border p-0.5 shrink-0">
              <button
                onClick={() => { setFlagView('active'); setArchivedSearchInput(''); setArchivedPage(0); }}
                className={cn(
                  'px-3 py-1 text-sm rounded-md transition-colors',
                  flagView === 'active'
                    ? 'bg-muted text-foreground'
                    : 'text-muted-foreground hover:text-foreground'
                )}
              >
                Active
              </button>
              <button
                onClick={() => { setFlagView('archived'); }}
                className={cn(
                  'px-3 py-1 text-sm rounded-md transition-colors',
                  flagView === 'archived'
                    ? 'bg-muted text-foreground'
                    : 'text-muted-foreground hover:text-foreground'
                )}
              >
                Archived
              </button>
              </div>
              {/* Search inline on wide screens */}
              {flagView === 'active' && (totalFlags > 0 || flagSearch || searchInput) && (
                <div className="relative hidden sm:block w-[220px]">
                  <Search className="absolute left-3 top-1/2 -translate-y-1/2 w-4 h-4 text-muted-foreground" />
                  <Input
                    placeholder="Search flags..."
                    value={searchInput}
                    onChange={(e) => setSearchInput(e.target.value)}
                    className="pl-9"
                  />
                </div>
              )}
              {flagView === 'archived' && (
                <div className="relative hidden sm:block w-[220px]">
                  <Search className="absolute left-3 top-1/2 -translate-y-1/2 w-4 h-4 text-muted-foreground" />
                  <Input
                    placeholder="Search archived..."
                    value={archivedSearchInput}
                    onChange={(e) => setArchivedSearchInput(e.target.value)}
                    className="pl-9"
                  />
                </div>
              )}
            </div>
            {/* Pagination info */}
            {flagView === 'active' && totalFlags > 0 && (
              <div className="flex items-center gap-3">
                <span className="text-sm text-muted-foreground whitespace-nowrap">
                  Showing {flagPage * FLAG_PAGE_SIZE + 1}-{Math.min((flagPage + 1) * FLAG_PAGE_SIZE, totalFlags)} of {totalFlags} flags
                </span>
                {totalFlagPages > 1 && (
                  <div className="flex items-center gap-1">
                    <Button
                      variant="outline"
                      size="sm"
                      onClick={() => setFlagPage(p => p - 1)}
                      disabled={flagPage === 0 || isFlagsLoading}
                    >
                      <ChevronLeft className="w-4 h-4" />
                      Previous
                    </Button>
                    <span className="text-sm text-muted-foreground px-2 whitespace-nowrap">
                      Page {flagPage + 1} of {totalFlagPages}
                    </span>
                    <Button
                      variant="outline"
                      size="sm"
                      onClick={() => setFlagPage(p => p + 1)}
                      disabled={flagPage >= totalFlagPages - 1 || isFlagsLoading}
                    >
                      Next
                      <ChevronRight className="w-4 h-4" />
                    </Button>
                  </div>
                )}
              </div>
            )}
            {flagView === 'archived' && totalArchivedFlags > 0 && (
              <div className="flex items-center gap-3">
                <span className="text-sm text-muted-foreground whitespace-nowrap">
                  Showing {archivedPage * FLAG_PAGE_SIZE + 1}-{Math.min((archivedPage + 1) * FLAG_PAGE_SIZE, totalArchivedFlags)} of {totalArchivedFlags} archived
                </span>
                {totalArchivedPages > 1 && (
                  <div className="flex items-center gap-1">
                    <Button
                      variant="outline"
                      size="sm"
                      onClick={() => setArchivedPage(p => p - 1)}
                      disabled={archivedPage === 0 || isArchivedFlagsLoading}
                    >
                      <ChevronLeft className="w-4 h-4" />
                      Previous
                    </Button>
                    <span className="text-sm text-muted-foreground px-2 whitespace-nowrap">
                      Page {archivedPage + 1} of {totalArchivedPages}
                    </span>
                    <Button
                      variant="outline"
                      size="sm"
                      onClick={() => setArchivedPage(p => p + 1)}
                      disabled={archivedPage >= totalArchivedPages - 1 || isArchivedFlagsLoading}
                    >
                      Next
                      <ChevronRight className="w-4 h-4" />
                    </Button>
                  </div>
                )}
              </div>
            )}
          </div>

          {/* Active flags view */}
          {flagView === 'active' && (
            <>
              {totalFlags === 0 && !flagSearch ? (
                <Card>
                  <CardContent className="p-0">
                    <EmptyState
                      title="No feature flags yet"
                      description="Create feature flags to control feature rollout across environments."
                    >
                      <div className="flex flex-col items-center gap-3">
                        {canCreateFlag && (
                          <Button className="bg-primary hover:bg-primary-dark" onClick={() => { setIsFlagDialogOpen(true); }}>
                            <Plus className="w-4 h-4" />
                            Create Feature Flag
                          </Button>
                        )}
                        {canCreateFlag && (
                          <Button
                            variant="ghost"
                            size="sm"
                            className="text-muted-foreground"
                            onClick={() => setFlagView('archived')}
                          >
                            <RotateCcw className="w-3.5 h-3.5" />
                            View archived flags
                          </Button>
                        )}
                      </div>
                    </EmptyState>
                  </CardContent>
                </Card>
              ) : totalFlags === 0 && flagSearch ? (
                <Card>
                  <CardContent className="py-12 text-center">
                    <p className="text-muted-foreground">No matching flags</p>
                  </CardContent>
                </Card>
              ) : (
                <>
                  {/* Mobile Card View - Shows on small screens */}
                  <div className="block md:hidden space-y-3">
                    {flags.map((flag) => (
                      <Card
                        key={flag.id}
                        className="cursor-pointer hover:border-primary/50 transition-colors"
                        onClick={() => navigate(`/orgs/${orgId}/projects/${projectId}/flags/${flag.id}`)}
                      >
                        <CardContent className="p-4">
                          <div className="flex items-start justify-between gap-3">
                            <div className="min-w-0 flex-1">
                              <div className="font-medium truncate">{flag.data.name}</div>
                              <div className="flex items-center gap-2 mt-1">
                                <code className="text-xs text-muted-foreground bg-muted px-1.5 py-0.5 rounded truncate max-w-[150px]">
                                  {flag.data.key}
                                </code>
                                <Badge variant="secondary" className="text-xs shrink-0">
                                  {flag.data.flagValueType}
                                </Badge>
                              </div>
                            </div>
                            <ChevronRight className="w-4 h-4 text-muted-foreground shrink-0 mt-1" />
                          </div>
                          {/* Environment status indicators */}
                          <div className="flex flex-wrap gap-2 mt-3 pt-3 border-t border-border">
                            {environments.map((env) => {
                              const status = flagEnabledStatus[`${flag.id}-${env.id}`];
                              const isEnabled = status?.enabled ?? false;
                              return (
                                <div key={env.id} className="flex items-center gap-1 text-xs">
                                  <div className="w-2 h-2 rounded-[2px]" style={{ backgroundColor: env.data.color }} />
                                  <span className="text-muted-foreground">{env.data.name.slice(0, 4)}</span>
                                  <Switch checked={isEnabled} disabled />
                                  {status?.hasTargetingRules && (
                                    <span title="Has targeting rules"><Goal className="w-3 h-3 text-muted-foreground shrink-0" /></span>
                                  )}
                                  {status?.hasRollout && (
                                    <span title="Has rollout variants"><Percent className="w-3 h-3 text-muted-foreground shrink-0" /></span>
                                  )}
                                </div>
                              );
                            })}
                          </div>
                        </CardContent>
                      </Card>
                    ))}
                  </div>

                  {/* Desktop Table View - Hidden on small screens */}
                  <Card className="hidden md:block">
                    <CardContent className="p-0">
                      <Table>
                        <TableHeader>
                          <TableRow>
                            <TableHead>Flag</TableHead>
                            <TableHead>Key</TableHead>
                            <TableHead>Type</TableHead>
                            {environments.map((env) => (
                              <TableHead key={env.id} className="text-center w-24">
                                <div className="flex items-center justify-center gap-1.5">
                                  <span
                                    className="w-2 h-2 shrink-0 rounded-[2px]"
                                    style={{ backgroundColor: env.data.color }}
                                  />
                                  <span>{env.data.name}</span>
                                </div>
                              </TableHead>
                            ))}
                            <TableHead className="w-10"><span className="sr-only">View</span></TableHead>
                          </TableRow>
                        </TableHeader>
                        <TableBody>
                          {flags.map((flag) => (
                            <TableRow
                              key={flag.id}
                              className="cursor-pointer hover:bg-muted/50 group"
                              onClick={() => navigate(`/orgs/${orgId}/projects/${projectId}/flags/${flag.id}`)}
                            >
                              <TableCell>
                                <div className="font-medium">{flag.data.name}</div>
                                {flag.data.description && (
                                  <div className="font-sans text-sm text-muted-foreground truncate max-w-xs">
                                    {flag.data.description}
                                  </div>
                                )}
                              </TableCell>
                              <TableCell>
                                <button
                                  onClick={(e) => handleCopyFlagKey(flag.data.key, e)}
                                  className="inline-flex items-center gap-2 text-sm text-muted-foreground hover:text-foreground transition-colors"
                                  title="Click to copy"
                                >
                                  <code>{flag.data.key}</code>
                                  {copiedFlagKey === flag.data.key ? (
                                    <Check className="w-3 h-3 text-primary" />
                                  ) : (
                                    <Copy className="w-3 h-3" />
                                  )}
                                </button>
                              </TableCell>
                              <TableCell>
                                <Badge variant="secondary">{flag.data.flagValueType}</Badge>
                              </TableCell>
                              {environments.map((env) => {
                                const statusKey = `${flag.id}-${env.id}`;
                                const status = flagEnabledStatus[statusKey];
                                const isEnabled = status?.enabled ?? false;
                                return (
                                  <TableCell
                                    key={env.id}
                                    className="text-center"
                                    onClick={(e) => { e.stopPropagation(); }}
                                  >
                                    <div className="relative flex items-center justify-center">
                                      <Switch
                                        checked={isEnabled}
                                        onCheckedChange={() => handleToggleClick(flag.id, flag.data.name, flag.data.key, env.id, env.data.name, env.data.color, isEnabled)}
                                        
                                      />
                                      {status && (status.hasTargetingRules || status.hasRollout) && (
                                        <div className="absolute left-[calc(50%+24px)] flex items-center gap-1">
                                          {status.hasTargetingRules && (
                                            <span title="Has targeting rules"><Goal className="w-3 h-3 text-muted-foreground" /></span>
                                          )}
                                          {status.hasRollout && (
                                            <span title="Has rollout variants"><Percent className="w-3 h-3 text-muted-foreground" /></span>
                                          )}
                                        </div>
                                      )}
                                    </div>
                                  </TableCell>
                                );
                              })}
                              <TableCell>
                                <ChevronRight className="w-4 h-4 text-muted-foreground group-hover:text-foreground transition-colors" />
                              </TableCell>
                            </TableRow>
                          ))}
                        </TableBody>
                      </Table>
                    </CardContent>
                  </Card>
                </>
              )}
            </>
          )}

          {/* Archived flags view */}
          {flagView === 'archived' && (
            <>
              <Alert className="mb-4">
                <AlertDescription>
                  Showing archived flags. These flags are inactive and can be restored.
                </AlertDescription>
              </Alert>
              {isArchivedFlagsLoading && archivedFlags.length === 0 ? (
                <div className="space-y-3">
                  <Skeleton className="h-16 w-full" />
                  <Skeleton className="h-16 w-full" />
                  <Skeleton className="h-16 w-full" />
                </div>
              ) : archivedFlags.length === 0 ? (
                <Card>
                  <CardContent className="py-12 text-center">
                    <p className="text-muted-foreground">
                      {archivedSearch ? 'No matching archived flags' : 'No archived flags'}
                    </p>
                  </CardContent>
                </Card>
              ) : (
                <div className="space-y-2">
                  {archivedFlags.map((df) => (
                    <Card key={df.id}>
                      <CardContent className="p-4 flex items-center justify-between">
                        <div>
                          <div className="font-medium text-sm">{df.data.name}</div>
                          <div className="flex items-center gap-2 mt-0.5">
                            <code className="text-xs text-muted-foreground bg-muted px-1.5 py-0.5 rounded">{df.data.key}</code>
                            <Badge variant="secondary" className="text-xs">{df.data.flagValueType}</Badge>
                          </div>
                          <div className="text-xs text-muted-foreground mt-1">
                            Archived {formatRelativeTime(df.deletedAt)}
                            {df.deletedBy && ` by ${df.deletedBy.firstName} ${df.deletedBy.lastName}`}
                          </div>
                        </div>
                        {canCreateFlag && (
                          <Button
                            variant="outline"
                            size="sm"
                            onClick={() => { void handleRestoreFlag(df.id); }}
                            disabled={restoringFlagId === df.id}
                          >
                            <RotateCcw className="w-3.5 h-3.5" />
                            {restoringFlagId === df.id ? 'Restoring...' : 'Restore'}
                          </Button>
                        )}
                      </CardContent>
                    </Card>
                  ))}
                </div>
              )}
            </>
          )}
        </div>
      )}

      {/* Environments Tab */}
      {activeTab === 'environments' && (
        <div>
          <div className="mb-6 flex items-center justify-between">
            <div>
              <h2 className="text-lg font-semibold">Environments</h2>
              <p className="text-sm text-muted-foreground">Deployment environments for {project.data.name}</p>
            </div>
            {canCreateEnv && (
              <Dialog open={isEnvDialogOpen} onOpenChange={(open) => {
                setIsEnvDialogOpen(open);
                if (!open) {
                  setEnvName('');
                  setEnvDescription('');
                  setEnvColor(COLOR_OPTIONS[0].value);
                  setEnvError('');
                }
              }}>
                <DialogTrigger asChild>
                  <Button className="bg-primary hover:bg-primary-dark">
                    <Plus className="w-4 h-4" />
                    New Environment
                  </Button>
                </DialogTrigger>
              <DialogContent>
                <form onSubmit={handleCreateEnv}>
                  <DialogHeader>
                    <DialogTitle>Create Environment</DialogTitle>
                    <DialogDescription>Add a new environment like development, staging, or production.</DialogDescription>
                  </DialogHeader>
                  <div className="space-y-4 py-4">
                    {envError && <Alert variant="destructive"><AlertDescription>{envError}</AlertDescription></Alert>}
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
                              <div className="w-4 h-4 rounded-[2px]" style={{ backgroundColor: envColor }} />
                              {COLOR_OPTIONS.find(c => c.value === envColor)?.label}
                            </div>
                          </SelectValue>
                        </SelectTrigger>
                        <SelectContent>
                          {COLOR_OPTIONS.map((color) => (
                            <SelectItem key={color.value} value={color.value}>
                              <div className="flex items-center gap-2">
                                <div className="w-4 h-4 rounded-[2px]" style={{ backgroundColor: color.value }} />
                                {color.label}
                              </div>
                            </SelectItem>
                          ))}
                        </SelectContent>
                      </Select>
                    </div>
                  </div>
                  <DialogFooter>
                    <Button type="button" variant="outline" onClick={() => { setIsEnvDialogOpen(false); }}>Cancel</Button>
                    <Button type="submit" className="bg-primary hover:bg-primary-dark" disabled={isCreatingEnv}>
                      {isCreatingEnv ? 'Creating...' : 'Create'}
                    </Button>
                  </DialogFooter>
                </form>
              </DialogContent>
            </Dialog>
            )}
          </div>

          {environments.length === 0 ? (
            <Card>
              <CardContent className="p-0">
                <EmptyState
                  title="No environments yet"
                  description="Create environments like development, staging, and production to configure flag rules."
                >
                  {canCreateEnv && (
                    <Button className="bg-primary hover:bg-primary-dark" onClick={() => { setIsEnvDialogOpen(true); }}>
                      <Plus className="w-4 h-4" />
                      Create Environment
                    </Button>
                  )}
                </EmptyState>
              </CardContent>
            </Card>
          ) : (
            <Card>
              {/* Mobile: Environment Dropdown */}
              <div className="sm:hidden p-4 border-b border-border">
                <Select
                  value={selectedEnvId?.toString()}
                  onValueChange={(value) => {
                    setSelectedEnvId(Number(value));
                    setIsTokenVisible(false);
                    setNewlyRotatedToken(null);
                  }}
                >
                  <SelectTrigger className="w-full">
                    <SelectValue>
                      {selectedEnv && (
                        <div className="flex items-center gap-2">
                          <div className="w-2.5 h-2.5 rounded-[2px]" style={{ backgroundColor: selectedEnv.data.color }} />
                          {selectedEnv.data.name}
                        </div>
                      )}
                    </SelectValue>
                  </SelectTrigger>
                  <SelectContent>
                    {environments.map((env) => (
                      <SelectItem key={env.id} value={env.id.toString()}>
                        <div className="flex items-center gap-2">
                          <div className="w-2.5 h-2.5 rounded-[2px]" style={{ backgroundColor: env.data.color }} />
                          {env.data.name}
                        </div>
                      </SelectItem>
                    ))}
                  </SelectContent>
                </Select>
              </div>

              {/* Desktop: Environment Tabs (with drag-and-drop) */}
              <DndContext
                sensors={sensors}
                collisionDetection={closestCenter}
                onDragEnd={handleDragEnd}
              >
                <div className="hidden sm:block border-b border-border">
                  <div className="flex">
                    <SortableContext
                      items={environments.map((env) => env.id)}
                      strategy={horizontalListSortingStrategy}
                    >
                      {environments.map((env) => {
                        const isSelected = selectedEnvId === env.id;
                        return (
                          <SortableEnvTab
                            key={env.id}
                            env={env}
                            isSelected={isSelected}
                            onClick={() => {
                              setSelectedEnvId(env.id);
                              setIsTokenVisible(false);
                              setNewlyRotatedToken(null);
                            }}
                          />
                        );
                      })}
                    </SortableContext>
                  </div>
                </div>
              </DndContext>

              {/* Selected Environment Details */}
              {selectedEnv && (
                  <div
                    className="p-4 sm:p-5"
                  >
                    {/* Environment Settings */}
                    <div className="mb-8">
                      <div className="flex items-center justify-between mb-4">
                        <h3 className="text-lg font-medium">Environment Settings</h3>
                        {canManageEnv && (
                          <div className="flex gap-2">
                            <Button variant="outline" size="sm" onClick={() => { openEditEnvDialog(selectedEnv); }}>
                              <Pencil className="w-4 h-4" />
                              Edit
                            </Button>
                            <Button variant="outline" size="sm" className="text-destructive hover:text-destructive" onClick={() => { openDeleteEnvDialog(selectedEnv); }}>
                              <Trash2 className="w-4 h-4" />
                              Delete
                            </Button>
                          </div>
                        )}
                      </div>
                      <div className="grid grid-cols-1 sm:grid-cols-3 gap-4 text-sm">
                        <div>
                          <span className="text-muted-foreground">Name</span>
                          <p className="font-medium">{selectedEnv.data.name}</p>
                        </div>
                        <div>
                          <span className="text-muted-foreground">Description</span>
                          <p className="font-medium">{selectedEnv.data.description ?? '—'}</p>
                        </div>
                        <div>
                          <span className="text-muted-foreground">Color</span>
                          <div className="flex items-center gap-2 mt-1">
                            <div className="w-4 h-4 rounded-[2px]" style={{ backgroundColor: selectedEnv.data.color }} />
                            <span className="font-medium">{COLOR_OPTIONS.find(c => c.value === selectedEnv.data.color)?.label ?? 'Custom'}</span>
                          </div>
                        </div>
                      </div>
                    </div>

                    {/* API Key Section */}
                    <div>
                      <h3 className="text-lg font-medium mb-4">API Key</h3>

                      {isLoadingApiKeyStatus ? (
                        <div className="space-y-3">
                          <Skeleton className="h-12 w-full" />
                        </div>
                      ) : apiKeyStatus ? (
                        <div className="space-y-4">
                          {/* Show newly rotated token if available */}
                          {newlyRotatedToken && (
                            <Alert className="bg-primary/10 border-primary">
                              <Key className="w-4 h-4" />
                              <AlertDescription>
                                <div className="space-y-2">
                                  <p className="font-medium">New API key generated!</p>
                                  <div className="flex items-center gap-2">
                                    <code className="min-w-0 flex-1 text-sm bg-muted px-3 py-2 rounded font-mono truncate sm:break-all sm:whitespace-normal">
                                      {isNewTokenVisible ? newlyRotatedToken.newToken : `${newlyRotatedToken.tokenPrefix}${'•'.repeat(newlyRotatedToken.newToken.length - newlyRotatedToken.tokenPrefix.length)}`}
                                    </code>
                                    <Button
                                      variant="outline"
                                      size="icon"
                                      className="shrink-0"
                                      onClick={() => { setIsNewTokenVisible(!isNewTokenVisible); }}
                                      title={isNewTokenVisible ? 'Hide token' : 'Show token'}
                                    >
                                      {isNewTokenVisible ? <EyeOff className="w-4 h-4" /> : <Eye className="w-4 h-4" />}
                                    </Button>
                                    <Button
                                      variant="outline"
                                      size="icon"
                                      className="shrink-0"
                                      onClick={() => { void handleCopyApiKey(newlyRotatedToken.newToken); }}
                                      title="Copy token"
                                    >
                                      <Copy className="w-4 h-4" />
                                    </Button>
                                  </div>
                                </div>
                              </AlertDescription>
                            </Alert>
                          )}

                          {/* Current primary key */}
                          <div className="space-y-2">
                            <Label>Token</Label>
                            <div className="flex items-center gap-2">
                              <code className="text-sm text-muted-foreground bg-muted px-2 py-1 rounded font-mono min-w-0 truncate">
                                {isTokenVisible ? apiKeyStatus.token : `${apiKeyStatus.tokenPrefix}${'•'.repeat(apiKeyStatus.token.length - apiKeyStatus.tokenPrefix.length)}`}
                              </code>
                              <button
                                onClick={() => { setIsTokenVisible(!isTokenVisible); }}
                                className="p-1 hover:bg-muted rounded text-muted-foreground hover:text-foreground shrink-0"
                                title={isTokenVisible ? 'Hide token' : 'Show token'}
                              >
                                {isTokenVisible ? <EyeOff className="w-3.5 h-3.5" /> : <Eye className="w-3.5 h-3.5" />}
                              </button>
                              <button
                                onClick={() => { void handleCopyApiKey(apiKeyStatus.token); }}
                                className="p-1 hover:bg-muted rounded text-muted-foreground hover:text-foreground shrink-0"
                                title="Copy token"
                              >
                                <Copy className="w-3.5 h-3.5" />
                              </button>
                            </div>
                          </div>

                          <div className="text-sm text-muted-foreground">
                            Last used: {apiKeyStatus.lastUsedAt ? formatRelativeTime(apiKeyStatus.lastUsedAt) : 'Never'}
                          </div>

                          {/* Rotation controls */}
                          {canManageApiKey && (
                            <div className="pt-4 border-t">
                              {apiKeyStatus.rotation ? (
                                // Rotation in progress
                                <Alert variant="warning">
                                  <RefreshCw className="w-4 h-4" />
                                  <AlertDescription>
                                    <div className="flex flex-col sm:flex-row sm:items-center sm:justify-between gap-3">
                                      <div>
                                        <p className="font-medium">Rotation in progress</p>
                                        <p className="text-sm">Old key expires {formatCountdown(apiKeyStatus.rotation.oldKeyValidUntil)}</p>
                                        {apiKeyStatus.rotation.newKeyUsed && (
                                          <p className="text-sm">New key has been used by clients</p>
                                        )}
                                      </div>
                                      <div className="flex flex-col sm:flex-row gap-2 shrink-0">
                                        <Button
                                          variant="outline"
                                          size="sm"
                                          onClick={() => setIsCompleteDialogOpen(true)}
                                          disabled={isCompletingRotation}
                                        >
                                          {isCompletingRotation ? 'Revoking...' : 'Revoke Immediately'}
                                        </Button>
                                        <Button
                                          variant="outline"
                                          size="sm"
                                          onClick={() => setIsAbortDialogOpen(true)}
                                          disabled={isAbortingRotation}
                                        >
                                          {isAbortingRotation ? 'Aborting...' : 'Abort Rotation'}
                                        </Button>
                                      </div>
                                    </div>
                                  </AlertDescription>
                                </Alert>
                              ) : (
                                // No rotation - show rotate button
                                <div className="flex flex-col sm:flex-row sm:items-center sm:justify-between gap-3">
                                  <div>
                                    <p className="font-medium text-sm">Rotate API Key</p>
                                    <p className="text-sm text-muted-foreground">Generates a new key. Old key remains valid for 24 hours.</p>
                                  </div>
                                  <Button
                                    variant="outline"
                                    className="shrink-0 w-fit"
                                    onClick={handleRotateApiKey}
                                    disabled={isRotating}
                                  >
                                    <RefreshCw className={cn("w-4 h-4", isRotating && "animate-spin")} />
                                    {isRotating ? 'Rotating...' : 'Rotate Key'}
                                  </Button>
                                </div>
                              )}
                            </div>
                          )}
                        </div>
                      ) : (
                        <p className="text-muted-foreground text-sm">No API key found for this environment.</p>
                      )}
                    </div>
                  </div>
              )}
            </Card>
          )}

          {/* Edit Environment Dialog */}
          <Dialog open={isEditEnvDialogOpen} onOpenChange={(open) => {
            setIsEditEnvDialogOpen(open);
            if (!open) {
              setEditingEnv(null);
              setEditEnvError('');
            }
          }}>
            <DialogContent>
              <form onSubmit={handleEditEnv}>
                <DialogHeader>
                  <DialogTitle>Edit Environment</DialogTitle>
                  <DialogDescription>Update the environment details.</DialogDescription>
                </DialogHeader>
                <div className="space-y-4 py-4">
                  {editEnvError && <Alert variant="destructive"><AlertDescription>{editEnvError}</AlertDescription></Alert>}
                  <div className="space-y-2">
                    <Label htmlFor="editEnvName">Name</Label>
                    <Input
                      id="editEnvName"
                      placeholder="Production"
                      value={editEnvName}
                      onChange={(e) => { setEditEnvName(e.target.value); }}
                      required
                    />
                  </div>
                  <div className="space-y-2">
                    <Label htmlFor="editEnvDescription">Description (optional)</Label>
                    <Input
                      id="editEnvDescription"
                      placeholder="Production environment for live users"
                      value={editEnvDescription}
                      onChange={(e) => { setEditEnvDescription(e.target.value); }}
                    />
                  </div>
                  <div className="space-y-2">
                    <Label>Color</Label>
                    <Select value={editEnvColor} onValueChange={setEditEnvColor}>
                      <SelectTrigger>
                        <SelectValue>
                          <div className="flex items-center gap-2">
                            <div className="w-4 h-4 rounded-[2px]" style={{ backgroundColor: editEnvColor }} />
                            {COLOR_OPTIONS.find(c => c.value === editEnvColor)?.label ?? 'Custom'}
                          </div>
                        </SelectValue>
                      </SelectTrigger>
                      <SelectContent>
                        {COLOR_OPTIONS.map((color) => (
                          <SelectItem key={color.value} value={color.value}>
                            <div className="flex items-center gap-2">
                              <div className="w-4 h-4 rounded-[2px]" style={{ backgroundColor: color.value }} />
                              {color.label}
                            </div>
                          </SelectItem>
                        ))}
                      </SelectContent>
                    </Select>
                  </div>
                </div>
                <DialogFooter>
                  <Button type="button" variant="outline" onClick={() => { setIsEditEnvDialogOpen(false); }}>Cancel</Button>
                  <Button type="submit" className="bg-primary hover:bg-primary-dark" disabled={isSavingEnv}>
                    {isSavingEnv ? 'Saving...' : 'Save Changes'}
                  </Button>
                </DialogFooter>
              </form>
            </DialogContent>
          </Dialog>

          {/* Delete Environment Dialog */}
          {envToDelete && (
            <ConfirmDeleteDialog
              open={isEnvDeleteDialogOpen}
              onOpenChange={setIsEnvDeleteDialogOpen}
              title="Delete Environment"
              description={`Are you sure you want to delete "${envToDelete.data.name}"? This will also delete all flag rules configured for this environment. This action cannot be undone.`}
              confirmText={envToDelete.data.name}
              onConfirm={handleDeleteEnv}
              isDeleting={isDeletingEnv}
            />
          )}

          {/* Abort Rotation Confirmation Dialog */}
          <Dialog open={isAbortDialogOpen} onOpenChange={setIsAbortDialogOpen}>
            <DialogContent>
              <DialogHeader>
                <DialogTitle>Abort API Key Rotation</DialogTitle>
                <DialogDescription>
                  Are you sure you want to abort the rotation? The new key will be deleted and the old key will be restored as the primary key.
                  {apiKeyStatus?.rotation?.newKeyUsed && (
                    <span className="block mt-2 text-warning font-medium">
                      Warning: The new key has already been used by clients. Aborting may cause authentication failures.
                    </span>
                  )}
                </DialogDescription>
              </DialogHeader>
              <DialogFooter>
                <Button variant="outline" onClick={() => setIsAbortDialogOpen(false)}>
                  Cancel
                </Button>
                <Button
                  variant="destructive"
                  onClick={async () => {
                    await handleAbortRotation();
                    setIsAbortDialogOpen(false);
                  }}
                  disabled={isAbortingRotation}
                >
                  {isAbortingRotation ? 'Aborting...' : 'Abort Rotation'}
                </Button>
              </DialogFooter>
            </DialogContent>
          </Dialog>

          {/* Complete Rotation Confirmation Dialog */}
          <Dialog open={isCompleteDialogOpen} onOpenChange={setIsCompleteDialogOpen}>
            <DialogContent>
              <DialogHeader>
                <DialogTitle>Revoke Old API Key</DialogTitle>
                <DialogDescription>
                  Are you sure you want to revoke the old key immediately? Any clients still using the old key will stop working.
                </DialogDescription>
              </DialogHeader>
              <DialogFooter>
                <Button variant="outline" onClick={() => setIsCompleteDialogOpen(false)}>
                  Cancel
                </Button>
                <Button
                  variant="destructive"
                  onClick={async () => {
                    await handleCompleteRotation();
                    setIsCompleteDialogOpen(false);
                  }}
                  disabled={isCompletingRotation}
                >
                  {isCompletingRotation ? 'Revoking...' : 'Revoke Immediately'}
                </Button>
              </DialogFooter>
            </DialogContent>
          </Dialog>
        </div>
      )}

      {/* Segments Tab */}
      {activeTab === 'segments' && (
        <div>
          <div className="mb-6 flex items-center justify-between">
            <div>
              <h2 className="text-lg font-semibold">Segments</h2>
              <p className="text-sm text-muted-foreground">Group users based on traits for targeted feature rollout</p>
            </div>
            {canCreateSegment && (
              <Dialog open={isSegmentDialogOpen} onOpenChange={(open) => {
                setIsSegmentDialogOpen(open);
                if (!open) {
                  setSegmentName('');
                  setSegmentDescription('');
                  setSegmentError('');
                }
              }}>
                <DialogTrigger asChild>
                  <Button className="bg-primary hover:bg-primary-dark">
                    <Plus className="w-4 h-4" />
                    New Segment
                  </Button>
                </DialogTrigger>
              <DialogContent>
                <form onSubmit={handleCreateSegment}>
                  <DialogHeader>
                    <DialogTitle>Create Segment</DialogTitle>
                    <DialogDescription>Define a group of users based on their traits.</DialogDescription>
                  </DialogHeader>
                  <div className="space-y-4 py-4">
                    {segmentError && <Alert variant="destructive"><AlertDescription>{segmentError}</AlertDescription></Alert>}
                    <div className="space-y-2">
                      <Label htmlFor="segmentName">Name</Label>
                      <Input
                        id="segmentName"
                        placeholder="Beta Users"
                        value={segmentName}
                        onChange={(e) => { setSegmentName(e.target.value); }}
                        required
                      />
                    </div>
                    <div className="space-y-2">
                      <Label htmlFor="segmentDesc">Description (optional)</Label>
                      <Input
                        id="segmentDesc"
                        placeholder="Users who have opted into beta features"
                        value={segmentDescription}
                        onChange={(e) => { setSegmentDescription(e.target.value); }}
                      />
                    </div>
                  </div>
                  <DialogFooter>
                    <Button type="button" variant="outline" onClick={() => { setIsSegmentDialogOpen(false); }}>Cancel</Button>
                    <Button type="submit" className="bg-primary hover:bg-primary-dark" disabled={isCreatingSegment}>
                      {isCreatingSegment ? 'Creating...' : 'Create'}
                    </Button>
                  </DialogFooter>
                </form>
              </DialogContent>
            </Dialog>
            )}
          </div>

          {isLoadingSegments ? (
            <Card>
              <CardContent className="p-6">
                <div className="space-y-3">
                  <Skeleton className="h-12 w-full" />
                  <Skeleton className="h-12 w-full" />
                </div>
              </CardContent>
            </Card>
          ) : segments.length === 0 ? (
            <Card>
              <CardContent className="p-0">
                <EmptyState
                  title="No segments yet"
                  description="Create segments to group users and target features to specific audiences."
                >
                  {canCreateSegment && (
                    <Button className="bg-primary hover:bg-primary-dark" onClick={() => { setIsSegmentDialogOpen(true); }}>
                      <Plus className="w-4 h-4" />
                      Create Segment
                    </Button>
                  )}
                </EmptyState>
              </CardContent>
            </Card>
          ) : (
            <Card>
              <CardContent className="p-0">
                <Table>
                  <TableHeader>
                    <TableRow>
                      <TableHead>Name</TableHead>
                      <TableHead>Rules</TableHead>
                      {canManageSegment && <TableHead className="w-24"></TableHead>}
                    </TableRow>
                  </TableHeader>
                  <TableBody>
                    {segments.map((segment) => (
                      <TableRow
                        key={segment.id}
                        className="cursor-pointer hover:bg-muted/50"
                        onClick={() => navigate(`/orgs/${orgId}/projects/${projectId}/segments/${segment.id}`)}
                      >
                        <TableCell>
                          <div className="font-medium">{segment.data.name}</div>
                          {segment.data.description && (
                            <div className="text-sm text-muted-foreground truncate max-w-xs">
                              {segment.data.description}
                            </div>
                          )}
                        </TableCell>
                        <TableCell>
                          <Badge variant="secondary">{segment.data.rules.length} rule{segment.data.rules.length !== 1 ? 's' : ''}</Badge>
                        </TableCell>
                        {canManageSegment && (
                          <TableCell className="text-right">
                            <button
                              onClick={(e) => {
                                e.stopPropagation();
                                openDeleteSegmentDialog(segment);
                              }}
                              className="p-1.5 hover:bg-muted rounded text-muted-foreground hover:text-destructive"
                            >
                              <Trash2 className="w-4 h-4" />
                            </button>
                          </TableCell>
                        )}
                      </TableRow>
                    ))}
                  </TableBody>
                </Table>
              </CardContent>
            </Card>
          )}

          {/* Delete Segment Dialog */}
          {segmentToDelete && (
            <ConfirmDeleteDialog
              open={isSegmentDeleteDialogOpen}
              onOpenChange={setIsSegmentDeleteDialogOpen}
              title="Delete Segment"
              description={`Are you sure you want to delete "${segmentToDelete.data.name}"? Flag rules using this segment will no longer match. This action cannot be undone.`}
              confirmText={segmentToDelete.data.name}
              onConfirm={handleDeleteSegment}
              isDeleting={isDeletingSegment}
            />
          )}
        </div>
      )}

      {/* Audit Log Tab */}
      {activeTab === 'audit-log' && (
        <div>
          <div className="mb-6 flex items-center justify-between">
            <div>
              <h2 className="text-lg font-semibold">Audit Log</h2>
              <p className="text-sm text-muted-foreground">History of changes to {project.data.name}</p>
            </div>
            <Button
              variant="outline"
              size="sm"
              onClick={refreshAuditLog}
              disabled={isLoadingAuditLog}
            >
              <RefreshCw className={cn("w-4 h-4", isLoadingAuditLog && "animate-spin")} />
              Refresh
            </Button>
          </div>

          {isLoadingAuditLog && auditLog.length === 0 ? (
            <Card>
              <CardContent className="p-6">
                <div className="space-y-3">
                  <Skeleton className="h-12 w-full" />
                  <Skeleton className="h-12 w-full" />
                  <Skeleton className="h-12 w-full" />
                </div>
              </CardContent>
            </Card>
          ) : auditLog.length === 0 ? (
            <Card>
              <CardContent className="p-0">
                <EmptyState
                  title="No activity yet"
                  description="Changes to flags, environments, and other resources will appear here."
                />
              </CardContent>
            </Card>
          ) : (
            <>
              {/* Mobile: Card View */}
              <div className="block md:hidden space-y-3">
                {auditLog.map((entry, index) => {
                  const isExpanded = expandedAuditEntry === entry.id;
                  const hasDetails = Boolean(entry.beforeValue) || Boolean(entry.afterValue);
                  return (
                    <div
                      key={entry.id}
                      ref={index === auditLog.length - 1 ? lastAuditLogRef : null}
                    >
                    <Card
                      className={cn(hasDetails && "cursor-pointer")}
                      onClick={() => hasDetails && setExpandedAuditEntry(isExpanded ? null : entry.id)}
                    >
                      <CardContent className="p-4">
                        <div className="flex items-start justify-between gap-2">
                          <div className="min-w-0 flex-1">
                            <div className="flex items-center gap-2 mb-1">
                              <Badge variant={AUDIT_BADGE[entry.action] ?? 'outline'}>
                                {entry.action}
                              </Badge>
                              <span className="text-sm text-muted-foreground">{getEntityTypeLabel(entry.entityType)}</span>
                            </div>
                            <div className="font-medium truncate">{getDetailsFromEntry(entry)}</div>
                            <div className="text-sm text-muted-foreground mt-1">
                              {entry.user ? (
                                <span>{entry.user.firstName} {entry.user.lastName}</span>
                              ) : (
                                <span>System</span>
                              )}
                              <span className="mx-1">·</span>
                              {formatRelativeTime(entry.timestamp)}
                            </div>
                          </div>
                          {hasDetails && (
                            isExpanded
                              ? <ChevronDown className="w-4 h-4 text-muted-foreground flex-shrink-0 mt-1" />
                              : <ChevronRight className="w-4 h-4 text-muted-foreground flex-shrink-0 mt-1" />
                          )}
                        </div>
                        {isExpanded && (
                          <div className="mt-4 pt-4 border-t border-border space-y-4">
                            {entry.action === 'Update' ? (
                              <>
                                <div>
                                  <h4 className="text-sm font-medium mb-2 text-muted-foreground">Before</h4>
                                  {formatJsonValue(entry.beforeValue)}
                                </div>
                                <div>
                                  <h4 className="text-sm font-medium mb-2 text-muted-foreground">After</h4>
                                  {formatJsonValue(entry.afterValue)}
                                </div>
                              </>
                            ) : entry.action === 'Create' ? (
                              <div>
                                <h4 className="text-sm font-medium mb-2 text-muted-foreground">Created Value</h4>
                                {formatJsonValue(entry.afterValue)}
                              </div>
                            ) : (
                              <div>
                                <h4 className="text-sm font-medium mb-2 text-muted-foreground">Deleted Value</h4>
                                {formatJsonValue(entry.beforeValue)}
                              </div>
                            )}
                          </div>
                        )}
                      </CardContent>
                    </Card>
                    </div>
                  );
                })}
                {isLoadingAuditLog && (
                  <div className="space-y-3">
                    <Skeleton className="h-24 w-full" />
                    <Skeleton className="h-24 w-full" />
                  </div>
                )}
              </div>

              {/* Desktop: Table View */}
              <Card className="hidden md:block">
                <CardContent className="p-0">
                  <Table>
                    <TableHeader>
                      <TableRow>
                        <TableHead className="w-8"></TableHead>
                        <TableHead>When</TableHead>
                        <TableHead>User</TableHead>
                        <TableHead>Action</TableHead>
                        <TableHead>Type</TableHead>
                        <TableHead>Details</TableHead>
                      </TableRow>
                    </TableHeader>
                    <TableBody>
                      {auditLog.map((entry, index) => {
                        const isExpanded = expandedAuditEntry === entry.id;
                        const hasDetails = Boolean(entry.beforeValue) || Boolean(entry.afterValue);
                        return (
                          <React.Fragment key={entry.id}>
                            <TableRow
                              ref={index === auditLog.length - 1 ? lastAuditLogRef : null}
                              className={cn(hasDetails && "cursor-pointer hover:bg-muted/50")}
                              onClick={() => hasDetails && setExpandedAuditEntry(isExpanded ? null : entry.id)}
                            >
                              <TableCell className="w-8 pr-0">
                                {hasDetails && (
                                  isExpanded
                                    ? <ChevronDown className="w-4 h-4 text-muted-foreground" />
                                    : <ChevronRight className="w-4 h-4 text-muted-foreground" />
                                )}
                              </TableCell>
                              <TableCell className="text-muted-foreground">
                                {formatRelativeTime(entry.timestamp)}
                              </TableCell>
                              <TableCell>
                                {entry.user ? (
                                  <span title={entry.user.email}>
                                    {entry.user.firstName} {entry.user.lastName}
                                  </span>
                                ) : (
                                  <span className="text-muted-foreground">System</span>
                                )}
                              </TableCell>
                              <TableCell>
                                <Badge variant={AUDIT_BADGE[entry.action] ?? 'outline'}>
                                  {entry.action}
                                </Badge>
                              </TableCell>
                              <TableCell>{getEntityTypeLabel(entry.entityType)}</TableCell>
                              <TableCell className="font-medium">{getDetailsFromEntry(entry)}</TableCell>
                            </TableRow>
                            {isExpanded && (
                              <TableRow className="bg-muted/30 hover:bg-muted/30">
                                <TableCell colSpan={6} className="p-4">
                                  <div className="grid grid-cols-1 md:grid-cols-2 gap-4">
                                    {entry.action === 'Update' ? (
                                      <>
                                        <div>
                                          <h4 className="text-sm font-medium mb-2 text-muted-foreground">Before</h4>
                                          {formatJsonValue(entry.beforeValue)}
                                        </div>
                                        <div>
                                          <h4 className="text-sm font-medium mb-2 text-muted-foreground">After</h4>
                                          {formatJsonValue(entry.afterValue)}
                                        </div>
                                      </>
                                    ) : entry.action === 'Create' ? (
                                      <div className="md:col-span-2">
                                        <h4 className="text-sm font-medium mb-2 text-muted-foreground">Created Value</h4>
                                        {formatJsonValue(entry.afterValue)}
                                      </div>
                                    ) : (
                                      <div className="md:col-span-2">
                                        <h4 className="text-sm font-medium mb-2 text-muted-foreground">Deleted Value</h4>
                                        {formatJsonValue(entry.beforeValue)}
                                      </div>
                                    )}
                                  </div>
                                </TableCell>
                              </TableRow>
                            )}
                          </React.Fragment>
                        );
                      })}
                    </TableBody>
                  </Table>
                </CardContent>
                {isLoadingAuditLog && (
                  <div className="p-4 border-t border-border">
                    <div className="space-y-2">
                      <Skeleton className="h-10 w-full" />
                      <Skeleton className="h-10 w-full" />
                    </div>
                  </div>
                )}
              </Card>
            </>
          )}
        </div>
      )}

      {/* Integrations Tab */}
      {activeTab === 'integrations' && (
        <div className="space-y-6 max-w-none">
          {isWebhookCreatePage || isWebhookEditPage ? (
            <>
              <Button variant="ghost" size="sm" asChild className="-ml-2 w-fit">
                <Link to={`/orgs/${orgId}/projects/${projectId}/integrations/webhooks`}>
                  <ChevronLeft className="w-4 h-4" />
                  Back to webhooks
                </Link>
              </Button>
              <div className="mb-2">
                <h1 className="text-lg font-semibold">
                  {isWebhookCreatePage ? 'Create webhook' : 'Edit webhook'}
                </h1>
                <p className="text-muted-foreground text-sm">
                  Configure webhook destination settings for {project.data.name}
                </p>
              </div>
              <ProjectWebhookEditorPage
                orgId={Number(orgId)}
                projectId={Number(projectId)}
                environments={environments}
                canManageWebhooks={canUpdateProject}
                mode={isWebhookCreatePage ? 'create' : 'edit'}
                webhookId={isWebhookEditPage ? parsedWebhookId : undefined}
              />
            </>
          ) : isWebhooksIntegrationPage ? (
            <>
              <Button variant="ghost" size="sm" asChild className="-ml-2 w-fit">
                <Link to={`/orgs/${orgId}/projects/${projectId}/integrations`}>
                  <ChevronLeft className="w-4 h-4" />
                  Back to integrations
                </Link>
              </Button>
              <div className="mb-3 flex flex-col gap-3 sm:flex-row sm:items-end sm:justify-between">
                <div className="flex items-start gap-4">
                  <img src={webhooksIcon} alt="Webhooks icon" className="h-12 w-auto shrink-0" />
                  <div>
                    <h1 className="text-lg font-semibold">Webhooks</h1>
                    <p className="text-muted-foreground text-sm">
                      Manage webhook destinations for {project.data.name}
                    </p>
                  </div>
                </div>
                {canUpdateProject && (
                  <ProjectWebhookCreateDialog
                    orgId={Number(orgId)}
                    projectId={Number(projectId)}
                    environments={environments}
                    canManageWebhooks={canUpdateProject}
                    trigger={(
                      <Button size="sm" className="w-fit">
                        <Plus className="w-4 h-4" />
                        Create webhook
                      </Button>
                    )}
                  />
                )}
              </div>
              <ProjectWebhooksCard
                orgId={Number(orgId)}
                projectId={Number(projectId)}
                environments={environments}
                canManageWebhooks={canUpdateProject}
                showCreateButton={false}
              />
            </>
          ) : isSlackEditPage ? (
            <>
              <Button variant="ghost" size="sm" asChild className="-ml-2 w-fit">
                <Link to={`/orgs/${orgId}/projects/${projectId}/integrations/slack`}>
                  <ChevronLeft className="w-4 h-4" />
                  Back to Slack integrations
                </Link>
              </Button>
              <div className="mb-2">
                <h1 className="text-lg font-semibold">Edit Slack integration</h1>
                <p className="text-muted-foreground text-sm">
                  Configure Slack notification settings for {project.data.name}
                </p>
              </div>
              <SlackEditorForm
                orgId={Number(orgId)}
                projectId={Number(projectId)}
                environments={environments}
                canManage={canUpdateProject}
                slackId={parsedSlackId}
              />
            </>
          ) : isSlackIntegrationPage ? (
            <>
              <Button variant="ghost" size="sm" asChild className="-ml-2 w-fit">
                <Link to={`/orgs/${orgId}/projects/${projectId}/integrations`}>
                  <ChevronLeft className="w-4 h-4" />
                  Back to integrations
                </Link>
              </Button>
              <div className="mb-3 flex flex-col gap-3 sm:flex-row sm:items-end sm:justify-between">
                <div className="flex items-start gap-4">
                  <svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 128 128" className="h-12 w-auto shrink-0">
                    <path d="M26.9 80.4a13.4 13.4 0 1 1-13.4-13.4h13.4v13.4z" fill="#E01E5A" />
                    <path d="M33.6 80.4a13.4 13.4 0 1 1 26.8 0v33.6a13.4 13.4 0 1 1-26.8 0V80.4z" fill="#E01E5A" />
                    <path d="M47 26.9a13.4 13.4 0 1 1 13.4-13.4v13.4H47z" fill="#36C5F0" />
                    <path d="M47 33.6a13.4 13.4 0 1 1 0 26.8H13.4a13.4 13.4 0 1 1 0-26.8H47z" fill="#36C5F0" />
                    <path d="M100.6 47a13.4 13.4 0 1 1 13.4 13.4h-13.4V47z" fill="#2EB67D" />
                    <path d="M93.9 47a13.4 13.4 0 1 1-26.8 0V13.4a13.4 13.4 0 1 1 26.8 0V47z" fill="#2EB67D" />
                    <path d="M80.5 100.6a13.4 13.4 0 1 1-13.4 13.4v-13.4h13.4z" fill="#ECB22E" />
                    <path d="M80.5 93.9a13.4 13.4 0 1 1 0-26.8h33.6a13.4 13.4 0 1 1 0 26.8H80.5z" fill="#ECB22E" />
                  </svg>
                  <div>
                    <h1 className="text-lg font-semibold">Slack</h1>
                    <p className="text-muted-foreground text-sm">
                      Manage Slack integrations for {project.data.name}
                    </p>
                  </div>
                </div>
                {canUpdateProject && (
                  <AddToSlackButton
                    orgId={Number(orgId)}
                    projectId={Number(projectId)}
                    canManage={canUpdateProject}
                  />
                )}
              </div>
              <SlackIntegrationsPage
                orgId={Number(orgId)}
                projectId={Number(projectId)}
                environments={environments}
                canManage={canUpdateProject}
              />
            </>
          ) : (
            <>
              <div className="mb-2">
                <h1 className="text-lg font-semibold">Integrations</h1>
                <p className="text-muted-foreground text-sm">Connect external services for {project.data.name}</p>
              </div>
              <div className="grid grid-cols-1 gap-6 lg:grid-cols-2">
                <div className="lg:col-span-1">
                  <ProjectWebhookIntegrationCard
                    orgId={Number(orgId)}
                    projectId={Number(projectId)}
                  />
                </div>
                <div className="lg:col-span-1">
                  <SlackIntegrationCard
                    orgId={Number(orgId)}
                    projectId={Number(projectId)}
                  />
                </div>
              </div>
            </>
          )}
        </div>
      )}

      {/* Settings Tab */}
      {activeTab === 'settings' && (
        <div className="space-y-6 max-w-2xl">
          <div className="mb-6">
            <h1 className="text-lg font-semibold">Project Settings</h1>
            <p className="text-muted-foreground text-sm">Manage settings for {project.data.name}</p>
          </div>

          {/* General Settings */}
          <Card>
            <CardHeader>
              <CardTitle>General</CardTitle>
              <CardDescription>Update your project details</CardDescription>
            </CardHeader>
            <CardContent className="space-y-4">
              <div className="space-y-2">
                <Label htmlFor="projectName">Project Name</Label>
                <Input
                  id="projectName"
                  value={projectName}
                  onChange={(e) => { setProjectName(e.target.value); }}
                />
              </div>
              <div className="space-y-2">
                <Label>Project Color</Label>
                <ColorPicker
                  value={projectColor}
                  onChange={(color) => { setProjectColor(color); }}
                  projectName={projectName}
                />
              </div>
              <div className="space-y-2">
                <Label>Flag Key Style</Label>
                <Select value={projectKeyStyle} onValueChange={(v) => setProjectKeyStyle(v as FlagKeyStyle)}>
                  <SelectTrigger>
                    <SelectValue />
                  </SelectTrigger>
                  <SelectContent>
                    {FLAG_KEY_STYLES.map((s) => (
                      <SelectItem key={s.value} value={s.value}>
                        {s.label} <span className="text-muted-foreground ml-1">({s.example})</span>
                      </SelectItem>
                    ))}
                  </SelectContent>
                </Select>
                <p className="text-xs text-muted-foreground">
                  Controls how flag keys are auto-generated from names
                </p>
              </div>
              <Button
                className="bg-primary hover:bg-primary-dark"
                onClick={handleSaveProjectSettings}
                disabled={isSavingProject}
              >
                {isSavingProject ? 'Saving...' : 'Save Changes'}
              </Button>
            </CardContent>
          </Card>

          {/* Danger Zone */}
          {canDeleteProject && (
            <Card className="border-destructive/50">
              <CardHeader>
                <CardTitle className="text-destructive">Danger Zone</CardTitle>
                <CardDescription>Irreversible actions for this project</CardDescription>
              </CardHeader>
              <CardContent>
                <div className="flex flex-wrap items-center justify-between gap-3">
                  <div>
                    <p className="font-mono text-sm font-medium">Delete this project</p>
                    <p className="text-sm text-muted-foreground">
                      This will permanently delete all environments, flags, and rules.
                    </p>
                  </div>
                  <Button variant="destructive" onClick={() => { setIsDeleteOpen(true); }}>
                    <Trash2 className="w-4 h-4" />
                    Delete Project
                  </Button>
                  <ConfirmDeleteDialog
                    open={isDeleteOpen}
                    onOpenChange={setIsDeleteOpen}
                    title="Delete Project"
                    description={`Are you sure you want to delete "${project.data.name}"? This will delete all environments, flags, and rules. This action cannot be undone.`}
                    confirmText={project.data.name}
                    onConfirm={handleDelete}
                    isDeleting={isDeleting}
                  />
                </div>
              </CardContent>
            </Card>
          )}
        </div>
      )}

      {pendingToggle && (
        <ConfirmActionDialog
          open={true}
          onOpenChange={(open) => !open && setPendingToggle(null)}
          title={pendingToggle.currentEnabled ? 'Disable Feature Flag' : 'Enable Feature Flag'}
          description={
            <div className="space-y-2">
              <p>Are you sure you want to {pendingToggle.currentEnabled ? 'disable' : 'enable'} this flag?</p>
              <div className="text-sm space-y-1 mt-3">
                <div><span className="text-muted-foreground">Flag:</span> {pendingToggle.flagName}</div>
                <div><span className="text-muted-foreground">Key:</span> <code className="bg-muted px-1.5 py-0.5 rounded">{pendingToggle.flagKey}</code></div>
                <div className="flex items-center gap-1.5">
                  <span className="text-muted-foreground">Environment:</span>
                  <span
                    className="inline-block w-2.5 h-2.5 rounded-[2px]"
                    style={{ backgroundColor: pendingToggle.envColor }}
                  />
                  {pendingToggle.envName}
                </div>
              </div>
            </div>
          }
          confirmLabel={pendingToggle.currentEnabled ? 'Disable' : 'Enable'}
          onConfirm={() => { void handleToggleFlag(pendingToggle.flagId, pendingToggle.envId, pendingToggle.currentEnabled); }}
        />
      )}
    </div>
  );
}
