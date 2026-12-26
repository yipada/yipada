import { useState, useRef, useEffect } from 'react';
import { useParams, useNavigate } from 'react-router-dom';
import { useQuery, useMutation, useQueryClient } from '@tanstack/react-query';
import { usePermissions } from '@/lib/permissions-context';
import { DndContext, closestCenter, KeyboardSensor, PointerSensor, useSensor, useSensors } from '@dnd-kit/core';
import type { DragEndEvent } from '@dnd-kit/core';
import { arrayMove, SortableContext, sortableKeyboardCoordinates, useSortable, verticalListSortingStrategy } from '@dnd-kit/sortable';
import { CSS } from '@dnd-kit/utilities';
import { Button } from '@/components/ui/button';
import { Badge } from '@/components/ui/badge';
import { Card } from '@/components/ui/card';
import { Input } from '@/components/ui/input';
import { JsonEditor } from '@/components/ui/json-editor';
import { KeyCombobox, type ContextKeySuggestion } from '@/components/ui/key-combobox';
import { Label } from '@/components/ui/label';
import { Status } from '@/components/ui/status';
import { Switch } from '@/components/ui/switch';
import { Skeleton } from '@/components/ui/skeleton';
import { Alert, AlertDescription } from '@/components/ui/alert';
import { useToast } from '@/hooks/use-toast';
import { getFlag, deleteFlag, updateFlag } from '@/api/flags';
import { getEnvironments } from '@/api/environments';
import { getFlagRules, updateFlagRules } from '@/api/rules';
import { getSegments } from '@/api/segments';
import { getContextKeySuggestions } from '@/api/context-keys';
import { listRulesVersions, rollbackRules } from '@/api/flag-versions';
import { ApiError } from '@/api/client';
import type { FeatureFlag, Environment, FlagRules, FlagRulesVersion, MatchRule, MatchCondition, MatchType, Segment } from '@/api/types';
import { getDefaultValueForType } from '@/lib/flag-defaults';
import { Plus, Trash2, Save, ArrowLeft, Pencil, X, Percent, Flag, Goal, GripVertical, Copy, Check, History, RotateCcw, ChevronRight, ChevronDown, Info, ArrowDown } from 'lucide-react';
import { copyText } from '@/lib/copy-text';
import { cn } from '@/lib/utils';
import { formatRelativeTime, formatDateTime } from '@/lib/date';
import {
  Select,
  SelectContent,
  SelectGroup,
  SelectItem,
  SelectLabel,
  SelectTrigger,
  SelectValue,
} from '@/components/ui/select';
import { ConfirmDeleteDialog } from '@/components/ui/confirm-delete-dialog';
import {
  Dialog,
  DialogContent,
  DialogDescription,
  DialogFooter,
  DialogHeader,
  DialogTitle,
} from '@/components/ui/dialog';
import { Slider } from '@/components/ui/slider';

// Match types for conditions (excludes InSegment), grouped by category
const STRING_MATCH_TYPES: { value: MatchType; label: string }[] = [
  { value: 'Equals', label: 'equals' },
  { value: 'EqualsIgnoreCase', label: 'equals (ignore case)' },
  { value: 'Contains', label: 'contains' },
  { value: 'StartsWith', label: 'starts with' },
  { value: 'EndsWith', label: 'ends with' },
  { value: 'MatchesRegex', label: 'matches regex' },
];

const NUMBER_MATCH_TYPES: { value: MatchType; label: string }[] = [
  { value: 'NumberEquals', label: '= (equals)' },
  { value: 'NumberGreaterThan', label: '> (greater than)' },
  { value: 'NumberGreaterThanOrEqual', label: '>= (greater or equal)' },
  { value: 'NumberLessThan', label: '< (less than)' },
  { value: 'NumberLessThanOrEqual', label: '<= (less or equal)' },
];

// Told apart by hue only: none of them is the green that means "on"
const VARIANT_COLORS = ['bg-chart-1', 'bg-chart-2', 'bg-chart-3', 'bg-chart-4'];

function isNumericMatchType(matchType: MatchType): boolean {
  return matchType.startsWith('Number');
}

function getDefaultValue(flag: FeatureFlag): string {
  return getDefaultValueForType(flag.data.flagValueType);
}

function createEmptyCondition(): MatchCondition {
  return { key: '', value: '', matchType: 'Equals' };
}

function createEmptyRule(flag: FeatureFlag): MatchRule {
  return {
    condition: { MatchConditions: { conditions: [createEmptyCondition()] } },
    flagValue: flag.data.flagValueType === 'Boolean' ? 'true' : '',
  };
}

// Helper to check if a rule is a segment-based rule
function isSegmentRule(rule: MatchRule): boolean {
  return 'MatchSegment' in rule.condition;
}

// Helper to get conditions from a rule (returns empty array for segment rules)
function getConditions(rule: MatchRule): MatchCondition[] {
  if ('MatchConditions' in rule.condition) {
    return rule.condition.MatchConditions.conditions ?? [];
  }
  return [];
}

// Props for the sortable rule card component
interface SortableRuleCardProps {
  id: string;
  rule: MatchRule;
  ruleIndex: number;
  flag: FeatureFlag;
  segments: Segment[];
  keySuggestions: ContextKeySuggestion[];
  canUpdateRules: boolean;
  toggleRuleType: (ruleIndex: number, useSegment: boolean) => void;
  updateRule: (index: number, updates: Partial<MatchRule>) => void;
  removeRule: (index: number) => void;
  addCondition: (ruleIndex: number) => void;
  updateCondition: (ruleIndex: number, condIndex: number, updates: Partial<MatchCondition>) => void;
  removeCondition: (ruleIndex: number, condIndex: number) => void;
  onJsonValidationChange?: (ruleId: string, isValid: boolean) => void;
}

