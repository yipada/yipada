import { CopyableLink } from '@/components/shared/CopyableLink';
import { EmptyState } from '@/components/ui/empty-state';
import { useState, useEffect } from 'react';
import { useParams, useSearchParams } from 'react-router-dom';
import { useQuery, useQueryClient } from '@tanstack/react-query';
import { useAuth } from '@/lib/auth-context';
import { usePermissions } from '@/lib/permissions-context';
import { PageHeader } from '@/components/layout';
import { Button } from '@/components/ui/button';
import { Card, CardContent } from '@/components/ui/card';
import { Table, TableBody, TableCell, TableHead, TableHeader, TableRow } from '@/components/ui/table';
import { Badge } from '@/components/ui/badge';
import { Dialog, DialogContent, DialogDescription, DialogFooter, DialogHeader, DialogTitle, DialogTrigger } from '@/components/ui/dialog';
import { Input } from '@/components/ui/input';
import { Label } from '@/components/ui/label';
import { Checkbox } from '@/components/ui/checkbox';
import { Skeleton } from '@/components/ui/skeleton';
import { Alert, AlertDescription } from '@/components/ui/alert';
import { useToast } from '@/hooks/use-toast';
import { getOrgMembers, updateMemberGroups, removeMember, getInvitations, createInvitation, revokeInvitation, resendInvitation } from '@/api/organizations';
import { getGroups } from '@/api/groups';
import { ApiError } from '@/api/client';
import type { OrgMemberInfo, Invitation, InvitationCreateResponse } from '@/api/types';
import { Select, SelectContent, SelectItem, SelectTrigger, SelectValue } from '@/components/ui/select';
import { Users, Mail, UserPlus, Trash2, Check, Clock, XCircle, Pencil, RefreshCw, Link as LinkIcon, Search, ChevronLeft, ChevronRight } from 'lucide-react';
import { cn } from '@/lib/utils';
import { formatExpiration } from '@/lib/date';

type SubTab = 'members' | 'invitations';

const MEMBER_PAGE_SIZE = 15;

