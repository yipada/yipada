import { useState, useEffect } from 'react';
import { useParams, useNavigate } from 'react-router-dom';
import { usePermissions } from '@/lib/permissions-context';
import { DndContext, closestCenter, KeyboardSensor, PointerSensor, useSensor, useSensors } from '@dnd-kit/core';
import type { DragEndEvent } from '@dnd-kit/core';
import { arrayMove, SortableContext, sortableKeyboardCoordinates, useSortable, verticalListSortingStrategy } from '@dnd-kit/sortable';
import { CSS } from '@dnd-kit/utilities';
import { Button } from '@/components/ui/button';
import { Card } from '@/components/ui/card';
import { Input } from '@/components/ui/input';
import { KeyCombobox, type ContextKeySuggestion } from '@/components/ui/key-combobox';
import { getContextKeySuggestions } from '@/api/context-keys';
import { Label } from '@/components/ui/label';
import { Skeleton } from '@/components/ui/skeleton';
import { Alert, AlertDescription } from '@/components/ui/alert';
import { useToast } from '@/hooks/use-toast';
import { getSegment, updateSegment, deleteSegment } from '@/api/segments';
import { ApiError } from '@/api/client';
import type { Segment, SegmentRule, MatchCondition, MatchType } from '@/api/types';
import { Plus, Trash2, Save, ArrowLeft, Pencil, X, GripVertical } from 'lucide-react';
import { cn } from '@/lib/utils';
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

// Match types for conditions, grouped by category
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

function isNumericMatchType(matchType: MatchType): boolean {
  return matchType.startsWith('Number');
}

function createEmptyCondition(): MatchCondition {
  return { key: '', value: '', matchType: 'Equals' };
}

function createEmptyRule(): SegmentRule {
  return { conditions: [createEmptyCondition()] };
}

// Sortable rule card component
interface SortableRuleCardProps {
  id: string;
  rule: SegmentRule;
  ruleIndex: number;
  canEdit: boolean;
  keySuggestions: ContextKeySuggestion[];
  removeRule: (index: number) => void;
  addCondition: (ruleIndex: number) => void;
  updateCondition: (ruleIndex: number, condIndex: number, updates: Partial<MatchCondition>) => void;
  removeCondition: (ruleIndex: number, condIndex: number) => void;
}