function SortableRuleCard({
  id,
  rule,
  ruleIndex,
  flag,
  segments,
  keySuggestions,
  canUpdateRules,
  toggleRuleType,
  updateRule,
  removeRule,
  addCondition,
  updateCondition,
  removeCondition,
  onJsonValidationChange,
}: SortableRuleCardProps) {
  const { attributes, listeners, setNodeRef, transform, transition, isDragging } = useSortable({ id });

  const style = {
    transform: CSS.Transform.toString(transform),
    transition,
    opacity: isDragging ? 0.5 : 1,
  };

  const ruleIsSegment = isSegmentRule(rule);
  const conditions = getConditions(rule);

  return (
    <div
      ref={setNodeRef}
      style={style}
      className={cn('border border-border rounded-lg', isDragging && 'border-ring bg-muted')}
    >
      {/* Rule Header */}
      <div className="flex items-center justify-between px-4 py-1.5 border-b border-border">
        <div className="flex flex-wrap items-center gap-x-4 gap-y-1">
          {canUpdateRules && (
            <button
              {...attributes}
              {...listeners}
              className="cursor-grab active:cursor-grabbing text-muted-foreground hover:text-foreground"
            >
              <GripVertical className="w-4 h-4" />
            </button>
          )}
          <span className="text-sm font-medium">Rule {ruleIndex + 1}</span>
          {/* Rule type toggle */}
          <div className="flex items-center gap-1 text-sm whitespace-nowrap">
            <button
              onClick={() => { toggleRuleType(ruleIndex, false); }}
              disabled={!canUpdateRules}
              className={cn(
                'px-2 py-1 rounded transition-colors',
                !ruleIsSegment ? 'bg-muted text-foreground' : 'text-muted-foreground hover:text-foreground',
                !canUpdateRules && 'opacity-50 cursor-not-allowed'
              )}
            >
              Match Conditions
            </button>
            <button
              onClick={() => { toggleRuleType(ruleIndex, true); }}
              disabled={segments.length === 0 || !canUpdateRules}
              className={cn(
                'px-2 py-1 rounded transition-colors',
                ruleIsSegment ? 'bg-muted text-foreground' : 'text-muted-foreground hover:text-foreground',
                (segments.length === 0 || !canUpdateRules) && 'opacity-50 cursor-not-allowed'
              )}
              title={segments.length === 0 ? 'No segments available' : undefined}
            >
              Use Segment
            </button>
          </div>
        </div>
        {canUpdateRules && (
          <Button
            variant="ghost"
            size="sm"
            className="text-muted-foreground hover:text-destructive"
            onClick={() => { removeRule(ruleIndex); }}
          >
            <Trash2 className="w-4 h-4" />
          </Button>
        )}
      </div>

      {/* Rule Body */}
      <div className="p-4 space-y-2">
        {ruleIsSegment ? (
          /* Segment Rule */
          <div className="flex flex-wrap items-center gap-x-3 gap-y-2">
            <span className="text-sm text-muted-foreground"><span className="mr-2 inline-block w-8 font-semibold text-foreground">if</span>user matches segment</span>
            <Select
              value={'MatchSegment' in rule.condition ? rule.condition.MatchSegment.segmentId.toString() : ''}
              onValueChange={(value) => { updateRule(ruleIndex, { condition: { MatchSegment: { segmentId: Number(value) } } }); }}
              disabled={!canUpdateRules}
            >
              <SelectTrigger className="w-64">
                <SelectValue placeholder="Select segment..." />
              </SelectTrigger>
              <SelectContent>
                {segments.map((seg) => (
                  <SelectItem key={seg.id} value={seg.id.toString()}>
                    {seg.data.name}
                  </SelectItem>
                ))}
              </SelectContent>
            </Select>
          </div>
        ) : (
          /* Conditions Rule */
          <div className="space-y-2">
            {conditions.map((condition, condIndex) => (
              // eslint-disable-next-line react-x/no-array-index-key -- conditions managed as batch without stable IDs
              <div key={condIndex} className="flex flex-col sm:flex-row sm:items-center gap-2">
                <span className="text-sm font-semibold w-8 shrink-0">
                  {condIndex === 0 ? 'if' : 'and'}
                </span>
                <div className="flex flex-col sm:flex-row flex-1 gap-2">
                  <KeyCombobox
                    className="w-full sm:w-48"
                    placeholder="trait key"
                    value={condition.key}
                    onChange={(value) => { updateCondition(ruleIndex, condIndex, { key: value }); }}
                    suggestions={keySuggestions}
                    disabled={!canUpdateRules}
                  />
                  <Select
                    value={condition.matchType}
                    onValueChange={(value) => { updateCondition(ruleIndex, condIndex, { matchType: value as MatchType }); }}
                    disabled={!canUpdateRules}
                  >
                    <SelectTrigger className="w-full sm:w-48">
                      <SelectValue />
                    </SelectTrigger>
                    <SelectContent>
                      <SelectGroup>
                        <SelectLabel className="text-xs font-semibold text-foreground bg-muted/50 -mx-1 px-3 py-1.5">String</SelectLabel>
                        {STRING_MATCH_TYPES.map((mt) => (
                          <SelectItem key={mt.value} value={mt.value}>{mt.label}</SelectItem>
                        ))}
                      </SelectGroup>
                      <div className="my-1 border-t" />
                      <SelectGroup>
                        <SelectLabel className="text-xs font-semibold text-foreground bg-muted/50 -mx-1 px-3 py-1.5">Number</SelectLabel>
                        {NUMBER_MATCH_TYPES.map((mt) => (
                          <SelectItem key={mt.value} value={mt.value}>{mt.label}</SelectItem>
                        ))}
                      </SelectGroup>
                    </SelectContent>
                  </Select>
                  <div className="flex items-center gap-2">
                    <Input
                      className={cn("flex-1 sm:w-40", !condition.value.trim() && "border-destructive")}
                      type={isNumericMatchType(condition.matchType) ? 'number' : 'text'}
                      step={isNumericMatchType(condition.matchType) ? 'any' : undefined}
                      placeholder={isNumericMatchType(condition.matchType) ? '0' : 'value'}
                      value={condition.value}
                      onChange={(e) => { updateCondition(ruleIndex, condIndex, { value: e.target.value }); }}
                      disabled={!canUpdateRules}
                    />
                    {conditions.length > 1 && canUpdateRules && (
                      <Button
                        variant="ghost"
                        size="icon"
                        className="text-muted-foreground hover:text-destructive h-8 w-8 shrink-0"
                        onClick={() => { removeCondition(ruleIndex, condIndex); }}
                      >
                        <X className="w-4 h-4" />
                      </Button>
                    )}
                  </div>
                </div>
              </div>
            ))}
            {canUpdateRules && (
              <Button
                variant="ghost"
                size="sm"
                className="text-muted-foreground ml-8"
                onClick={() => { addCondition(ruleIndex); }}
              >
                <Plus className="w-4 h-4" />
                Add condition
              </Button>
            )}
          </div>
        )}

        {/* Return Value */}
        <div className={cn(flag.data.flagValueType === 'Object' ? 'space-y-2' : 'flex items-center gap-3')}>
          <span className="text-sm font-semibold whitespace-nowrap">then return</span>
          {flag.data.flagValueType === 'Boolean' ? (
            <Select
              value={rule.flagValue}
              onValueChange={(value) => { updateRule(ruleIndex, { flagValue: value }); }}
              disabled={!canUpdateRules}
            >
              <SelectTrigger className={cn("w-32", !rule.flagValue && "border-destructive")}>
                <SelectValue placeholder="value" />
              </SelectTrigger>
              <SelectContent>
                <SelectItem value="true">true</SelectItem>
                <SelectItem value="false">false</SelectItem>
              </SelectContent>
            </Select>
          ) : flag.data.flagValueType === 'Object' ? (
            <div className="max-w-xl">
              <JsonEditor
                value={rule.flagValue}
                onChange={(value) => { updateRule(ruleIndex, { flagValue: value }); }}
                onValidationChange={(isValid) => { onJsonValidationChange?.(id, isValid); }}
                disabled={!canUpdateRules}
              />
            </div>
          ) : (
            <Input
              className={cn("w-48", !rule.flagValue.trim() && "border-destructive")}
              placeholder="return value"
              value={rule.flagValue}
              onChange={(e) => { updateRule(ruleIndex, { flagValue: e.target.value }); }}
              type={flag.data.flagValueType === 'Integer' || flag.data.flagValueType === 'Decimal' ? 'number' : 'text'}
              disabled={!canUpdateRules}
            />
          )}
        </div>
      </div>
    </div>
  );
}


/** Read-only display of a version snapshot's full rule configuration */
function VersionSnapshotDetail({ snapshot, segments }: { snapshot: FlagRules; segments: Segment[] }) {
  const hasRules = snapshot.matchRules.length > 0;
  const hasVariants = snapshot.variants && snapshot.variants.variants.length > 0;

  if (!hasRules && !hasVariants) {
    return (
      <p className="text-sm text-muted-foreground py-2">
        No targeting rules or variants configured.
      </p>
    );
  }

  const resolveSegmentName = (segmentId: number): string => {
    const seg = segments.find(s => s.id === segmentId);
    return seg ? seg.data.name : `Segment #${segmentId}`;
  };

  const conditionCountsByRule = new Map<string, Map<string, number>>();
  const ruleKeyCounts = new Map<string, number>();
  const variantKeyCounts = new Map<string, number>();

  return (
    <div className="space-y-4">
      {/* Default value */}
      <div className="flex items-center gap-2">
        <span className="text-xs font-medium text-muted-foreground uppercase">Default value:</span>
        <code className="text-xs bg-muted px-2 py-0.5 rounded">{snapshot.defaultValue}</code>
      </div>

      {/* Targeting rules */}
      {hasRules && (
        <div className="space-y-2">
          <span className="text-xs font-medium text-muted-foreground uppercase">Targeting rules</span>
          <div className="space-y-2">
            {snapshot.matchRules.map((rule) => {
              const baseRuleKey = 'MatchSegment' in rule.condition
                ? `segment:${rule.condition.MatchSegment.segmentId}:${rule.flagValue}`
                : `conditions:${(rule.condition.MatchConditions.conditions ?? [])
                    .map((cond) => `${cond.key}:${cond.matchType}:${cond.value}`)
                    .join('|')}:${rule.flagValue}`;
              const ruleCount = (ruleKeyCounts.get(baseRuleKey) ?? 0) + 1;
              ruleKeyCounts.set(baseRuleKey, ruleCount);
              const ruleKey = `${baseRuleKey}:${ruleCount}`;

              if ('MatchSegment' in rule.condition) {
                const segId = rule.condition.MatchSegment.segmentId;
                return (
                  <div key={ruleKey} className="text-sm border border-border rounded-md px-3 py-2 bg-muted/20">
                    <span className="font-semibold">if</span><span className="text-muted-foreground"> in segment </span>
                    <span className="font-medium">{resolveSegmentName(segId)}</span>
                    <span className="font-semibold"> then </span>
                    <code className="text-xs bg-muted px-1.5 py-0.5 rounded">{rule.flagValue}</code>
                  </div>
                );
              }
              const conditions = 'MatchConditions' in rule.condition
                ? (rule.condition.MatchConditions.conditions ?? [])
                : [];
              const conditionCounts = conditionCountsByRule.get(ruleKey) ?? new Map<string, number>();
              conditionCountsByRule.set(ruleKey, conditionCounts);
              return (
                <div key={ruleKey} className="text-sm border border-border rounded-md px-3 py-2 bg-muted/20">
                  {conditions.map((cond, ci) => {
                    const baseConditionKey = `${cond.key}:${cond.matchType}:${cond.value}`;
                    const conditionCount = (conditionCounts.get(baseConditionKey) ?? 0) + 1;
                    conditionCounts.set(baseConditionKey, conditionCount);
                    return (
                    <span key={`${ruleKey}:${baseConditionKey}:${conditionCount}`}>
                      <span className="font-semibold">{ci > 0 ? ' and ' : 'if '}</span>
                      <code className="text-xs bg-muted px-1 py-0.5 rounded">{cond.key}</code>
                      <span className="text-muted-foreground"> {cond.matchType} </span>
                      <code className="text-xs bg-muted px-1 py-0.5 rounded">{cond.value}</code>
                    </span>
                    );
                  })}
                  <span className="font-semibold"> then </span>
                  <code className="text-xs bg-muted px-1.5 py-0.5 rounded">{rule.flagValue}</code>
                </div>
              );
            })}
          </div>
        </div>
      )}

      {/* Variants */}
      {hasVariants && snapshot.variants && (
        <div className="space-y-2">
          <div className="flex items-center gap-2">
            <span className="text-xs font-medium text-muted-foreground uppercase">Variants</span>
            <span className="text-xs text-muted-foreground">
              (by {snapshot.variants.attribute || 'targetingKey'})
            </span>
          </div>
          <div className="space-y-1">
            {snapshot.variants.variants.map((v, vi) => {
              const baseVariantKey = `${v.name || 'unnamed'}:${v.value}:${v.percentage}`;
              const variantCount = (variantKeyCounts.get(baseVariantKey) ?? 0) + 1;
              variantKeyCounts.set(baseVariantKey, variantCount);
              return (
                <div key={`${baseVariantKey}:${variantCount}`} className="flex items-center gap-3 text-sm border border-border rounded-md px-3 py-2 bg-muted/20">
                  <span className="font-medium">{v.name || `Variant ${vi + 1}`}</span>
                  <code className="text-xs bg-muted px-1.5 py-0.5 rounded">{v.value}</code>
                  <Badge variant="secondary" className="text-xs">{v.percentage}%</Badge>
                </div>
              );
            })}
          </div>
        </div>
      )}
    </div>
  );
}

