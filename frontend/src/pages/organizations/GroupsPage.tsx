import { EmptyState } from '@/components/ui/empty-state';
import { useState } from 'react';
import { Link, useParams } from 'react-router-dom';
import { useQuery, useQueryClient } from '@tanstack/react-query';
import { PageHeader } from '@/components/layout';
import { Button } from '@/components/ui/button';
import { Card, CardContent, CardDescription, CardHeader, CardTitle } from '@/components/ui/card';
import { Dialog, DialogContent, DialogDescription, DialogFooter, DialogHeader, DialogTitle, DialogTrigger } from '@/components/ui/dialog';
import { ConfirmDeleteDialog } from '@/components/ui/confirm-delete-dialog';
import { Input } from '@/components/ui/input';
import { Label } from '@/components/ui/label';
import { Skeleton } from '@/components/ui/skeleton';
import { Alert, AlertDescription } from '@/components/ui/alert';
import { useToast } from '@/hooks/use-toast';
import { getGroups, createGroup, deleteGroup } from '@/api/groups';
import { ApiError } from '@/api/client';
import type { Group } from '@/api/types';
import { Badge } from '@/components/ui/badge';
import { Users, Plus, Trash2, ArrowRight, Shield } from 'lucide-react';

export function GroupsPage() {
  const { orgId } = useParams<{ orgId: string }>();
  const { toast } = useToast();
  const queryClient = useQueryClient();

  // Create dialog state
  const [isCreateOpen, setIsCreateOpen] = useState(false);
  const [newGroupName, setNewGroupName] = useState('');
  const [newGroupDescription, setNewGroupDescription] = useState('');
  const [isCreating, setIsCreating] = useState(false);

  // Delete dialog state
  const [groupToDelete, setGroupToDelete] = useState<Group | null>(null);
  const [isDeleting, setIsDeleting] = useState(false);

  const { data: groups = [], isLoading, error: groupsError } = useQuery({
    queryKey: ['groups', orgId],
    queryFn: () => getGroups(Number(orgId)),
    enabled: !!orgId,
  });

  const error = groupsError instanceof ApiError ? groupsError.message : groupsError ? 'Failed to load groups' : '';

  const handleCreate = async () => {
    if (!orgId || !newGroupName.trim()) return;

    setIsCreating(true);
    try {
      await createGroup(Number(orgId), {
        name: newGroupName.trim(),
        description: newGroupDescription.trim() || undefined,
      });
      setIsCreateOpen(false);
      setNewGroupName('');
      setNewGroupDescription('');
      await queryClient.invalidateQueries({ queryKey: ['groups', orgId] });
      toast({ title: 'Group created', description: 'The group has been created successfully.', variant: 'success' });
    } catch (err) {
      toast({
        title: 'Error',
        description: err instanceof ApiError ? err.message : 'Failed to create group',
        variant: 'destructive',
      });
    } finally {
      setIsCreating(false);
    }
  };

  const handleDelete = async () => {
    if (!orgId || !groupToDelete) return;

    setIsDeleting(true);
    try {
      await deleteGroup(Number(orgId), groupToDelete.id);
      await queryClient.invalidateQueries({ queryKey: ['groups', orgId] });
      toast({ title: 'Group deleted', description: 'The group has been deleted.', variant: 'success' });
      setGroupToDelete(null);
    } catch (err) {
      toast({
        title: 'Error',
        description: err instanceof ApiError ? err.message : 'Failed to delete group',
        variant: 'destructive',
      });
    } finally {
      setIsDeleting(false);
    }
  };

  if (isLoading) {
    return (
      <div>
        <PageHeader title="Groups" description="Manage groups and their permissions" />
        <div className="grid grid-cols-1 md:grid-cols-2 lg:grid-cols-3 gap-4">
          {[1, 2, 3].map((i) => (
            <Skeleton key={i} className="h-32" />
          ))}
        </div>
      </div>
    );
  }

  if (error) {
    return (
      <div>
        <PageHeader title="Groups" description="Manage groups and their permissions" />
        <Alert variant="destructive">
          <AlertDescription>{error}</AlertDescription>
        </Alert>
      </div>
    );
  }

  return (
    <div>
      <PageHeader
        title="Groups"
        description="Manage groups and their permissions"
        actions={
          <Dialog open={isCreateOpen} onOpenChange={setIsCreateOpen}>
            <DialogTrigger asChild>
              <Button className="bg-primary hover:bg-primary-dark">
                <Plus className="w-4 h-4" />
                Create Group
              </Button>
            </DialogTrigger>
            <DialogContent>
              <form onSubmit={(e) => { e.preventDefault(); void handleCreate(); }}>
                <DialogHeader>
                  <DialogTitle>Create Group</DialogTitle>
                  <DialogDescription>
                    Create a new group to organize team members and assign roles collectively.
                  </DialogDescription>
                </DialogHeader>
                <div className="space-y-4 py-4">
                  <div className="space-y-2">
                    <Label htmlFor="name">Name</Label>
                    <Input
                      id="name"
                      placeholder="Engineering Team"
                      value={newGroupName}
                      onChange={(e) => { setNewGroupName(e.target.value); }}
                    />
                  </div>
                  <div className="space-y-2">
                    <Label htmlFor="description">Description (optional)</Label>
                    <Input
                      id="description"
                      placeholder="A brief description of this group"
                      value={newGroupDescription}
                      onChange={(e: React.ChangeEvent<HTMLInputElement>) => { setNewGroupDescription(e.target.value); }}
                    />
                  </div>
                </div>
                <DialogFooter>
                  <Button type="button" variant="outline" onClick={() => { setIsCreateOpen(false); }}>
                    Cancel
                  </Button>
                  <Button type="submit" className="bg-primary hover:bg-primary-dark" disabled={isCreating || !newGroupName.trim()}>
                    {isCreating ? 'Creating...' : 'Create Group'}
                  </Button>
                </DialogFooter>
              </form>
            </DialogContent>
          </Dialog>
        }
      />

      {groups.length === 0 ? (
        <Card>
<EmptyState title="No groups yet" description="Create groups to organize team members and assign roles to multiple users at once.">
<Button className="bg-primary hover:bg-primary-dark" onClick={() => { setIsCreateOpen(true); }}>
              <Plus className="w-4 h-4" />
              Create your first group
            </Button>
</EmptyState>
</Card>
      ) : (
        <div className="grid grid-cols-1 md:grid-cols-2 lg:grid-cols-3 gap-4">
          {groups.map((group) => (
            <Card key={group.id} className="hover:border-ring transition-colors group">
              <CardHeader className="pb-2">
                <div className="flex items-start justify-between">
                  <Link to={`/orgs/${orgId}/groups/${group.id}`} className="flex-1">
                    <CardTitle className="flex items-center justify-between text-base group-hover:text-primary transition-colors">
                      <span className="flex items-center gap-2">
                        {group.name}
                        {group.isProtected && (
                          <Badge variant="secondary" className="font-normal text-xs">
                            <Shield className="w-3 h-3 mr-1" />
                            Protected
                          </Badge>
                        )}
                      </span>
                      <ArrowRight className="w-4 h-4 text-muted-foreground group-hover:text-primary transition-colors" />
                    </CardTitle>
                    {group.description && (
                      <CardDescription className="mt-1">{group.description}</CardDescription>
                    )}
                  </Link>
                </div>
              </CardHeader>
              <CardContent>
                <div className="flex items-center justify-between">
                  <div className="flex items-center gap-2 text-sm text-muted-foreground">
                    <Users className="w-4 h-4" />
                    <span>{group.memberCount} {group.memberCount === 1 ? 'member' : 'members'}</span>
                  </div>
                  {!group.isProtected && (
                    <Button
                      variant="ghost"
                      size="icon"
                      className="text-muted-foreground hover:text-destructive"
                      aria-label={`Delete ${group.name}`}
                      onClick={(e) => {
                        e.preventDefault();
                        setGroupToDelete(group);
                      }}
                    >
                      <Trash2 className="w-4 h-4" />
                    </Button>
                  )}
                </div>
              </CardContent>
            </Card>
          ))}
        </div>
      )}

      {/* Delete Confirmation Dialog */}
      {groupToDelete && (
        <ConfirmDeleteDialog
          open={!!groupToDelete}
          onOpenChange={(open) => !open && setGroupToDelete(null)}
          title="Delete Group"
          description={`Are you sure you want to delete "${groupToDelete.name}"? All role assignments for this group will be removed. Members will lose any permissions granted through this group.`}
          confirmText={groupToDelete.name}
          onConfirm={handleDelete}
          isDeleting={isDeleting}
        />
      )}
    </div>
  );
}
