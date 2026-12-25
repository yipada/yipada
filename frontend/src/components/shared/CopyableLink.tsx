import { useRef, useState } from 'react';
import { Check, Copy } from 'lucide-react';
import { Button } from '@/components/ui/button';
import { Input } from '@/components/ui/input';

interface CopyableLinkProps {
  url: string;
  label: string;
}

/** A link to pass on by hand. The field can always be selected, also where the browser blocks clipboard access. */
export function CopyableLink({ url, label }: CopyableLinkProps) {
  const inputRef = useRef<HTMLInputElement>(null);
  const [copied, setCopied] = useState(false);

  const handleCopy = async () => {
    inputRef.current?.select();
    try {
      await navigator.clipboard.writeText(url);
      setCopied(true);
    } catch {
      // navigator.clipboard only exists on https and localhost, and self-hosted servers may run on plain http
      // eslint-disable-next-line @typescript-eslint/no-deprecated
      setCopied(document.execCommand('copy'));
    }
  };

  return (
    <div className="flex gap-2">
      <Input
        ref={inputRef}
        readOnly
        value={url}
        aria-label={label}
        onFocus={(e) => { e.target.select(); }}
      />
      <Button type="button" variant="outline" className="shrink-0" onClick={() => { void handleCopy(); }}>
        {copied ? <Check className="w-4 h-4" /> : <Copy className="w-4 h-4" />}
        {copied ? 'Copied' : 'Copy'}
      </Button>
    </div>
  );
}