export function TeamPage() {
  const { orgId } = useParams<{ orgId: string }>();
  const [searchParams, setSearchParams] = useSearchParams();
  const { user, authMode, emailEnabled } = useAuth();
  const inviteLinkNote = authMode === 'oidc'
    ? 'They join by signing in with SSO using this email address. The invitation expires after 7 days.'
    : 'Anyone with this link can join with the access you chose, so send it privately. It works once and expires after 7 days.';
  const { canManageMembers } = usePermissions();
  const { toast } = useToast();
  const queryClient = useQueryClient();

  // Tab state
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

  // Invite dialog state
  const [isInviteOpen, setIsInviteOpen] = useState(false);
  const [inviteEmail, setInviteEmail] = useState('');
  const [selectedGroupIds, setSelectedGroupIds] = useState<number[]>([]);
  const [isInviting, setIsInviting] = useState(false);
  const [createdInvite, setCreatedInvite] = useState<InvitationCreateResponse | null>(null);
  const [invitationToShare, setInvitationToShare] = useState<Invitation | null>(null);

  // Edit member groups dialog state
  const [memberToEdit, setMemberToEdit] = useState<OrgMemberInfo | null>(null);
  const [editGroupIds, setEditGroupIds] = useState<number[]>([]);
  const [isSavingGroups, setIsSavingGroups] = useState(false);

  // Remove member dialog state
  const [memberToRemove, setMemberToRemove] = useState<OrgMemberInfo | null>(null);
  const [isRemoving, setIsRemoving] = useState(false);

  // Revoke invitation dialog state
  const [invitationToRevoke, setInvitationToRevoke] = useState<Invitation | null>(null);
  const [isRevoking, setIsRevoking] = useState(false);

  // Resend invitation state
  const [resendingInvitationId, setResendingInvitationId] = useState<number | null>(null);

  // Fetch members
  const { data: membersData, isLoading: isMembersLoading, error: membersError } = useQuery({
    queryKey: ['orgMembers', orgId, memberSearch, memberPage],
    queryFn: () => getOrgMembers(Number(orgId), {
      search: memberSearch || undefined,
      limit: MEMBER_PAGE_SIZE,
      offset: memberPage * MEMBER_PAGE_SIZE,
    }),
    enabled: !!orgId,
    placeholderData: (prev) => prev,
  });
  const members = membersData?.items ?? [];
  const totalMembers = membersData?.total ?? 0;
  const totalMemberPages = Math.ceil(totalMembers / MEMBER_PAGE_SIZE);

  // Fetch invitations
  const { data: invitations = [], isLoading: isInvitationsLoading } = useQuery({
    queryKey: ['invitations', orgId],
    queryFn: () => getInvitations(Number(orgId)),
    enabled: !!orgId,
  });

  // Fetch groups
  const { data: allGroups = [], isLoading: isGroupsLoading } = useQuery({
    queryKey: ['groups', orgId],
    queryFn: () => getGroups(Number(orgId)),
    enabled: !!orgId,
  });

  const isInitialLoading = (!membersData && isMembersLoading) || isInvitationsLoading || isGroupsLoading;
  const error = membersError instanceof ApiError ? membersError.message : membersError ? 'Failed to load team data' : '';

  const refetchData = async () => {
    await Promise.all([
      queryClient.invalidateQueries({ queryKey: ['orgMembers', orgId] }),
      queryClient.invalidateQueries({ queryKey: ['invitations', orgId] }),
      queryClient.invalidateQueries({ queryKey: ['groups', orgId] }),
    ]);
  };

  const handleTabChange = (tab: SubTab) => {
    setSearchParams({ tab });
  };

  const handleOpenEditGroups = (member: OrgMemberInfo) => {
    setMemberToEdit(member);
    setEditGroupIds(member.groups.map(g => g.id));
  };

  const handleEditGroupToggle = (groupId: number) => {
    setEditGroupIds(prev =>
      prev.includes(groupId)
        ? prev.filter(id => id !== groupId)
        : [...prev, groupId]
    );
  };

  const handleSaveGroups = async () => {
    if (!orgId || !memberToEdit) return;

    setIsSavingGroups(true);
    try {
      await updateMemberGroups(Number(orgId), memberToEdit.userId, editGroupIds);
      await queryClient.invalidateQueries({ queryKey: ['orgMembers', orgId] });
      setMemberToEdit(null);
      toast({ title: 'Groups updated', description: 'Member groups have been updated.', variant: 'success' });
    } catch (err) {
      toast({
        title: 'Error',
        description: err instanceof ApiError ? err.message : 'Failed to update groups',
        variant: 'destructive',
      });
    } finally {
      setIsSavingGroups(false);
    }
  };

  const handleRemoveMember = async () => {
    if (!orgId || !memberToRemove) return;

    setIsRemoving(true);
    try {
      await removeMember(Number(orgId), memberToRemove.userId);
      await queryClient.invalidateQueries({ queryKey: ['orgMembers', orgId] });
      toast({ title: 'Member removed', description: `${memberToRemove.firstName} has been removed from the organization.`, variant: 'success' });
      setMemberToRemove(null);
    } catch (err) {
      toast({
        title: 'Error',
        description: err instanceof ApiError ? err.message : 'Failed to remove member',
        variant: 'destructive',
      });
    } finally {
      setIsRemoving(false);
    }
  };

  const handleInvite = async () => {
    if (!orgId || !inviteEmail) return;

    if (selectedGroupIds.length === 0) {
      toast({ title: 'Error', description: 'Please select at least one group', variant: 'destructive' });
      return;
    }

    // Check if email is already a member
    const existingMember = members.find(m => m.email.toLowerCase() === inviteEmail.toLowerCase());
    if (existingMember) {
      toast({
        title: 'Error',
        description: 'This user is already a member of the organization',
        variant: 'destructive'
      });
      return;
    }

    setIsInviting(true);
    try {
      const created = await createInvitation(Number(orgId), {
        email: inviteEmail,
        groupIds: selectedGroupIds,
      });
      setCreatedInvite(created);
      await refetchData(); // Refresh invitations list
    } catch (err) {
      toast({
        title: 'Error',
        description: err instanceof ApiError ? err.message : 'Failed to create invitation',
        variant: 'destructive',
      });
    } finally {
      setIsInviting(false);
    }
  };

  const handleCloseInviteDialog = () => {
    setIsInviteOpen(false);
    setInviteEmail('');
    setSelectedGroupIds([]);
    setCreatedInvite(null);
  };

  const handleRevokeInvitation = async () => {
    if (!orgId || !invitationToRevoke) return;

    setIsRevoking(true);
    try {
      await revokeInvitation(Number(orgId), invitationToRevoke.id);
      await queryClient.invalidateQueries({ queryKey: ['invitations', orgId] });
      toast({ title: 'Invitation revoked', description: 'The invitation has been revoked.', variant: 'success' });
      setInvitationToRevoke(null);
    } catch (err) {
      toast({
        title: 'Error',
        description: err instanceof ApiError ? err.message : 'Failed to revoke invitation',
        variant: 'destructive',
      });
    } finally {
      setIsRevoking(false);
    }
  };

  const handleResendInvitation = async (invitation: Invitation) => {
    if (!orgId) return;

    setResendingInvitationId(invitation.id);
    try {
      await resendInvitation(Number(orgId), invitation.id);
      toast({ title: 'Invitation resent', description: `Invitation email has been resent to ${invitation.email}.`, variant: 'success' });
    } catch (err) {
      toast({
        title: 'Error',
        description: err instanceof ApiError ? err.message : 'Failed to resend invitation',
        variant: 'destructive',
      });
    } finally {
      setResendingInvitationId(null);
    }
  };

  const handleGroupToggle = (groupId: number) => {
    setSelectedGroupIds(prev =>
      prev.includes(groupId)
        ? prev.filter(id => id !== groupId)
        : [...prev, groupId]
    );
  };

  if (isInitialLoading) {
    return (
      <div>
        <PageHeader title="Team" description="Manage team members" />
        <div className="space-y-4">
          <Skeleton className="h-10 w-48" />
          <Skeleton className="h-64 w-full" />
        </div>
      </div>
    );
  }

  if (error) {
    return (
      <div>
        <PageHeader title="Team" description="Manage team members" />
        <Alert variant="destructive">
          <AlertDescription>{error}</AlertDescription>
        </Alert>
      </div>
    );
  }

  const pendingInvitations = invitations.filter(i => !i.accepted);

  return (
    <div>
      <PageHeader
        title="Team"
        description="Manage team members"
        actions={canManageMembers ? (
          <Dialog open={isInviteOpen} onOpenChange={(open) => { if (open) { setIsInviteOpen(true); } else { handleCloseInviteDialog(); } }}>
            <DialogTrigger asChild>
              <Button className="bg-primary hover:bg-primary-dark">
                <UserPlus className="w-4 h-4" />
                Invite Member
              </Button>
            </DialogTrigger>
            <DialogContent className="max-w-lg">
              <DialogHeader>
                <DialogTitle>Invite Team Member</DialogTitle>
                <DialogDescription>
                  {emailEnabled
                    ? 'Send an invitation to join your organization.'
                    : 'Create an invitation link to join your organization.'}
                </DialogDescription>
              </DialogHeader>

              {!createdInvite ? (
                <form onSubmit={(e) => { e.preventDefault(); void handleInvite(); }}>
                  <div className="space-y-4 py-4">
                    <div className="space-y-2">
                      <Label htmlFor="email">Email address</Label>
                      <Input
                        id="email"
                        type="email"
                        placeholder="colleague@company.com"
                        value={inviteEmail}
                        onChange={(e) => { setInviteEmail(e.target.value); }}
                      />
                    </div>

                    <div className="space-y-2">
                      <Label>Select Groups</Label>
                      <p className="text-xs text-muted-foreground">
                        The invitee will be added to these groups and inherit their permissions.
                      </p>
                      {allGroups.length === 0 ? (
                        <p className="text-sm text-muted-foreground">No groups available. Create a group first.</p>
                      ) : (
                        <div className="max-h-48 overflow-y-auto border rounded-md p-3 space-y-2">
                          {allGroups.map((group) => (
                            <div key={group.id} className="flex items-center space-x-2">
                              <Checkbox
                                id={`group-${group.id}`}
                                checked={selectedGroupIds.includes(group.id)}
                                onCheckedChange={() => { handleGroupToggle(group.id); }}
                              />
                              <Label htmlFor={`group-${group.id}`} className="font-normal cursor-pointer">
                                {group.name}
                              </Label>
                            </div>
                          ))}
                        </div>
                      )}
                    </div>
                  </div>
                  <DialogFooter>
                    <Button type="button" variant="outline" onClick={handleCloseInviteDialog}>
                      Cancel
                    </Button>
                    <Button
                      type="submit"
                      className="bg-primary hover:bg-primary-dark"
                      disabled={isInviting || !inviteEmail || selectedGroupIds.length === 0}
                    >
                      {emailEnabled
                        ? (isInviting ? 'Sending...' : 'Send Invite')
                        : (isInviting ? 'Creating...' : 'Create Invite')}
                    </Button>
                  </DialogFooter>
                </form>
              ) : (
                <>
                  <div className="space-y-4 py-4">
                    <Alert variant={emailEnabled && !createdInvite.emailSent ? 'warning' : 'default'}>
                      <AlertDescription>
                        {createdInvite.emailSent
                          ? `Invitation emailed to ${inviteEmail}. You can also share the link yourself.`
                          : emailEnabled
                            ? `The invitation was created, but the email to ${inviteEmail} could not be sent. Send them this link instead.`
                            : `Invitation created. This server does not send emails, so send this link to ${inviteEmail} yourself.`}
                      </AlertDescription>
                    </Alert>
                    <CopyableLink url={createdInvite.inviteUrl} label="Invitation link" />
                    <p className="text-xs text-muted-foreground">{inviteLinkNote}</p>
                  </div>
                  <DialogFooter>
                    <Button className="bg-primary hover:bg-primary-dark" onClick={handleCloseInviteDialog}>
                      Done
                    </Button>
                  </DialogFooter>
                </>
              )}
            </DialogContent>
          </Dialog>
        ) : undefined}
      />

      {/* Mobile: Sub-tab Dropdown */}
      <div className="sm:hidden mb-4">
        <Select value={activeTab} onValueChange={(value) => handleTabChange(value as SubTab)}>
          <SelectTrigger className="w-full">
            <SelectValue>
              <div className="flex items-center gap-2">
                {activeTab === 'members' ? <Users className="w-4 h-4" /> : <Mail className="w-4 h-4" />}
                {activeTab === 'members' ? 'Members' : 'Invitations'}
                <Badge variant="secondary" className="ml-auto">
                  {activeTab === 'members' ? totalMembers : pendingInvitations.length}
                </Badge>
              </div>
            </SelectValue>
          </SelectTrigger>
          <SelectContent>
            <SelectItem value="members">
              <div className="flex items-center gap-2">
                <Users className="w-4 h-4" />
                Members
                <Badge variant="secondary" className="ml-2">{totalMembers}</Badge>
              </div>
            </SelectItem>
            <SelectItem value="invitations">
              <div className="flex items-center gap-2">
                <Mail className="w-4 h-4" />
                Invitations
                {pendingInvitations.length > 0 && (
                  <Badge variant="secondary" className="ml-2">{pendingInvitations.length}</Badge>
                )}
              </div>
            </SelectItem>
          </SelectContent>
        </Select>
      </div>

      {/* Desktop: Sub-tab Navigation */}
      <div className="hidden sm:block border-b border-border mb-6">
        <div className="flex gap-6">
          <button
            onClick={() => { handleTabChange('members'); }}
            className={cn(
              'pb-3 text-sm font-medium border-b-2 -mb-px transition-colors flex items-center gap-2 whitespace-nowrap',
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
            onClick={() => { handleTabChange('invitations'); }}
            className={cn(
              'pb-3 text-sm font-medium border-b-2 -mb-px transition-colors flex items-center gap-2 whitespace-nowrap',
              activeTab === 'invitations'
                ? 'text-foreground border-primary'
                : 'text-muted-foreground border-transparent hover:text-foreground'
            )}
          >
            <Mail className="w-4 h-4" />
            Invitations
            {pendingInvitations.length > 0 && (
              <Badge variant="secondary" className="ml-1">{pendingInvitations.length}</Badge>
            )}
          </button>
        </div>
      </div>

      {/* Members Tab */}
      {activeTab === 'members' && (
        <div>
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
<EmptyState title="No members yet" description="Invite team members to collaborate on your organization.">
{canManageMembers && (
                  <Button className="bg-primary hover:bg-primary-dark" onClick={() => { setIsInviteOpen(true); }}>
                    <UserPlus className="w-4 h-4" />
                    Invite Member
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
              {/* Mobile: Card View */}
              <div className="block md:hidden space-y-3">
                {members.map((member) => (
                  <Card key={member.userId}>
                    <CardContent className="p-4">
                      <div className="flex items-start justify-between">
                        <div className="min-w-0 flex-1">
                          <div className="font-medium">{member.firstName} {member.lastName}</div>
                          <div className="text-sm text-muted-foreground truncate">{member.email}</div>
                        </div>
                        {canManageMembers && (
                          <div className="flex gap-1 ml-2">
                            <Button
                              variant="ghost"
                              size="icon"
                              className="text-muted-foreground hover:text-foreground h-8 w-8"
                              onClick={() => { handleOpenEditGroups(member); }}
                            >
                              <Pencil className="w-4 h-4" />
                            </Button>
                            {member.userId !== user?.id && (
                              <Button
                                variant="ghost"
                                size="icon"
                                className="text-muted-foreground hover:text-destructive h-8 w-8"
                                onClick={() => { setMemberToRemove(member); }}
                              >
                                <Trash2 className="w-4 h-4" />
                              </Button>
                            )}
                          </div>
                        )}
                      </div>
                      <div className="flex flex-wrap gap-1 mt-2">
                        {member.groups.length === 0 ? (
                          <span className="text-sm text-muted-foreground">No groups</span>
                        ) : (
                          member.groups.map((group) => (
                            <Badge key={group.id} variant="secondary">
                              {group.name}
                            </Badge>
                          ))
                        )}
                      </div>
                    </CardContent>
                  </Card>
                ))}
              </div>

              {/* Desktop: Table View */}
              <Card className="hidden md:block">
                <Table>
                  <TableHeader>
                    <TableRow>
                      <TableHead>Name</TableHead>
                      <TableHead>Email</TableHead>
                      <TableHead>Groups</TableHead>
                      {canManageMembers && <TableHead className="w-24"></TableHead>}
                    </TableRow>
                  </TableHeader>
                  <TableBody>
                    {members.map((member) => (
                      <TableRow key={member.userId}>
                        <TableCell className="font-medium">
                          {member.firstName} {member.lastName}
                        </TableCell>
                        <TableCell className="text-muted-foreground">
                          {member.email}
                        </TableCell>
                        <TableCell>
                          <div className="flex flex-wrap gap-1">
                            {member.groups.length === 0 ? (
                              <span className="text-sm text-muted-foreground">No groups</span>
                            ) : (
                              member.groups.map((group) => (
                                <Badge key={group.id} variant="secondary">
                                  {group.name}
                                </Badge>
                              ))
                            )}
                          </div>
                        </TableCell>
                        {canManageMembers && (
                          <TableCell>
                            <div className="flex gap-1">
                              <Button
                                variant="ghost"
                                size="icon"
                                className="text-muted-foreground hover:text-foreground"
                                onClick={() => { handleOpenEditGroups(member); }}
                              >
                                <Pencil className="w-4 h-4" />
                              </Button>
                              {member.userId !== user?.id && (
                                <Button
                                  variant="ghost"
                                  size="icon"
                                  className="text-muted-foreground hover:text-destructive"
                                  onClick={() => { setMemberToRemove(member); }}
                                >
                                  <Trash2 className="w-4 h-4" />
                                </Button>
                              )}
                            </div>
                          </TableCell>
                        )}
                      </TableRow>
                    ))}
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

      {/* Invitations Tab */}
      {activeTab === 'invitations' && (
        <div>
          {invitations.length === 0 ? (
            <Card>
<EmptyState title="No pending invitations" description="Invite team members to collaborate on your organization.">
{canManageMembers && (
                  <Button className="bg-primary hover:bg-primary-dark" onClick={() => { setIsInviteOpen(true); }}>
                    <UserPlus className="w-4 h-4" />
                    Invite Member
                  </Button>
                )}
</EmptyState>
</Card>
          ) : (
            <>
              {/* Mobile: Card View */}
              <div className="block md:hidden space-y-3">
                {invitations.map((invitation) => {
                  const isExpired = new Date(invitation.expiresAt) < new Date();
                  const status = invitation.accepted ? 'accepted' : isExpired ? 'expired' : 'pending';

                  return (
                    <Card key={invitation.id}>
                      <CardContent className="p-4">
                        <div className="flex items-start justify-between">
                          <div className="min-w-0 flex-1">
                            <div className="font-medium truncate">{invitation.email}</div>
                            <div className="flex items-center gap-2 mt-1">
                              {status === 'pending' && (
                                <Badge variant="warning">
                                  <Clock className="w-3 h-3 mr-1" />
                                  Pending
                                </Badge>
                              )}
                              {status === 'accepted' && (
                                <Badge variant="success">
                                  <Check className="w-3 h-3 mr-1" />
                                  Accepted
                                </Badge>
                              )}
                              {status === 'expired' && (
                                <Badge variant="outline" className="text-destructive border-destructive">
                                  <XCircle className="w-3 h-3 mr-1" />
                                  Expired
                                </Badge>
                              )}
                              <span className="text-sm text-muted-foreground">
                                {formatExpiration(invitation.expiresAt)}
                              </span>
                            </div>
                          </div>
                          {canManageMembers && status !== 'accepted' && (
                            <div className="flex gap-1 ml-2">
                              {invitation.inviteUrl && (
                                <Button
                                  variant="ghost"
                                  size="icon"
                                  className="text-muted-foreground hover:text-foreground h-8 w-8"
                                  onClick={() => { setInvitationToShare(invitation); }}
                                  title="Show invitation link"
                                  aria-label="Show invitation link"
                                >
                                  <LinkIcon className="w-4 h-4" />
                                </Button>
                              )}
                              {emailEnabled && status === 'pending' && (
                                <Button
                                  variant="ghost"
                                  size="icon"
                                  className="text-muted-foreground hover:text-foreground h-8 w-8"
                                  onClick={() => handleResendInvitation(invitation)}
                                  disabled={resendingInvitationId === invitation.id}
                                  title="Resend invitation email"
                                >
                                  <RefreshCw className={cn("w-4 h-4", resendingInvitationId === invitation.id && "animate-spin")} />
                                </Button>
                              )}
                              <Button
                                variant="ghost"
                                size="icon"
                                className="text-muted-foreground hover:text-destructive h-8 w-8"
                                onClick={() => { setInvitationToRevoke(invitation); }}
                                title="Revoke invitation"
                              >
                                <Trash2 className="w-4 h-4" />
                              </Button>
                            </div>
                          )}
                        </div>
                        <div className="flex flex-wrap gap-1 mt-2">
                          {invitation.groupNames.map((name) => (
                            <Badge key={name} variant="secondary">
                              {name}
                            </Badge>
                          ))}
                        </div>
                      </CardContent>
                    </Card>
                  );
                })}
              </div>

              {/* Desktop: Table View */}
              <Card className="hidden md:block">
                <Table>
                  <TableHeader>
                    <TableRow>
                      <TableHead>Email</TableHead>
                      <TableHead>Groups</TableHead>
                      <TableHead>Status</TableHead>
                      <TableHead>Expires</TableHead>
                      {canManageMembers && <TableHead className="w-16"></TableHead>}
                    </TableRow>
                  </TableHeader>
                  <TableBody>
                    {invitations.map((invitation) => {
                      const isExpired = new Date(invitation.expiresAt) < new Date();
                      const status = invitation.accepted ? 'accepted' : isExpired ? 'expired' : 'pending';

                      return (
                        <TableRow key={invitation.id}>
                          <TableCell className="font-medium">
                            {invitation.email}
                          </TableCell>
                          <TableCell>
                            <div className="flex flex-wrap gap-1">
                              {invitation.groupNames.map((name) => (
                                <Badge key={name} variant="secondary">
                                  {name}
                                </Badge>
                              ))}
                            </div>
                          </TableCell>
                          <TableCell>
                            {status === 'pending' && (
                              <Badge variant="warning">
                                <Clock className="w-3 h-3 mr-1" />
                                Pending
                              </Badge>
                            )}
                            {status === 'accepted' && (
                              <Badge variant="success">
                                <Check className="w-3 h-3 mr-1" />
                                Accepted
                              </Badge>
                            )}
                            {status === 'expired' && (
                              <Badge variant="outline" className="text-destructive border-destructive">
                                <XCircle className="w-3 h-3 mr-1" />
                                Expired
                              </Badge>
                            )}
                          </TableCell>
                          <TableCell className="text-muted-foreground">
                            {formatExpiration(invitation.expiresAt)}
                          </TableCell>
                          {canManageMembers && (
                            <TableCell>
                              {status !== 'accepted' && (
                                <div className="flex gap-1">
                                  {invitation.inviteUrl && (
                                    <Button
                                      variant="ghost"
                                      size="icon"
                                      className="text-muted-foreground hover:text-foreground"
                                      onClick={() => { setInvitationToShare(invitation); }}
                                      title="Show invitation link"
                                      aria-label="Show invitation link"
                                    >
                                      <LinkIcon className="w-4 h-4" />
                                    </Button>
                                  )}
                                  {emailEnabled && status === 'pending' && (
                                    <Button
                                      variant="ghost"
                                      size="icon"
                                      className="text-muted-foreground hover:text-foreground"
                                      onClick={() => handleResendInvitation(invitation)}
                                      disabled={resendingInvitationId === invitation.id}
                                      title="Resend invitation email"
                                    >
                                      <RefreshCw className={cn("w-4 h-4", resendingInvitationId === invitation.id && "animate-spin")} />
                                    </Button>
                                  )}
                                  <Button
                                    variant="ghost"
                                    size="icon"
                                    className="text-muted-foreground hover:text-destructive"
                                    onClick={() => { setInvitationToRevoke(invitation); }}
                                    title="Revoke invitation"
                                  >
                                    <Trash2 className="w-4 h-4" />
                                  </Button>
                                </div>
                              )}
                            </TableCell>
                          )}
                        </TableRow>
                      );
                    })}
                  </TableBody>
                </Table>
              </Card>
            </>
          )}
        </div>
      )}

      {/* Edit Member Groups Dialog */}
      <Dialog open={!!memberToEdit} onOpenChange={(open) => !open && setMemberToEdit(null)}>
        <DialogContent>
          <DialogHeader>
            <DialogTitle>Edit Groups</DialogTitle>
            <DialogDescription>
              Manage group memberships for {memberToEdit?.firstName} {memberToEdit?.lastName}
            </DialogDescription>
          </DialogHeader>
          <div className="py-4">
            {allGroups.length === 0 ? (
              <p className="text-sm text-muted-foreground">No groups available. Create a group first.</p>
            ) : (
              <div className="space-y-3">
                {allGroups.map((group) => (
                  <div key={group.id} className="flex items-center space-x-3">
                    <Checkbox
                      id={`edit-group-${group.id}`}
                      checked={editGroupIds.includes(group.id)}
                      onCheckedChange={() => { handleEditGroupToggle(group.id); }}
                    />
                    <div className="flex-1">
                      <Label htmlFor={`edit-group-${group.id}`} className="font-medium cursor-pointer">
                        {group.name}
                      </Label>
                      {group.description && (
                        <p className="text-xs text-muted-foreground">{group.description}</p>
                      )}
                    </div>
                  </div>
                ))}
              </div>
            )}
          </div>
          <DialogFooter>
            <Button variant="outline" onClick={() => { setMemberToEdit(null); }}>
              Cancel
            </Button>
            <Button className="bg-primary hover:bg-primary-dark" onClick={handleSaveGroups} disabled={isSavingGroups}>
              {isSavingGroups ? 'Saving...' : 'Save'}
            </Button>
          </DialogFooter>
        </DialogContent>
      </Dialog>

      {/* Remove Member Confirmation Dialog */}
      <Dialog open={!!memberToRemove} onOpenChange={(open) => !open && setMemberToRemove(null)}>
        <DialogContent>
          <DialogHeader>
            <DialogTitle>Remove Member</DialogTitle>
            <DialogDescription>
              Are you sure you want to remove {memberToRemove?.firstName} {memberToRemove?.lastName} from this organization? They will lose access to all projects and resources.
            </DialogDescription>
          </DialogHeader>
          <DialogFooter>
            <Button variant="outline" onClick={() => { setMemberToRemove(null); }}>
              Cancel
            </Button>
            <Button variant="destructive" onClick={handleRemoveMember} disabled={isRemoving}>
              {isRemoving ? 'Removing...' : 'Remove'}
            </Button>
          </DialogFooter>
        </DialogContent>
      </Dialog>

      {/* Share Invitation Link Dialog */}
      <Dialog open={!!invitationToShare} onOpenChange={(open) => !open && setInvitationToShare(null)}>
        <DialogContent className="max-w-lg">
          <DialogHeader>
            <DialogTitle>Invitation link</DialogTitle>
            <DialogDescription>Send this link to {invitationToShare?.email}.</DialogDescription>
          </DialogHeader>
          <CopyableLink url={invitationToShare?.inviteUrl ?? ''} label="Invitation link" />
          <p className="text-xs text-muted-foreground">{inviteLinkNote}</p>
        </DialogContent>
      </Dialog>

      {/* Revoke Invitation Confirmation Dialog */}
      <Dialog open={!!invitationToRevoke} onOpenChange={(open) => !open && setInvitationToRevoke(null)}>
        <DialogContent>
          <DialogHeader>
            <DialogTitle>Revoke Invitation</DialogTitle>
            <DialogDescription>
              Are you sure you want to revoke the invitation for {invitationToRevoke?.email}? The invitation link will no longer work.
            </DialogDescription>
          </DialogHeader>
          <DialogFooter>
            <Button variant="outline" onClick={() => { setInvitationToRevoke(null); }}>
              Cancel
            </Button>
            <Button variant="destructive" onClick={handleRevokeInvitation} disabled={isRevoking}>
              {isRevoking ? 'Revoking...' : 'Revoke'}
            </Button>
          </DialogFooter>
        </DialogContent>
      </Dialog>
    </div>
  );
}