function SortableRuleCard({
  id,
  rule,
  ruleIndex,
  canEdit,
  keySuggestions,
  removeRule,
  addCondition,
  updateCondition,
  removeCondition,
}: SortableRuleCardProps) {
  const { attributes, listeners, setNodeRef, transform, transition, isDragging } = useSortable({ id });

  const style = {
    transform: CSS.Transform.toString(transform),
    transition,
    opacity: isDragging ? 0.5 : 1,
  };

  const conditions = rule.conditions ?? [];

  return (
    <div
      ref={setNodeRef}
      style={style}
      className={cn('border border-border rounded-lg', isDragging && 'border-ring bg-muted')}
    >
      {/* Rule Header */}
      <div className="flex items-center justify-between px-4 py-1.5 border-b border-border">
        <div className="flex items-center gap-4">
          {canEdit && (
            <button
              {...attributes}
              {...listeners}
              className="cursor-grab active:cursor-grabbing text-muted-foreground hover:text-foreground"
            >
              <GripVertical className="w-4 h-4" />
            </button>
          )}
          <span className="text-sm font-medium">Rule {ruleIndex + 1}</span>
        </div>
        {canEdit && (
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

      {/* Rule Body - Conditions */}
      <div className="p-4 space-y-2">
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
                disabled={!canEdit}
              />
              <Select
                value={condition.matchType}
                onValueChange={(value) => { updateCondition(ruleIndex, condIndex, { matchType: value as MatchType }); }}
                disabled={!canEdit}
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
                  className="flex-1 sm:w-40"
                  type={isNumericMatchType(condition.matchType) ? 'number' : 'text'}
                  step={isNumericMatchType(condition.matchType) ? 'any' : undefined}
                  placeholder={isNumericMatchType(condition.matchType) ? '0' : 'value'}
                  value={condition.value}
                  onChange={(e) => { updateCondition(ruleIndex, condIndex, { value: e.target.value }); }}
                  disabled={!canEdit}
                />
                {conditions.length > 1 && canEdit && (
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
        {canEdit && (
          <Button
            variant="ghost"
            size="sm"
            className="text-muted-foreground ml-10"
            onClick={() => { addCondition(ruleIndex); }}
          >
            <Plus className="w-4 h-4" />
            Add condition
          </Button>
        )}
      </div>
    </div>
  );
}

export function SegmentDetailPage() {
  const { orgId, projectId, segmentId } = useParams<{ orgId: string; projectId: string; segmentId: string }>();
  const navigate = useNavigate();
  const { can } = usePermissions();
  const { toast } = useToast();

  // Permission checks
  const canEdit = can('project:segment_manage', projectId ? Number(projectId) : undefined);
  const canDelete = can('project:segment_manage', projectId ? Number(projectId) : undefined);

  const [segment, setSegment] = useState<Segment | null>(null);
  const [name, setName] = useState('');
  const [description, setDescription] = useState('');
  const [rules, setRules] = useState<SegmentRule[]>([]);
  const [ruleIds, setRuleIds] = useState<string[]>([]);
  const [ruleIdCounter, setRuleIdCounter] = useState(0);
  const [keySuggestions, setKeySuggestions] = useState<ContextKeySuggestion[]>([]);

  const [isLoading, setIsLoading] = useState(true);
  const [isSaving, setIsSaving] = useState(false);
  const [error, setError] = useState('');
  const [hasChanges, setHasChanges] = useState(false);

  // Delete dialog
  const [isDeleteOpen, setIsDeleteOpen] = useState(false);
  const [isDeleting, setIsDeleting] = useState(false);

  // Edit name dialog
  const [isEditOpen, setIsEditOpen] = useState(false);
  const [editName, setEditName] = useState('');
  const [editDescription, setEditDescription] = useState('');
  const [isSavingDetails, setIsSavingDetails] = useState(false);

  // Generate a new unique rule ID
  const nextRuleId = () => {
    const id = `rule-${ruleIdCounter}`;
    setRuleIdCounter(prev => prev + 1);
    return id;
  };

  // Fetch segment
  useEffect(() => {
    const fetchData = async () => {
      if (!orgId || !projectId || !segmentId) return;

      try {
        setIsLoading(true);
        const seg = await getSegment(Number(orgId), Number(projectId), Number(segmentId));
        setSegment(seg);
        setName(seg.data.name);
        setDescription(seg.data.description ?? '');
        setRules(seg.data.rules);
        // Generate IDs for loaded rules
        const newIds: string[] = seg.data.rules.map((_, idx) => `rule-${idx}`);
        setRuleIds(newIds);
        setRuleIdCounter(seg.data.rules.length);
        setError('');
      } catch (err) {
        setError(err instanceof ApiError ? err.message : 'Failed to load segment');
      } finally {
        setIsLoading(false);
      }
    };
    void fetchData();
  }, [orgId, projectId, segmentId]);

  // Fetch context key suggestions
  useEffect(() => {
    if (orgId && projectId) {
      getContextKeySuggestions(Number(orgId), Number(projectId))
        .then(setKeySuggestions)
        .catch(() => { setKeySuggestions([]); });
    }
  }, [orgId, projectId]);

  const handleSave = async () => {
    if (!orgId || !projectId || !segmentId) return;

    setIsSaving(true);
    try {
      await updateSegment(Number(orgId), Number(projectId), Number(segmentId), {
        name,
        description: description || undefined,
        rules,
      });
      toast({ title: 'Segment saved', description: 'Segment rules have been updated.', variant: 'success' });
      setHasChanges(false);
    } catch (err) {
      toast({
        title: 'Error',
        description: err instanceof ApiError ? err.message : 'Failed to save segment',
        variant: 'destructive',
      });
    } finally {
      setIsSaving(false);
    }
  };

  const handleDelete = async () => {
    if (!orgId || !projectId || !segmentId) return;

    setIsDeleting(true);
    try {
      await deleteSegment(Number(orgId), Number(projectId), Number(segmentId));
      toast({ title: 'Segment deleted', description: 'The segment has been deleted.', variant: 'success' });
      void navigate(`/orgs/${orgId}/projects/${projectId}/segments`);
    } catch (err) {
      toast({
        title: 'Error',
        description: err instanceof ApiError ? err.message : 'Failed to delete segment',
        variant: 'destructive',
      });
    } finally {
      setIsDeleting(false);
    }
  };

  const openEditDialog = () => {
    setEditName(name);
    setEditDescription(description);
    setIsEditOpen(true);
  };

  const handleSaveDetails = async () => {
    if (!orgId || !projectId || !segmentId) return;

    setIsSavingDetails(true);
    try {
      await updateSegment(Number(orgId), Number(projectId), Number(segmentId), {
        name: editName,
        description: editDescription || undefined,
        rules,
      });
      setName(editName);
      setDescription(editDescription);
      setSegment(segment ? { ...segment, data: { ...segment.data, name: editName, description: editDescription || undefined } } : null);
      toast({ title: 'Segment updated', description: 'Segment details have been saved.', variant: 'success' });
      setIsEditOpen(false);
    } catch (err) {
      toast({
        title: 'Error',
        description: err instanceof ApiError ? err.message : 'Failed to update segment',
        variant: 'destructive',
      });
    } finally {
      setIsSavingDetails(false);
    }
  };

  const addRule = () => {
    const newRule = createEmptyRule();
    setRuleIds(prev => [...prev, nextRuleId()]);
    setRules(prev => [...prev, newRule]);
    setHasChanges(true);
  };

  const removeRule = (index: number) => {
    setRuleIds(prev => prev.filter((_, i) => i !== index));
    setRules(prev => prev.filter((_, i) => i !== index));
    setHasChanges(true);
  };

  const addCondition = (ruleIndex: number) => {
    const newRules = [...rules];
    const conditions = newRules[ruleIndex].conditions ?? [];
    newRules[ruleIndex] = { ...newRules[ruleIndex], conditions: [...conditions, createEmptyCondition()] };
    setRules(newRules);
    setHasChanges(true);
  };

  const updateCondition = (ruleIndex: number, condIndex: number, updates: Partial<MatchCondition>) => {
    const newRules = [...rules];
    const conditions = [...(newRules[ruleIndex].conditions ?? [])];
    conditions[condIndex] = { ...conditions[condIndex], ...updates };
    newRules[ruleIndex] = { ...newRules[ruleIndex], conditions };
    setRules(newRules);
    setHasChanges(true);
  };

  const removeCondition = (ruleIndex: number, condIndex: number) => {
    const newRules = [...rules];
    const conditions = (newRules[ruleIndex].conditions ?? []).filter((_, i) => i !== condIndex);
    newRules[ruleIndex] = { ...newRules[ruleIndex], conditions };
    setRules(newRules);
    setHasChanges(true);
  };

  // Drag and drop sensors
  const sensors = useSensors(
    useSensor(PointerSensor),
    useSensor(KeyboardSensor, { coordinateGetter: sortableKeyboardCoordinates })
  );

  const handleDragEnd = (event: DragEndEvent) => {
    const { active, over } = event;
    if (!over || active.id === over.id) return;

    const oldIndex = ruleIds.indexOf(String(active.id));
    const newIndex = ruleIds.indexOf(String(over.id));
    if (oldIndex === -1 || newIndex === -1) return;

    const reorderedRules = arrayMove(rules, oldIndex, newIndex);
    const reorderedIds = arrayMove(ruleIds, oldIndex, newIndex);
    setRuleIds(reorderedIds);
    setRules(reorderedRules);
    setHasChanges(true);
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

  if (error || !segment) {
    return (
      <Alert variant="destructive">
        <AlertDescription>{error || 'Segment not found'}</AlertDescription>
      </Alert>
    );
  }

  return (
    <div>
      {/* Header */}
      <div className="mb-4">
        <Button
          variant="ghost"
          size="sm"
          onClick={() => navigate(`/orgs/${orgId}/projects/${projectId}/segments`)}
          className="text-muted-foreground hover:text-foreground -ml-2 -mt-7 mb-0.5"
        >
          <ArrowLeft className="w-4 h-4" />
          Back to Segments
        </Button>
        <div className="flex flex-wrap items-center gap-x-4 gap-y-2">
          <div className="flex items-center gap-3 flex-1 min-w-[12rem]">
            <div>
              <h1 className="text-lg font-semibold">{name}</h1>
              {description && (
                <p className="text-sm text-muted-foreground truncate max-w-md">{description}</p>
              )}
            </div>
          </div>
          <div className="flex gap-2">
            {canEdit && (
              <Button variant="ghost" size="sm" onClick={openEditDialog}>
                <Pencil className="w-4 h-4" />
              </Button>
            )}
            {canDelete && (
              <Button variant="ghost" size="sm" className="text-muted-foreground hover:text-destructive" onClick={() => { setIsDeleteOpen(true); }}>
                <Trash2 className="w-4 h-4" />
              </Button>
            )}
          </div>
        </div>
      </div>

      {/* Edit Dialog */}
      <Dialog open={isEditOpen} onOpenChange={setIsEditOpen}>
        <DialogContent className="max-w-lg">
          <form onSubmit={(e) => { e.preventDefault(); void handleSaveDetails(); }}>
            <DialogHeader>
              <DialogTitle>Edit Segment</DialogTitle>
              <DialogDescription>
                Update the segment details.
              </DialogDescription>
            </DialogHeader>
            <div className="space-y-4 py-4">
              <div className="space-y-2">
                <Label htmlFor="edit-name">Name</Label>
                <Input
                  id="edit-name"
                  value={editName}
                  onChange={(e) => { setEditName(e.target.value); }}
                  placeholder="Segment name"
                />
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

      {/* Delete Dialog */}
      <ConfirmDeleteDialog
        open={isDeleteOpen}
        onOpenChange={setIsDeleteOpen}
        title="Delete Segment"
        description={`Are you sure you want to delete "${name}"? Any targeting rules that reference this segment will need to be updated. This action cannot be undone.`}
        confirmText={name}
        onConfirm={handleDelete}
        isDeleting={isDeleting}
      />

      {/* Main Content */}
      <Card className="p-6 space-y-6">
        {/* Status & Save */}
        <div className="flex flex-col items-start gap-3 sm:flex-row sm:items-center sm:justify-between">
          <p className="text-sm text-muted-foreground">
            Define rules to determine which users belong to this segment. All conditions within a rule must match (and). Any rule can match (or).
          </p>
          {canEdit && (
            <Button
              className="bg-primary hover:bg-primary-dark"
              onClick={handleSave}
              disabled={!hasChanges || isSaving}
            >
              <Save className="w-4 h-4" />
              {isSaving ? 'Saving...' : 'Save Changes'}
            </Button>
          )}
        </div>

        {/* Add Rule Button */}
        <div className="flex items-center justify-between">
          <span className="text-sm font-medium">Rules</span>
          {canEdit && (
            <Button size="sm" variant="outline" onClick={addRule}>
              <Plus className="w-4 h-4" />
              Add Rule
            </Button>
          )}
        </div>

        {/* Rules List */}
        {rules.length === 0 ? (
          <div className="text-center py-8 border border-dashed border-border rounded-lg">
            <p className="text-sm text-muted-foreground">
              No rules defined. Add a rule to define which users belong to this segment.
            </p>
          </div>
        ) : ruleIds.length !== rules.length ? (
          <div className="text-center py-8 border border-dashed border-border rounded-lg">
            <p className="text-sm text-muted-foreground">Loading...</p>
          </div>
        ) : (
          <DndContext sensors={sensors} collisionDetection={closestCenter} onDragEnd={handleDragEnd}>
            <SortableContext items={ruleIds} strategy={verticalListSortingStrategy}>
              <div className="space-y-4">
                {rules.map((rule, ruleIndex) => (
                  <SortableRuleCard
                    key={ruleIds[ruleIndex]}
                    id={ruleIds[ruleIndex]}
                    rule={rule}
                    ruleIndex={ruleIndex}
                    canEdit={canEdit}
                    keySuggestions={keySuggestions}
                    removeRule={removeRule}
                    addCondition={addCondition}
                    updateCondition={updateCondition}
                    removeCondition={removeCondition}
                  />
                ))}
              </div>
            </SortableContext>
          </DndContext>
        )}
      </Card>
    </div>
  );
}
