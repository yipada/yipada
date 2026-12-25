import { useEffect, useState } from 'react';
import { useNavigate } from 'react-router-dom';
import { Skeleton } from '@/components/ui/skeleton';
import { Button } from '@/components/ui/button';
import { Card, CardContent, CardDescription, CardHeader, CardTitle } from '@/components/ui/card';
import { Plus } from 'lucide-react';
import { Dialog, DialogContent, DialogDescription, DialogFooter, DialogHeader, DialogTitle } from '@/components/ui/dialog';
import { Input } from '@/components/ui/input';
import { Label } from '@/components/ui/label';
import { Alert, AlertDescription } from '@/components/ui/alert';
import { getOrganizations, createOrganization } from '@/api/organizations';
import { isOnboardingDismissed } from '@/lib/onboarding-context';
import { ApiError } from '@/api/client';

export function HomeRedirect() {
  const navigate = useNavigate();
  const [showEmpty, setShowEmpty] = useState(false);
  const [isCreateOpen, setIsCreateOpen] = useState(false);
  const [createName, setCreateName] = useState('');
  const [createError, setCreateError] = useState('');
  const [isCreating, setIsCreating] = useState(false);

  useEffect(() => {
    let cancelled = false;

    async function checkOrgs() {
      try {
        const orgs = await getOrganizations();
        if (cancelled) return;

        if (orgs.length > 0) {
          void navigate(`/orgs/${orgs[0].id}`, { replace: true });
        } else if (!isOnboardingDismissed()) {
          void navigate('/onboarding', { replace: true });
        } else {
          setShowEmpty(true);
        }
      } catch {
        if (!cancelled && !isOnboardingDismissed()) {
          void navigate('/onboarding', { replace: true });
        } else if (!cancelled) {
          setShowEmpty(true);
        }
      }
    }

    void checkOrgs();
    return () => { cancelled = true; };
  }, [navigate]);

  const handleCreate = async (e: React.SubmitEvent<HTMLFormElement>) => {
    e.preventDefault();
    setCreateError('');
    setIsCreating(true);
    try {
      const orgId = await createOrganization({ name: createName });
      void navigate(`/orgs/${orgId}`, { replace: true });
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

  if (!showEmpty) {
    return (
      <div className="min-h-screen bg-background flex items-center justify-center">
        <div className="space-y-4 w-64">
          <Skeleton className="h-8 w-full" />
          <Skeleton className="h-4 w-3/4" />
          <Skeleton className="h-4 w-1/2" />
        </div>
      </div>
    );
  }

  return (
    <>
      <div className="flex items-center justify-center min-h-[80vh] px-4">
        <Card className="w-full max-w-md text-center">
          <CardHeader>
            <CardTitle className="text-xl">Create your first organization</CardTitle>
            <CardDescription>
              Organizations let you group projects and manage team access.
            </CardDescription>
          </CardHeader>
          <CardContent>
            <Button
              className="bg-primary hover:bg-primary-dark"
              onClick={() => { setIsCreateOpen(true); }}
            >
              <Plus className="w-4 h-4" />
              Create Organization
            </Button>
          </CardContent>
        </Card>
      </div>

      <Dialog open={isCreateOpen} onOpenChange={setIsCreateOpen}>
        <DialogContent>
          <form onSubmit={handleCreate}>
            <DialogHeader>
              <DialogTitle>Create Organization</DialogTitle>
              <DialogDescription>Choose a name for your organization.</DialogDescription>
            </DialogHeader>
            <div className="py-4 space-y-4">
              {createError && (
                <Alert variant="destructive">
                  <AlertDescription>{createError}</AlertDescription>
                </Alert>
              )}
              <div className="space-y-2">
                <Label htmlFor="org-name">Name</Label>
                <Input
                  id="org-name"
                  value={createName}
                  onChange={(e) => { setCreateName(e.target.value); }}
                  placeholder="My Organization"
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
    </>
  );
}
