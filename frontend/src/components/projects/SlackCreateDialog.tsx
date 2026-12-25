import { useState } from 'react';
import { getSlackInstallUrl } from '@/api/slack';
import { ApiError } from '@/api/client';
import { Button } from '@/components/ui/button';
import { useToast } from '@/hooks/use-toast';
import { Plus } from 'lucide-react';

interface AddToSlackButtonProps {
  orgId: number;
  projectId: number;
  canManage: boolean;
}

export function AddToSlackButton({
  orgId,
  projectId,
  canManage,
}: AddToSlackButtonProps) {
  const { toast } = useToast();
  const [loading, setLoading] = useState(false);

  const handleClick = async () => {
    if (!canManage) {
      toast({ title: 'You need project management permission.', variant: 'destructive' });
      return;
    }
    setLoading(true);
    try {
      const { url } = await getSlackInstallUrl(orgId, projectId);
      window.location.href = url;
    } catch (err) {
      const message = err instanceof ApiError ? err.message : 'Failed to start Slack installation';
      toast({ title: message, variant: 'destructive' });
      setLoading(false);
    }
  };

  return (
    <Button size="sm" className="w-fit" onClick={handleClick} disabled={loading || !canManage}>
      <Plus className="w-4 h-4" />
      {loading ? 'Connecting...' : 'Add to Slack'}
    </Button>
  );
}