export function FlagRulesPage() {
  const { orgId, projectId, flagId } = useParams<{ orgId: string; projectId: string; flagId: string }>();
  const navigate = useNavigate();
  const queryClient = useQueryClient();
  const { can } = usePermissions();
  const { toast } = useToast();

  // Permission checks
  const canUpdateFlag = can('project:flag_manage', projectId ? Number(projectId) : undefined);
  const canDeleteFlag = can('project:flag_manage', projectId ? Number(projectId) : undefined);
  const canUpdateRules = can('env:flag_rule_manage', projectId ? Number(projectId) : undefined);

  const [flag, setFlag] = useState<FeatureFlag | null>(null);
  const [environments, setEnvironments] = useState<Environment[]>([]);
  const [segments, setSegments] = useState<Segment[]>([]);
  const [keySuggestions, setKeySuggestions] = useState<ContextKeySuggestion[]>([]);
  const [selectedEnvId, setSelectedEnvId] = useState<number | null>(null);
  const [rules, setRules] = useState<FlagRules | null>(null);
  const ruleIdCounter = useRef(0);

  // Generate a new unique rule ID
  const nextRuleId = () => `rule-${ruleIdCounter.current++}`;

  // Rule IDs stored in parallel array - indices match rules.matchRules
  const [ruleIds, setRuleIds] = useState<string[]>([]);
  const [isSaving, setIsSaving] = useState(false);
  const [hasChanges, setHasChanges] = useState(false);

  // Track enabled status for all environments (for tab indicators)
  const [envEnabledStatus, setEnvEnabledStatus] = useState<Record<number, boolean>>({});

  // Delete dialog
  const [isDeleteOpen, setIsDeleteOpen] = useState(false);
  const [isDeleting, setIsDeleting] = useState(false);

  // Edit dialog
  const [isEditOpen, setIsEditOpen] = useState(false);
  const [editName, setEditName] = useState('');
  const [copiedKey, setCopiedKey] = useState(false);
  const [editDescription, setEditDescription] = useState('');
  const [isSavingDetails, setIsSavingDetails] = useState(false);


  // Unsaved changes dialog when switching environments
  const [pendingEnvSwitch, setPendingEnvSwitch] = useState<number | null>(null);

  // History pagination
  const [historyPage, setHistoryPage] = useState(0);
  const HISTORY_PAGE_SIZE = 10;
  const [isHistoryExpanded, setIsHistoryExpanded] = useState(false);
  const historySectionRef = useRef<HTMLDivElement>(null);
  const [expandedVersionId, setExpandedVersionId] = useState<number | null>(null);

  // Rollback confirmation
  const [rollbackVersion, setRollbackVersion] = useState<FlagRulesVersion | null>(null);

  // JSON validation state for Object type flags
  const [jsonValidation, setJsonValidation] = useState<{
    defaultValue: boolean;
    rules: Record<string, boolean>;
    variants: Record<string, boolean>;
  }>({ defaultValue: true, rules: {}, variants: {} });

  const hasInvalidJson = flag?.data.flagValueType === 'Object' && (
    !jsonValidation.defaultValue ||
    Object.values(jsonValidation.rules).some(v => !v) ||
    Object.values(jsonValidation.variants).some(v => !v)
  );

  // Fetch flag data
  const { data: flagData, isLoading: isFlagLoading, error: flagError } = useQuery({
    queryKey: ['flag', orgId, projectId, flagId],
    queryFn: () => getFlag(Number(orgId), Number(projectId), Number(flagId)),
    enabled: !!orgId && !!projectId && !!flagId,
  });

  // Fetch environments
  const { data: environmentsData = [], isLoading: isEnvsLoading } = useQuery({
    queryKey: ['environments', orgId, projectId],
    queryFn: () => getEnvironments(Number(orgId), Number(projectId)),
    enabled: !!orgId && !!projectId,
  });

  // Fetch segments
  const { data: segmentsData = [] } = useQuery({
    queryKey: ['segments', orgId, projectId],
    queryFn: () => getSegments(Number(orgId), Number(projectId)),
    enabled: !!orgId && !!projectId,
  });

  // Fetch context key suggestions
  const { data: keySuggestionsData = [] } = useQuery({
    queryKey: ['contextKeys', orgId, projectId],
    queryFn: () => getContextKeySuggestions(Number(orgId), Number(projectId)).catch(() => []),
    enabled: !!orgId && !!projectId,
  });

  // Update local state from query data
  useEffect(() => {
    if (flagData && !flag) {
      setFlag(flagData);
    }
  }, [flagData, flag]);

  useEffect(() => {
    if (environmentsData.length > 0) {
      setEnvironments(environmentsData);
      if (selectedEnvId === null) {
        setSelectedEnvId(environmentsData[0].id);
      }
    }
  }, [environmentsData, selectedEnvId]);

  useEffect(() => {
    if (segmentsData.length > 0) {
      setSegments(segmentsData);
    }
  }, [segmentsData]);

  useEffect(() => {
    if (keySuggestionsData.length > 0) {
      setKeySuggestions(keySuggestionsData);
    }
  }, [keySuggestionsData]);

  const isLoading = isFlagLoading || isEnvsLoading;
  const error = flagError instanceof ApiError ? flagError.message : flagError ? 'Failed to load flag' : '';

  // Fetch enabled status for all environments (for tab indicators)
  const { data: envStatusData } = useQuery({
    queryKey: ['envEnabledStatus', orgId, projectId, flagId, environments.map(e => e.id)],
    queryFn: async () => {
      const statusMap: Record<number, boolean> = {};
      await Promise.all(
        environments.map(async (env) => {
          try {
            const rules = await getFlagRules(Number(orgId), Number(projectId), Number(flagId), env.id);
            statusMap[env.id] = rules?.enabled ?? false;
          } catch {
            statusMap[env.id] = false;
          }
        })
      );
      return statusMap;
    },
    enabled: !!orgId && !!projectId && !!flagId && environments.length > 0,
  });

  // Update env enabled status from query (only when no unsaved changes to preserve optimistic updates)
  useEffect(() => {
    if (envStatusData && Object.keys(envStatusData).length > 0 && !hasChanges) {
      setEnvEnabledStatus(envStatusData);
    }
  }, [envStatusData, hasChanges]);

  // Fetch rules when environment changes
  const { data: rulesData, isFetched: rulesIsFetched } = useQuery({
    queryKey: ['flagRules', orgId, projectId, flagId, selectedEnvId],
    queryFn: () => getFlagRules(Number(orgId), Number(projectId), Number(flagId), selectedEnvId ?? 0),
    enabled: !!orgId && !!projectId && !!flagId && !!selectedEnvId && !!flag,
  });

  // Fetch rule versions for history tab
  const { data: versionsData } = useQuery({
    queryKey: ['flagRulesVersions', orgId, projectId, flagId, selectedEnvId, historyPage],
    queryFn: () => listRulesVersions(
      Number(orgId), Number(projectId), Number(flagId), selectedEnvId ?? 0,
      { limit: HISTORY_PAGE_SIZE, offset: historyPage * HISTORY_PAGE_SIZE }
    ),
    enabled: !!orgId && !!projectId && !!flagId && !!selectedEnvId && isHistoryExpanded,
  });

  const versions = versionsData?.items ?? [];
  const totalVersions = versionsData?.total ?? 0;
  const totalVersionPages = Math.ceil(totalVersions / HISTORY_PAGE_SIZE);

  // Rollback mutation
  const rollbackMutation = useMutation({
    mutationFn: (version: number) =>
      rollbackRules(Number(orgId), Number(projectId), Number(flagId), selectedEnvId ?? 0, version),
    onSuccess: () => {
      void queryClient.invalidateQueries({ queryKey: ['flagRules', orgId, projectId, flagId, selectedEnvId] });
      void queryClient.invalidateQueries({ queryKey: ['flagRulesVersions', orgId, projectId, flagId, selectedEnvId] });
      void queryClient.invalidateQueries({ queryKey: ['envEnabledStatus', orgId, projectId, flagId] });
      toast({ title: 'Rollback successful', description: 'Rules have been restored to the selected version.', variant: 'success' });
      setRollbackVersion(null);
    },
    onError: (err) => {
      toast({
        title: 'Rollback failed',
        description: err instanceof ApiError ? err.message : 'Failed to rollback rules',
        variant: 'destructive',
      });
    },
  });

  // Reset history page and expanded version when environment changes
  useEffect(() => {
    setHistoryPage(0);
    setExpandedVersionId(null);
  }, [selectedEnvId]);

  // Update rules from query
  useEffect(() => {
    if (!flag || !selectedEnvId || !rulesIsFetched) return;

    if (rulesData) {
      setRules(rulesData);
      setRuleIds(rulesData.matchRules.map(() => nextRuleId()));
      // Sync envEnabledStatus with loaded rules to ensure tab indicator is correct
      setEnvEnabledStatus(prev => ({ ...prev, [selectedEnvId]: rulesData.enabled }));
    } else {
      // No rules yet for this environment, create default
      setRules({
        defaultValue: getDefaultValue(flag),
        matchRules: [],
        enabled: false,
      });
      setRuleIds([]);
      setEnvEnabledStatus(prev => ({ ...prev, [selectedEnvId]: false }));
    }
    setHasChanges(false);
  }, [rulesData, rulesIsFetched, flag, selectedEnvId]);

  // Check if all variants have values/names set and attribute is set
  const hasInvalidVariantValues = rules?.variants?.variants.some(v => v.value === '') ?? false;
  const hasInvalidVariantNames = rules?.variants?.variants.some(v => !v.name.trim()) ?? false;
  const hasDuplicateVariantNames = (() => {
    if (!rules?.variants?.variants) return false;
    const names = rules.variants.variants.map(v => v.name.trim().toLowerCase());
    return new Set(names).size !== names.length;
  })();
  const hasInvalidAttribute = rules?.variants && rules.variants.variants.length > 0 && !rules.variants.attribute.trim();
  const hasVariantErrors = hasInvalidVariantValues || hasInvalidVariantNames || hasDuplicateVariantNames || hasInvalidAttribute;
  const hasRulesOrRollout = (rules?.matchRules.length ?? 0) > 0 ||
    (rules?.variants != null && rules.variants.variants.length > 0);

  // Check if all targeting rules have valid conditions and return values
  const hasInvalidRuleConditions = rules?.matchRules.some(rule => {
    // Segment rules are valid (segmentId is always present in MatchSegment)
    if ('MatchSegment' in rule.condition) return false;
    // Condition rules need all conditions to have key and value
    const conditions = rule.condition.MatchConditions.conditions ?? [];
    return conditions.some(c => !c.key.trim() || !c.value.trim());
  }) ?? false;
  const hasInvalidRuleReturnValues = rules?.matchRules.some(rule => !rule.flagValue.trim()) ?? false;
  const hasEmptyDefaultValue = !!(rules && flag &&
    rules.enabled &&
    flag.data.flagValueType !== 'Boolean' &&
    !rules.defaultValue.trim());

  const handleSave = async () => {
    if (!orgId || !projectId || !flagId || !selectedEnvId || !rules) return;

    // Validate default value
    if (hasEmptyDefaultValue) {
      toast({
        title: 'Validation error',
        description: 'Default value is required.',
        variant: 'destructive',
      });
      return;
    }

    // Validate targeting rules
    if (hasInvalidRuleConditions || hasInvalidRuleReturnValues) {
      toast({
        title: 'Validation error',
        description: hasInvalidRuleReturnValues
          ? 'All rules must have a return value set.'
          : 'All rule conditions must have a trait key and value set.',
        variant: 'destructive',
      });
      return;
    }

    // Validate variants
    if (hasVariantErrors) {
      toast({
        title: 'Validation error',
        description: hasInvalidAttribute
          ? 'Target attribute must be set.'
          : hasInvalidVariantNames
            ? 'All variants must have a name.'
            : hasDuplicateVariantNames
              ? 'Variant names must be unique.'
              : 'All variants must have a value set.',
        variant: 'destructive',
      });
      return;
    }

    setIsSaving(true);
    try {
      await updateFlagRules(Number(orgId), Number(projectId), Number(flagId), selectedEnvId, rules);
      // Invalidate queries so the flags overview and local tab indicators refetch fresh data
      void queryClient.invalidateQueries({ queryKey: ['flags', orgId, projectId] });
      void queryClient.invalidateQueries({ queryKey: ['flagEnabledStatus', orgId, projectId] });
      void queryClient.invalidateQueries({ queryKey: ['envEnabledStatus', orgId, projectId, flagId] });
      void queryClient.invalidateQueries({ queryKey: ['flagRules', orgId, projectId, flagId, selectedEnvId] });
      void queryClient.invalidateQueries({ queryKey: ['flagRulesVersions', orgId, projectId, flagId, selectedEnvId] });
      toast({ title: 'Rules saved', description: 'Flag rules have been updated.', variant: 'success' });
      setHasChanges(false);
    } catch (err) {
      toast({
        title: 'Error',
        description: err instanceof ApiError ? err.message : 'Failed to save rules',
        variant: 'destructive',
      });
    } finally {
      setIsSaving(false);
    }
  };

  const handleDelete = async () => {
    if (!orgId || !projectId || !flagId) return;

    setIsDeleting(true);
    try {
      await deleteFlag(Number(orgId), Number(projectId), Number(flagId));
      void queryClient.invalidateQueries({ queryKey: ['flags', orgId, projectId] });
      void queryClient.invalidateQueries({ queryKey: ['archivedFlags', orgId, projectId] });
      void queryClient.invalidateQueries({ queryKey: ['flagEnabledStatus', orgId, projectId] });
      toast({ title: 'Flag archived', description: 'The feature flag has been archived.', variant: 'success' });
      void navigate(`/orgs/${orgId}/projects/${projectId}/flags`);
    } catch (err) {
      toast({
        title: 'Error',
        description: err instanceof ApiError ? err.message : 'Failed to delete flag',
        variant: 'destructive',
      });
    } finally {
      setIsDeleting(false);
    }
  };

  const handleCopyKey = async () => {
    if (!flag) return;
    if (!await copyText(flag.data.key)) {
      toast({ title: 'Could not copy', description: 'Select the flag key and copy it by hand.', variant: 'destructive' });
      return;
    }
    setCopiedKey(true);
    toast({ title: 'Copied to clipboard', variant: 'success' });
    setTimeout(() => { setCopiedKey(false); }, 2000);
  };

  const openEditDialog = () => {
    if (!flag) return;
    setEditName(flag.data.name);
    setEditDescription(flag.data.description ?? '');
    setIsEditOpen(true);
  };

  const handleSaveDetails = async () => {
    if (!orgId || !projectId || !flagId || !flag) return;

    setIsSavingDetails(true);
    try {
      await updateFlag(Number(orgId), Number(projectId), Number(flagId), {
        key: flag.data.key,
        name: editName,
        flagValueType: flag.data.flagValueType,
        description: editDescription || undefined,
      });
      setFlag({
        ...flag,
        data: {
          ...flag.data,
          name: editName,
          description: editDescription || undefined,
        },
      });
      // Invalidate queries so the flags overview will refetch fresh data
      void queryClient.invalidateQueries({ queryKey: ['flags', orgId, projectId] });
      toast({ title: 'Flag updated', description: 'Flag details have been saved.', variant: 'success' });
      setIsEditOpen(false);
    } catch (err) {
      toast({
        title: 'Error',
        description: err instanceof ApiError ? err.message : 'Failed to update flag',
        variant: 'destructive',
      });
    } finally {
      setIsSavingDetails(false);
    }
  };

  const updateRules = (updates: Partial<FlagRules>) => {
    setRules(prev => {
      if (!prev) return prev;
      return { ...prev, ...updates };
    });
    setHasChanges(true);
    // Update envEnabledStatus when enabled changes
    if ('enabled' in updates && selectedEnvId !== null && updates.enabled !== undefined) {
      const enabled = updates.enabled;
      setEnvEnabledStatus(prev => ({ ...prev, [selectedEnvId]: enabled }));
    }
  };

  const addRule = () => {
    if (!rules || !flag) return;
    const newRule = createEmptyRule(flag);
    setRuleIds(prev => [...prev, nextRuleId()]);
    updateRules({ matchRules: [...rules.matchRules, newRule] });
  };

  const updateRule = (index: number, updates: Partial<MatchRule>) => {
    if (!rules) return;
    const newRules = [...rules.matchRules];
    newRules[index] = { ...newRules[index], ...updates };
    updateRules({ matchRules: newRules });
  };

  const removeRule = (index: number) => {
    if (!rules) return;
    setRuleIds(prev => prev.filter((_, i) => i !== index));
    updateRules({ matchRules: rules.matchRules.filter((_, i) => i !== index) });
  };

  const addCondition = (ruleIndex: number) => {
    if (!rules) return;
    const rule = rules.matchRules[ruleIndex];
    if (!('MatchConditions' in rule.condition)) return;
    const currentConditions = rule.condition.MatchConditions.conditions ?? [];
    const newRules = [...rules.matchRules];
    newRules[ruleIndex] = {
      ...rule,
      condition: { MatchConditions: { conditions: [...currentConditions, createEmptyCondition()] } },
    };
    updateRules({ matchRules: newRules });
  };

  const updateCondition = (ruleIndex: number, condIndex: number, updates: Partial<MatchCondition>) => {
    if (!rules) return;
    const rule = rules.matchRules[ruleIndex];
    if (!('MatchConditions' in rule.condition)) return;
    const currentConditions = rule.condition.MatchConditions.conditions ?? [];
    const newConditions = [...currentConditions];
    newConditions[condIndex] = { ...newConditions[condIndex], ...updates };
    const newRules = [...rules.matchRules];
    newRules[ruleIndex] = { ...rule, condition: { MatchConditions: { conditions: newConditions } } };
    updateRules({ matchRules: newRules });
  };

  const removeCondition = (ruleIndex: number, condIndex: number) => {
    if (!rules) return;
    const rule = rules.matchRules[ruleIndex];
    if (!('MatchConditions' in rule.condition)) return;
    const currentConditions = rule.condition.MatchConditions.conditions ?? [];
    const newRules = [...rules.matchRules];
    newRules[ruleIndex] = {
      ...rule,
      condition: { MatchConditions: { conditions: currentConditions.filter((_, i) => i !== condIndex) } },
    };
    updateRules({ matchRules: newRules });
  };

  const toggleRuleType = (ruleIndex: number, useSegment: boolean) => {
    if (!rules) return;
    const rule = rules.matchRules[ruleIndex];
    const newRules = [...rules.matchRules];
    if (useSegment) {
      // Switch to segment mode
      newRules[ruleIndex] = {
        condition: { MatchSegment: { segmentId: segments.length > 0 ? segments[0].id : 0 } },
        flagValue: rule.flagValue,
      };
    } else {
      // Switch to conditions mode
      newRules[ruleIndex] = {
        condition: { MatchConditions: { conditions: [createEmptyCondition()] } },
        flagValue: rule.flagValue,
      };
    }
    updateRules({ matchRules: newRules });
  };

  // Drag and drop sensors for rule reordering
  const sensors = useSensors(
    useSensor(PointerSensor),
    useSensor(KeyboardSensor, { coordinateGetter: sortableKeyboardCoordinates })
  );

  const handleDragEnd = (event: DragEndEvent) => {
    const { active, over } = event;
    if (!rules || !over || active.id === over.id) return;

    // Find indices by matching the rule IDs
    const oldIndex = ruleIds.indexOf(String(active.id));
    const newIndex = ruleIds.indexOf(String(over.id));
    if (oldIndex === -1 || newIndex === -1) return;

    const reorderedRules = arrayMove(rules.matchRules, oldIndex, newIndex);
    const reorderedIds = arrayMove(ruleIds, oldIndex, newIndex);
    setRuleIds(reorderedIds);
    updateRules({ matchRules: reorderedRules });
  };

  if (isLoading) {
    return (
      <div>
        <div className="mb-6">
          <Skeleton className="h-8 w-48 mb-2" />
          <Skeleton className="h-4 w-32" />
        </div>
        <Skeleton className="h-96 w-full" />
      </div>
    );
  }

  if (error || !flag) {
    return (
      <Alert variant="destructive">
        <AlertDescription>{error || 'Flag not found'}</AlertDescription>
      </Alert>
    );
  }

  const selectedEnv = environments.find(e => e.id === selectedEnvId);

  return (
    <div>
      {/* Compact Header */}
      <div className="mb-4">
        <Button
          variant="ghost"
          size="sm"
          onClick={() => navigate(`/orgs/${orgId}/projects/${projectId}/flags`)}
          className="text-muted-foreground hover:text-foreground -ml-2 -mt-7 mb-0.5"
        >
          <ArrowLeft className="w-4 h-4" />
          Back to Feature Flags
        </Button>
        <div className="flex flex-wrap items-center gap-x-4 gap-y-2">
          <div className="flex items-center gap-3 flex-1 min-w-[12rem]">
            <div>
              <h1 className="text-lg font-semibold">{flag.data.name}</h1>
              {flag.data.description && (
                <p className="text-sm text-muted-foreground truncate max-w-md">{flag.data.description}</p>
              )}
            </div>
          </div>
          <div className="flex items-center gap-3">
            <button
              onClick={handleCopyKey}
              className="inline-flex items-center gap-1.5 text-sm text-muted-foreground hover:text-foreground transition-colors"
              title="Click to copy"
            >
              <code>{flag.data.key}</code>
              {copiedKey ? (
                <Check className="w-3 h-3 text-primary" />
              ) : (
                <Copy className="w-3 h-3" />
              )}
            </button>
            <div className="flex gap-1">
              {canUpdateFlag && (
                <Button variant="ghost" size="sm" onClick={openEditDialog}>
                  <Pencil className="w-4 h-4" />
                </Button>
              )}
              {canDeleteFlag && (
                <Button variant="ghost" size="sm" className="text-muted-foreground hover:text-destructive" onClick={() => { setIsDeleteOpen(true); }}>
                  <Trash2 className="w-4 h-4" />
                </Button>
              )}
            </div>
          </div>
        </div>
      </div>

      {/* Edit Dialog */}
      <Dialog open={isEditOpen} onOpenChange={setIsEditOpen}>
        <DialogContent className="max-w-lg">
          <form onSubmit={(e) => { e.preventDefault(); void handleSaveDetails(); }}>
            <DialogHeader>
              <DialogTitle>Edit Flag</DialogTitle>
              <DialogDescription>
                Update the flag details.
              </DialogDescription>
            </DialogHeader>
            <div className="space-y-4 py-4">
              <div className="space-y-2">
                <Label htmlFor="edit-name">Name</Label>
                <Input
                  id="edit-name"
                  value={editName}
                  onChange={(e) => { setEditName(e.target.value); }}
                  placeholder="Flag name"
                />
              </div>
              <div className="space-y-2">
                <Label>Key</Label>
                <div className="flex items-center gap-2">
                  <code className="text-sm text-muted-foreground bg-muted px-3 py-2 rounded-md">{flag.data.key}</code>
                </div>
                <p className="text-xs text-muted-foreground">Key cannot be changed after creation</p>
              </div>
              <div className="space-y-2">
                <Label>Type</Label>
                <div className="flex items-center gap-2">
                  <Badge variant="secondary">{flag.data.flagValueType}</Badge>
                </div>
                <p className="text-xs text-muted-foreground">Type cannot be changed after creation</p>
              </div>
              <div className="space-y-2">
                <Label htmlFor="edit-description">Description</Label>
                <Input
                  id="edit-description"
                  value={editDescription}
                  onChange={(e) => { setEditDescription(e.target.value); }}
                  placeholder="Optional description"
                />
              </div>
            </div>
            <DialogFooter>
              <Button type="button" variant="outline" onClick={() => { setIsEditOpen(false); }}>Cancel</Button>
              <Button type="submit" className="bg-primary hover:bg-primary-dark" disabled={isSavingDetails || !editName.trim()}>
                {isSavingDetails ? 'Saving...' : 'Save'}
              </Button>
            </DialogFooter>
          </form>
        </DialogContent>
      </Dialog>

      {/* Archive Dialog */}
      <ConfirmDeleteDialog
        open={isDeleteOpen}
        onOpenChange={setIsDeleteOpen}
        title="Archive Flag"
        description={`Are you sure you want to archive "${flag.data.name}"? The flag will be deactivated and hidden. You can restore it later from the project's archived flags.`}
        confirmText={flag.data.name}
        onConfirm={handleDelete}
        isDeleting={isDeleting}
        confirmLabel="Archive"
        confirmingLabel="Archiving..."
      />

      {/* Unsaved Changes Dialog */}
      <Dialog open={pendingEnvSwitch !== null} onOpenChange={(open) => !open && setPendingEnvSwitch(null)}>
        <DialogContent>
          <DialogHeader>
            <DialogTitle>Unsaved changes</DialogTitle>
            <DialogDescription>
              You have unsaved changes. Would you like to save them before switching environments?
            </DialogDescription>
          </DialogHeader>
          <DialogFooter className="gap-2 sm:gap-0">
            <Button
              variant="outline"
              onClick={() => {
                // Discard changes and switch
                setHasChanges(false);
                setSelectedEnvId(pendingEnvSwitch);
                setPendingEnvSwitch(null);
              }}
            >
              Discard
            </Button>
            <Button
              className="bg-primary hover:bg-primary-dark"
              onClick={async () => {
                // Save and then switch
                await handleSave();
                setSelectedEnvId(pendingEnvSwitch);
                setPendingEnvSwitch(null);
              }}
              disabled={isSaving}
            >
              {isSaving ? 'Saving...' : 'Save'}
            </Button>
          </DialogFooter>
        </DialogContent>
      </Dialog>

      {/* Rollback Confirmation Dialog */}
      <Dialog open={rollbackVersion !== null} onOpenChange={(open) => !open && setRollbackVersion(null)}>
        <DialogContent>
          <DialogHeader>
            <DialogTitle>Restore version {rollbackVersion?.version}?</DialogTitle>
            <DialogDescription>
              This will apply the rules from version {rollbackVersion?.version} to this environment.
              A new version will be created with the restored rules.
            </DialogDescription>
          </DialogHeader>
          <DialogFooter>
            <Button variant="outline" onClick={() => { setRollbackVersion(null); }}>Cancel</Button>
            <Button
              className="bg-primary hover:bg-primary-dark"
              onClick={() => {
                if (rollbackVersion) {
                  rollbackMutation.mutate(rollbackVersion.version);
                }
              }}
              disabled={rollbackMutation.isPending}
            >
              <RotateCcw className="w-4 h-4" />
              {rollbackMutation.isPending ? 'Restoring...' : 'Restore'}
            </Button>
          </DialogFooter>
        </DialogContent>
      </Dialog>

      {environments.length === 0 ? (
        <Alert>
          <AlertDescription>
            No environments found. Go to <Button variant="link" className="p-0 h-auto" onClick={() => navigate(`/orgs/${orgId}/projects/${projectId}/settings`)}>Project Settings</Button> to create an environment.
          </AlertDescription>
        </Alert>
      ) : (
        <Card>
          {/* Mobile: Environment Dropdown */}
          <div className="sm:hidden p-4 border-b border-border">
            <Select
              value={selectedEnvId?.toString()}
              onValueChange={(value) => {
                const envId = Number(value);
                if (hasChanges) {
                  setPendingEnvSwitch(envId);
                } else {
                  setSelectedEnvId(envId);
                }
              }}
            >
              <SelectTrigger className="w-full">
                <SelectValue>
                  {selectedEnv && (
                    <div className="flex items-center gap-2">
                      <div className="w-2.5 h-2.5 rounded-[2px]" style={{ backgroundColor: selectedEnv.data.color }} />
                      {selectedEnv.data.name}
                      <Status on={envEnabledStatus[selectedEnv.id]} className="ml-1" />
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

          {/* Desktop: Environment Tabs */}
          <div className="hidden sm:block border-b border-border">
            <div className="flex">
              {environments.map((env) => (
                <button
                  key={env.id}
                  onClick={() => {
                    if (env.id === selectedEnvId) return;
                    if (hasChanges) {
                      setPendingEnvSwitch(env.id);
                    } else {
                      setSelectedEnvId(env.id);
                    }
                  }}
                  className={cn(
                    'px-5 py-2.5 text-sm font-medium transition-colors -mb-px flex items-center gap-2 border-r border-r-border whitespace-nowrap',
                    selectedEnvId === env.id
                      ? 'text-foreground border-b-2'
                      : 'text-muted-foreground border-b-2 hover:text-foreground hover:bg-muted/50'
                  )}
                  style={{
                    borderBottomColor: selectedEnvId === env.id ? env.data.color : 'transparent'
                  }}
                >
                  <div
                    className="w-2.5 h-2.5 rounded-[2px]"
                    style={{ backgroundColor: env.data.color }}
                  />
                  {env.data.name}
                  <Status on={envEnabledStatus[env.id]} className="ml-2" />
                </button>
              ))}
            </div>
          </div>

          {rules && (
            <div
              className="p-4 sm:p-5 space-y-5"
            >
              {/* Status & Save */}
              <div className="flex items-start justify-between">
                <div className="flex items-start gap-4">
                  <div className="flex items-start gap-2">
                    <Switch
                      className="mt-0.5"
                      checked={rules.enabled}
                      onCheckedChange={(enabled) => { updateRules({ enabled }); }}
                      disabled={!canUpdateRules}
                    />
                    <div>
                      <span className={cn('text-sm font-medium', rules.enabled ? 'text-primary' : 'text-muted-foreground')}>
                        {rules.enabled ? 'Enabled' : 'Disabled'}
                      </span>
                      <p className="text-xs text-muted-foreground mt-0.5">
                        {rules.enabled
                          ? 'SDKs will evaluate this flag and return a value'
                          : 'SDKs will receive the off value (null / type default)'}
                      </p>
                    </div>
                  </div>
                </div>
                <div className="flex items-center gap-2">
                  <Button
                    variant="outline"
                    size="sm"
                    onClick={() => {
                      setIsHistoryExpanded(true);
                      setTimeout(() => {
                        historySectionRef.current?.scrollIntoView({ behavior: 'smooth', block: 'start' });
                      }, 100);
                    }}
                  >
                    <History className="w-4 h-4" />
                    <span className="hidden sm:inline">History</span>
                  </Button>
                  {canUpdateRules && (
                    <Button
                      size="sm"
                      className="bg-primary hover:bg-primary-dark"
                      onClick={handleSave}
                      disabled={[!hasChanges, isSaving, hasVariantErrors, hasInvalidRuleConditions, hasInvalidRuleReturnValues, hasEmptyDefaultValue, hasInvalidJson].some(Boolean)}
                    >
                      <Save className="w-4 h-4" />
                      <span className="hidden sm:inline">{isSaving ? 'Saving...' : 'Save Changes'}</span>
                    </Button>
                  )}
                </div>
              </div>

              {/* SDK Preview Banner */}
              {!rules.enabled ? (
                <div className="flex items-center gap-3 rounded-lg border border-border bg-muted/50 px-4 py-2.5">
                  <Info className="w-4 h-4 text-muted-foreground shrink-0" />
                  <p className="text-sm text-muted-foreground">
                    <span className="font-semibold text-foreground">SDK behavior:</span>{' '}
                    Flag is disabled — SDKs will receive <code className="text-xs bg-muted px-1.5 py-0.5 rounded">null</code>. You can still configure rules below; they will take effect when the flag is enabled.
                  </p>
                </div>
              ) : flag.data.flagValueType === 'Boolean' && rules.defaultValue === 'false' && hasRulesOrRollout ? (
                <div className="flex items-center gap-3 rounded-lg border border-warning/30 bg-warning/10 px-4 py-2.5">
                  <Info className="w-4 h-4 text-warning shrink-0" />
                  <p className="text-sm text-muted-foreground">
                    <span className="font-semibold text-foreground">Heads up:</span>{' '}
                    Flag is enabled but returns <code className="text-xs bg-warning/15 text-warning px-1.5 py-0.5 rounded">false</code> by default.
                    Users not matched by rules or rollout will get <code className="text-xs bg-warning/15 text-warning px-1.5 py-0.5 rounded">false</code>.
                    Change the value below if you want all users to get <code className="text-xs bg-warning/15 text-warning px-1.5 py-0.5 rounded">true</code>.
                  </p>
                </div>
              ) : (
                <div className="flex items-center gap-3 rounded-lg border border-border bg-muted/50 px-4 py-2.5">
                  <Info className="w-4 h-4 text-muted-foreground shrink-0" />
                  <p className="text-sm text-muted-foreground">
                    <span className="font-semibold text-foreground">SDK behavior:</span>{' '}
                    {rules.matchRules.length > 0 && <>{rules.matchRules.length} targeting rule{rules.matchRules.length !== 1 ? 's' : ''} &middot; </>}
                    {rules.variants && rules.variants.variants.length > 0 && <>{rules.variants.variants.reduce((sum, v) => sum + v.percentage, 0)}% rollout &middot; </>}
                    Default: <code className="text-xs bg-muted text-foreground px-1.5 py-0.5 rounded">{rules.defaultValue}</code>
                  </p>
                </div>
              )}

              {/* Evaluation Pipeline */}
              <div className="relative">

                {/* Step 1: Targeting Rules */}
                <div className="relative pl-9 sm:pl-12 pb-2">
                  <div className="absolute left-[11px] sm:left-[15px] top-9 bottom-0 w-0.5 bg-border" />
                  <div className={cn(
                    "absolute left-0 sm:left-1 top-[5px] w-6 h-6 rounded-sm flex items-center justify-center text-[11px] font-semibold z-10",
                    rules.matchRules.length > 0
                      ? "bg-card border border-foreground text-foreground"
                      : "bg-card border border-border text-muted-foreground"
                  )}>1</div>
                  <div className="rounded-lg border border-border overflow-hidden">
                    <div className={cn("flex flex-wrap items-center justify-between gap-2 px-4 py-2 bg-muted/30", rules.matchRules.length > 0 && "border-b border-border")}>
                      <div className="flex items-center gap-2.5">
                        <Goal className="w-4 h-4 text-muted-foreground" />
                        <span className="text-sm font-semibold whitespace-nowrap">Targeting Rules</span>
                        {rules.matchRules.length > 0 && (
                          <span className="text-xs text-muted-foreground">
                            {rules.matchRules.length} rule{rules.matchRules.length !== 1 ? 's' : ''}
                          </span>
                        )}
                      </div>
                      {canUpdateRules && (
                        <Button size="sm" variant="outline" onClick={addRule}>
                          <Plus className="w-3.5 h-3.5" />
                          Add Rule
                        </Button>
                      )}
                    </div>
                    {rules.matchRules.length > 0 && (
                    <div className="p-3 sm:p-4 space-y-4">
                  {ruleIds.length !== rules.matchRules.length ? (
                    // Wait for IDs to sync
                    <div className="text-center py-8 border border-dashed border-border rounded-lg">
                      <p className="text-sm text-muted-foreground">Loading...</p>
                    </div>
                  ) : (
                    <DndContext sensors={sensors} collisionDetection={closestCenter} onDragEnd={handleDragEnd}>
                      <SortableContext items={ruleIds} strategy={verticalListSortingStrategy}>
                        <div className="space-y-4">
                          {rules.matchRules.map((rule, ruleIndex) => (
                            <SortableRuleCard
                              key={ruleIds[ruleIndex]}
                              id={ruleIds[ruleIndex]}
                              rule={rule}
                              ruleIndex={ruleIndex}
                              flag={flag}
                              segments={segments}
                              keySuggestions={keySuggestions}
                              canUpdateRules={canUpdateRules}
                              toggleRuleType={toggleRuleType}
                              updateRule={updateRule}
                              removeRule={removeRule}
                              addCondition={addCondition}
                              updateCondition={updateCondition}
                              removeCondition={removeCondition}
                              onJsonValidationChange={(ruleId, isValid) => {
                                setJsonValidation(prev => ({
                                  ...prev,
                                  rules: { ...prev.rules, [ruleId]: isValid }
                                }));
                              }}
                            />
                          ))}
                        </div>
                      </SortableContext>
                    </DndContext>
                  )}

                    </div>
                    )}
                  </div>
                </div>

                {/* Flow connector: No rule matched */}
                <div className="pl-9 sm:pl-12 py-1.5">
                  <div className="flex items-center gap-2 text-xs text-muted-foreground">
                    <ArrowDown className="w-3.5 h-3.5 opacity-50" />
                    no rule matched
                  </div>
                </div>

                {/* Step 2: Percentage Rollout */}
                <div className="relative pl-9 sm:pl-12 pb-2">
                  <div className="absolute left-[11px] sm:left-[15px] top-9 bottom-0 w-0.5 bg-border" />
                  <div className={cn(
                    "absolute left-0 sm:left-1 top-[5px] w-6 h-6 rounded-sm flex items-center justify-center text-[11px] font-semibold z-10",
                    rules.variants && rules.variants.variants.length > 0
                      ? "bg-card border border-foreground text-foreground"
                      : "bg-card border border-border text-muted-foreground"
                  )}>2</div>
                  <div className="rounded-lg border border-border overflow-hidden">
                    <div className={cn("flex flex-wrap items-center justify-between gap-2 px-4 py-2 bg-muted/30", rules.variants && rules.variants.variants.length > 0 && "border-b border-border")}>
                      <div className="flex items-center gap-2.5">
                        <Percent className="w-4 h-4 text-muted-foreground" />
                        <span className="text-sm font-semibold whitespace-nowrap">Percentage Rollout</span>
                        {rules.variants && rules.variants.variants.length > 0 && (
                          <span className="text-xs text-muted-foreground">
                            {rules.variants.variants.length === 1
                              ? `${rules.variants.variants[0].percentage}% active`
                              : `${rules.variants.variants.length} variants`}
                          </span>
                        )}
                      </div>
                      {canUpdateRules && !(rules.variants && rules.variants.variants.length > 0) && (
                        <div className="flex items-center gap-1.5">
                          <Button
                            variant="outline"
                            size="sm"
                            onClick={() => {
                              updateRules({
                                variants: {
                                  variants: [{ name: 'rollout', value: flag.data.flagValueType === 'Boolean' ? 'true' : '', percentage: 10 }],
                                  attribute: 'targetingKey',
                                },
                              });
                            }}
                          >
                            Rollout 10%
                          </Button>
                          <Button
                            variant="outline"
                            size="sm"
                            onClick={() => {
                              updateRules({
                                variants: {
                                  variants: [
                                    { name: 'control', value: flag.data.flagValueType === 'Boolean' ? 'false' : '', percentage: 50 },
                                    { name: 'treatment', value: flag.data.flagValueType === 'Boolean' ? 'true' : '', percentage: 50 },
                                  ],
                                  attribute: 'targetingKey',
                                },
                              });
                            }}
                          >
                            A/B 50/50
                          </Button>
                          <Button
                            variant="outline"
                            size="sm"
                            onClick={() => {
                              updateRules({
                                variants: {
                                  variants: [{ name: 'variant-1', value: '', percentage: 0 }],
                                  attribute: 'targetingKey',
                                },
                              });
                            }}
                          >
                            <Plus className="w-3.5 h-3.5" />
                            Custom
                          </Button>
                        </div>
                      )}
                    </div>
                    {rules.variants && rules.variants.variants.length > 0 && (
                    <div className="p-3 sm:p-4 space-y-4">
                  {(
                    <div className="space-y-4">
                      {/* Target by key or attribute */}
                      <div className="flex flex-col sm:flex-row sm:items-center gap-2 sm:gap-4">
                        <Label className="text-sm text-muted-foreground whitespace-nowrap">Target by</Label>
                        <KeyCombobox
                          value={rules.variants.attribute}
                          onChange={(value) => {
                            setRules(prev => {
                              if (!prev?.variants) return prev;
                              return {
                                ...prev,
                                variants: { ...prev.variants, attribute: value },
                              };
                            });
                            setHasChanges(true);
                          }}
                          suggestions={keySuggestions}
                          placeholder="Select attribute..."
                          disabled={!canUpdateRules}
                          className={cn(
                            "w-full sm:w-56",
                            !rules.variants.attribute.trim() && "border-destructive"
                          )}
                        />
                      </div>

                      {/* Allocation bar */}
                      <div className="space-y-2 pt-3 border-t border-border">
                        <div className="flex items-center justify-between text-sm">
                          <span className="text-muted-foreground">Traffic allocation</span>
                          <span className={cn(
                            "font-medium",
                            rules.variants.variants.reduce((sum, v) => sum + v.percentage, 0) < 100
                              ? "text-muted-foreground"
                              : "text-foreground"
                          )}>
                            {rules.variants.variants.reduce((sum, v) => sum + v.percentage, 0)}% allocated
                            {rules.variants.variants.reduce((sum, v) => sum + v.percentage, 0) < 100 && (
                              <span className="font-normal"> ({100 - rules.variants.variants.reduce((sum, v) => sum + v.percentage, 0)}% default)</span>
                            )}
                          </span>
                        </div>
                        <div className="h-2 bg-muted overflow-hidden flex gap-px">
                          {rules.variants.variants.map((variant, idx) => (
                            // eslint-disable-next-line react-x/no-array-index-key -- variant order matches visual display
                            <div key={idx} className={cn(
                                "h-full transition-all",
                                VARIANT_COLORS[idx % VARIANT_COLORS.length]
                              )}
                              style={{ width: `${variant.percentage}%` }}
                              title={`${variant.name}: ${variant.percentage}%`}
                            />
                          ))}
                        </div>
                      </div>

                      {/* Variants list */}
                      <div className="space-y-3">
                        {rules.variants.variants.map((variant, idx) => (
                          // eslint-disable-next-line react-x/no-array-index-key -- variants managed as batch without stable IDs
                          <div key={idx} className="p-3 bg-background rounded-lg border border-border space-y-3">
                            {/* Row 1: color dot, name, delete */}
                            <div className="flex items-center gap-3">
                              <div className={cn(
                                "w-2.5 h-2.5 rounded-[2px] shrink-0",
                                VARIANT_COLORS[idx % VARIANT_COLORS.length]
                              )} />
                              <Input
                                className={cn(
                                  "flex-1 sm:flex-none sm:w-32",
                                  (!variant.name.trim() || rules.variants?.variants.some((v, i) => i !== idx && v.name.trim().toLowerCase() === variant.name.trim().toLowerCase())) && "border-destructive"
                                )}
                                placeholder="name"
                                value={variant.name}
                                onChange={(e) => {
                                  if (rules.variants) {
                                  const newVariants = [...rules.variants.variants];
                                  newVariants[idx] = { ...newVariants[idx], name: e.target.value };
                                  updateRules({ variants: { ...rules.variants, variants: newVariants } });
                                }
                                }}
                                disabled={!canUpdateRules}
                              />
                              {canUpdateRules && (
                                <Button
                                  variant="ghost"
                                  size="icon"
                                  className="text-muted-foreground hover:text-destructive h-8 w-8 shrink-0 sm:hidden"
                                  onClick={() => {
                                    if (rules.variants) {
                                      if (rules.variants.variants.length === 1) {
                                        updateRules({ variants: undefined });
                                      } else {
                                        const newVariants = rules.variants.variants.filter((_, i) => i !== idx);
                                        updateRules({ variants: { ...rules.variants, variants: newVariants } });
                                      }
                                    }
                                  }}
                                >
                                  <Trash2 className="w-4 h-4" />
                                </Button>
                              )}
                            </div>
                            {/* Row 2: value + slider (mobile) OR value + slider + delete (desktop) */}
                            <div className="flex items-center gap-3">
                              {flag.data.flagValueType === 'Boolean' ? (
                                <Select
                                  value={variant.value}
                                  onValueChange={(value) => {
                                    if (rules.variants) {
                                      const newVariants = [...rules.variants.variants];
                                      newVariants[idx] = { ...newVariants[idx], value };
                                      updateRules({ variants: { ...rules.variants, variants: newVariants } });
                                    }
                                  }}
                                  disabled={!canUpdateRules}
                                >
                                  <SelectTrigger className={cn("w-24 shrink-0", !variant.value && "border-destructive")}>
                                    <SelectValue placeholder="value" />
                                  </SelectTrigger>
                                  <SelectContent>
                                    <SelectItem value="true">true</SelectItem>
                                    <SelectItem value="false">false</SelectItem>
                                  </SelectContent>
                                </Select>
                              ) : flag.data.flagValueType !== 'Object' && (
                                <Input
                                  className={cn("w-24 sm:w-32 shrink-0", !variant.value && "border-destructive")}
                                  placeholder="value"
                                  value={variant.value}
                                  onChange={(e) => {
                                    if (rules.variants) {
                                      const newVariants = [...rules.variants.variants];
                                      newVariants[idx] = { ...newVariants[idx], value: e.target.value };
                                      updateRules({ variants: { ...rules.variants, variants: newVariants } });
                                    }
                                  }}
                                  type={flag.data.flagValueType === 'Integer' || flag.data.flagValueType === 'Decimal' ? 'number' : 'text'}
                                  disabled={!canUpdateRules}
                                />
                              )}
                              <div className="flex items-center gap-2 flex-1">
                                <Slider
                                  value={[variant.percentage]}
                                  onValueChange={([value]: number[]) => {
                                    if (rules.variants) {
                                      const othersTotal = rules.variants.variants.reduce((sum, v, i) => i === idx ? sum : sum + v.percentage, 0);
                                      const maxAllowed = 100 - othersTotal;
                                      const clampedValue = Math.min(value, maxAllowed);
                                      const newVariants = [...rules.variants.variants];
                                      newVariants[idx] = { ...newVariants[idx], percentage: clampedValue };
                                      updateRules({ variants: { ...rules.variants, variants: newVariants } });
                                    }
                                  }}
                                  max={100}
                                  step={1}
                                  className="flex-1"
                                  disabled={!canUpdateRules}
                                />
                                <span className="text-sm w-10 sm:w-12 text-right shrink-0">{variant.percentage}%</span>
                              </div>
                              {canUpdateRules && (
                                <Button
                                  variant="ghost"
                                  size="icon"
                                  className="text-muted-foreground hover:text-destructive h-8 w-8 shrink-0 hidden sm:flex"
                                  onClick={() => {
                                    if (rules.variants) {
                                      if (rules.variants.variants.length === 1) {
                                        // Last variant - disable rollout entirely
                                        updateRules({ variants: undefined });
                                      } else {
                                        const newVariants = rules.variants.variants.filter((_, i) => i !== idx);
                                        updateRules({ variants: { ...rules.variants, variants: newVariants } });
                                      }
                                    }
                                  }}
                                >
                                  <Trash2 className="w-4 h-4" />
                                </Button>
                              )}
                            </div>
                            {/* Object value on separate row */}
                            {flag.data.flagValueType === 'Object' && (
                              <div className="ml-6 max-w-xl">
                                <JsonEditor
                                  value={variant.value}
                                  onChange={(value) => {
                                    if (rules.variants) {
                                      const newVariants = [...rules.variants.variants];
                                      newVariants[idx] = { ...newVariants[idx], value };
                                      updateRules({ variants: { ...rules.variants, variants: newVariants } });
                                    }
                                  }}
                                  onValidationChange={(isValid) => {
                                    setJsonValidation(prev => ({
                                      ...prev,
                                      variants: { ...prev.variants, [`variant-${idx}`]: isValid }
                                    }));
                                  }}
                                  disabled={!canUpdateRules}
                                  minHeight="100px"
                                />
                              </div>
                            )}
                          </div>
                        ))}
                      </div>

                      {/* Footer with add variant and default value note */}
                      <div className="flex flex-col sm:flex-row sm:items-center sm:justify-between gap-3 pt-3 border-t border-border">
                        {canUpdateRules && rules.variants.variants.length < 4 && (
                          <Button
                            variant="outline"
                            size="sm"
                            onClick={() => {
                              if (rules.variants) {
                                const newVariants = [
                                  ...rules.variants.variants,
                                  { name: `variant-${rules.variants.variants.length + 1}`, value: '', percentage: 0 },
                                ];
                                updateRules({ variants: { ...rules.variants, variants: newVariants } });
                              }
                            }}
                          >
                            <Plus className="w-4 h-4" />
                            Add Variant
                          </Button>
                        )}
                        {rules.variants.variants.reduce((sum, v) => sum + v.percentage, 0) < 100 && (
                          <div className="flex items-center gap-2 text-sm text-muted-foreground sm:ml-auto">
                            <div className="w-2.5 h-2.5 rounded-[2px] bg-muted border border-input shrink-0" />
                            <span className="truncate">{100 - rules.variants.variants.reduce((sum, v) => sum + v.percentage, 0)}% get default: {rules.defaultValue}</span>
                          </div>
                        )}
                      </div>
                    </div>
                  )}

                    </div>
                    )}
                  </div>
                </div>

                {/* Flow connector: Unallocated traffic */}
                <div className="pl-9 sm:pl-12 py-1.5">
                  <div className="flex items-center gap-2 text-xs text-muted-foreground">
                    <ArrowDown className="w-3.5 h-3.5 opacity-50" />
                    unallocated traffic
                  </div>
                </div>

                {/* Step 3: Default Value (catch-all) */}
                {flag.data.flagValueType === 'Boolean' && !hasRulesOrRollout ? (
                  <div className="relative pl-9 sm:pl-12">
                    <div className={cn(
                      "absolute left-0 sm:left-1 top-[5px] w-6 h-6 rounded-sm flex items-center justify-center text-[11px] font-semibold z-10",
                      "bg-card border border-foreground text-foreground"
                    )}>3</div>
                    <div className="space-y-3">
                      {rules.defaultValue === 'false' && rules.enabled && canUpdateRules && (
                        <div className="flex items-center gap-3 rounded-lg border border-warning/30 bg-warning/10 px-4 py-2.5">
                          <Info className="w-4 h-4 text-warning shrink-0" />
                          <div className="flex flex-col sm:flex-row sm:items-center gap-2 flex-1">
                            <p className="text-sm text-muted-foreground">
                              Flag is enabled but returns <code className="text-xs bg-warning/15 text-warning px-1.5 py-0.5 rounded">false</code> to all users.
                            </p>
                            <Button
                              variant="outline"
                              size="sm"
                              className="border-warning/40 text-warning hover:bg-warning/10 h-7 text-xs shrink-0"
                              onClick={() => { updateRules({ defaultValue: 'true' }); }}
                            >
                              Switch to true
                            </Button>
                          </div>
                        </div>
                      )}
                      <p className="text-sm text-muted-foreground">
                        All users receive <code className="text-xs bg-muted px-1.5 py-0.5 rounded font-semibold">true</code>
                      </p>
                    </div>
                  </div>
                ) : (
                  <div className="relative pl-9 sm:pl-12">
                    <div className={cn(
                      "absolute left-0 sm:left-1 top-[5px] w-6 h-6 rounded-sm flex items-center justify-center text-[11px] font-semibold z-10",
                      "bg-card border border-foreground text-foreground"
                    )}>3</div>
                    <div className="rounded-lg border border-dashed border-border overflow-hidden">
                      <div className="flex items-center justify-between px-4 py-2 bg-muted/30 border-b border-dashed border-border">
                        <div className="flex items-center gap-2.5">
                          <Flag className="w-4 h-4 text-muted-foreground" />
                          <span className="text-sm font-semibold">{hasRulesOrRollout ? 'Fallback Value' : 'Value'}</span>
                          {hasRulesOrRollout && (
                            <span className="text-xs text-muted-foreground">
                              catch-all
                            </span>
                          )}
                        </div>
                      </div>
                      <div className="p-4 space-y-3">
                        <p className="text-xs text-muted-foreground">
                          {hasRulesOrRollout
                            ? "Returned to users who don't match any targeting rule or rollout above."
                            : 'The value returned to all users when the flag is enabled.'}
                        </p>
                        <div className="flex items-center gap-4">
                          {flag.data.flagValueType === 'Boolean' ? (
                            <Select
                              value={rules.defaultValue}
                              onValueChange={(value) => { updateRules({ defaultValue: value }); }}
                              disabled={!canUpdateRules}
                            >
                              <SelectTrigger className="w-48">
                                <SelectValue />
                              </SelectTrigger>
                              <SelectContent>
                                <SelectItem value="true">true</SelectItem>
                                <SelectItem value="false">false</SelectItem>
                              </SelectContent>
                            </Select>
                          ) : flag.data.flagValueType === 'Object' ? (
                            <div className="flex-1 max-w-xl">
                              <JsonEditor
                                value={rules.defaultValue}
                                onChange={(value) => { updateRules({ defaultValue: value }); }}
                                onValidationChange={(isValid) => { setJsonValidation(prev => ({ ...prev, defaultValue: isValid })); }}
                                disabled={!canUpdateRules}
                              />
                            </div>
                          ) : (
                            <div className="flex items-center gap-2">
                              <Input
                                value={rules.defaultValue}
                                onChange={(e) => { updateRules({ defaultValue: e.target.value }); }}
                                placeholder="Value"
                                className={cn("w-48", hasEmptyDefaultValue && "border-destructive")}
                                type={flag.data.flagValueType === 'Integer' || flag.data.flagValueType === 'Decimal' ? 'number' : 'text'}
                                disabled={!canUpdateRules}
                              />
                              {hasEmptyDefaultValue && (
                                <span className="text-sm text-destructive">Required</span>
                              )}
                            </div>
                          )}
                        </div>
                      </div>
                    </div>
                  </div>
                )}

              </div>

              {/* Version History section */}
              {isHistoryExpanded && (
            <div ref={historySectionRef} className="mt-6 border-t border-border pt-4">
              <div className="flex items-center justify-between mb-4">
                <div className="flex items-center gap-2">
                  <History className="w-4 h-4 text-muted-foreground" />
                  <span className="text-sm font-medium">Version History</span>
                  {totalVersions > 0 && (
                    <span className="text-xs text-muted-foreground">
                      ({totalVersions} version{totalVersions !== 1 ? 's' : ''})
                    </span>
                  )}
                </div>
                <Button
                  variant="ghost"
                  size="sm"
                  onClick={() => setIsHistoryExpanded(false)}
                  className="h-7 w-7 p-0"
                >
                  <X className="w-4 h-4" />
                </Button>
              </div>

              <div>
                <div className="mt-4 space-y-4">
                  <p className="text-sm text-muted-foreground">
                    Rule change history for this environment. Expand a version to see its full configuration, or restore to roll back changes.
                  </p>

                  {versions.length === 0 ? (
                    <div className="text-center py-8 border border-dashed border-border rounded-lg">
                      <p className="text-sm text-muted-foreground">
                        No version history yet. Changes to rules will be tracked here.
                      </p>
                    </div>
                  ) : (
                    <div className="space-y-3">
                      {versions.map((version, idx) => {
                        const isLatest = historyPage === 0 && idx === 0;
                        const isExpanded = expandedVersionId === version.version;
                        const date = new Date(version.createdAt);
                        const relative = formatRelativeTime(date);
                        return (
                          <div
                            key={version.version}
                            className={cn(
                              'border rounded-lg',
                              isLatest ? 'border-input bg-muted/40' : 'border-border'
                            )}
                          >
                            <div className="flex items-center justify-between p-4">
                              <button
                                onClick={() => setExpandedVersionId(isExpanded ? null : version.version)}
                                className="flex items-center gap-4 text-left flex-1 min-w-0"
                              >
                                {isExpanded ? (
                                  <ChevronDown className="w-4 h-4 text-muted-foreground shrink-0" />
                                ) : (
                                  <ChevronRight className="w-4 h-4 text-muted-foreground shrink-0" />
                                )}
                                <div className="flex flex-col items-center shrink-0">
                                  <span className="text-sm font-mono font-medium">v{version.version}</span>
                                </div>
                                <div className="min-w-0">
                                  <div className="flex items-center gap-2">
                                    {isLatest && (
                                      <Badge variant="secondary" className="text-xs">Current</Badge>
                                    )}
                                    <span className="text-sm text-muted-foreground">
                                      {version.user ? `${version.user.firstName} ${version.user.lastName}` : 'System'}
                                    </span>
                                  </div>
                                  <div className="text-xs text-muted-foreground mt-0.5" title={formatDateTime(date)}>
                                    {relative}
                                  </div>
                                  <div className="flex flex-wrap gap-2 mt-1.5">
                                    <Badge variant={version.snapshot.enabled ? 'default' : 'secondary'} className="text-xs">
                                      {version.snapshot.enabled ? 'Enabled' : 'Disabled'}
                                    </Badge>
                                    <span className="text-xs text-muted-foreground">
                                      default: <code className="bg-muted px-1 py-0.5 rounded">{version.snapshot.defaultValue}</code>
                                    </span>
                                    {version.snapshot.matchRules.length > 0 && (
                                      <span className="text-xs text-muted-foreground">
                                        {version.snapshot.matchRules.length} rule{version.snapshot.matchRules.length !== 1 ? 's' : ''}
                                      </span>
                                    )}
                                    {version.snapshot.variants && version.snapshot.variants.variants.length > 0 && (
                                      <span className="text-xs text-muted-foreground">
                                        {version.snapshot.variants.variants.length} variant{version.snapshot.variants.variants.length !== 1 ? 's' : ''}
                                      </span>
                                    )}
                                  </div>
                                </div>
                              </button>
                              {!isLatest && canUpdateRules && (
                                <Button
                                  variant="outline"
                                  size="sm"
                                  onClick={() => { setRollbackVersion(version); }}
                                  className="shrink-0 ml-2"
                                >
                                  <RotateCcw className="w-3.5 h-3.5" />
                                  Restore
                                </Button>
                              )}
                            </div>
                            {isExpanded && (
                              <div className="border-t border-border px-4 py-3">
                                <VersionSnapshotDetail snapshot={version.snapshot} segments={segments} />
                              </div>
                            )}
                          </div>
                        );
                      })}
                    </div>
                  )}

                  {totalVersionPages > 1 && (
                    <div className="flex items-center justify-center gap-3 pt-2">
                      <Button
                        variant="outline"
                        size="sm"
                        onClick={() => setHistoryPage(p => p - 1)}
                        disabled={historyPage === 0}
                      >
                        Previous
                      </Button>
                      <span className="text-sm text-muted-foreground">
                        Page {historyPage + 1} of {totalVersionPages}
                      </span>
                      <Button
                        variant="outline"
                        size="sm"
                        onClick={() => setHistoryPage(p => p + 1)}
                        disabled={historyPage >= totalVersionPages - 1}
                      >
                        Next
                      </Button>
                    </div>
                  )}
                </div>
              </div>
            </div>
              )}

            </div>
          )}
        </Card>
      )}
    </div>
  );
}
