'use client';

import { useRef, useState, type ComponentPropsWithoutRef } from 'react';
import { Check, Copy } from 'lucide-react';

/** Code block with a copy button. */
export function CodePre(props: ComponentPropsWithoutRef<'pre'>) {
  const preRef = useRef<HTMLPreElement>(null);
  const [copied, setCopied] = useState(false);

  const handleCopy = async () => {
    try {
      await navigator.clipboard.writeText(preRef.current?.textContent ?? '');
    } catch {
      // The browser can refuse clipboard access, for example over plain HTTP
      return;
    }
    setCopied(true);
    setTimeout(() => setCopied(false), 2000);
  };

  const label = copied ? 'Copied!' : 'Copy code';

  return (
    <div className="code-block-wrapper">
      <button
        type="button"
        onClick={() => { void handleCopy(); }}
        className="code-copy-button"
        title={label}
        aria-label={label}
      >
        {copied ? <Check className="w-3.5 h-3.5 text-fd-primary" /> : <Copy className="w-3.5 h-3.5" />}
      </button>
      <pre ref={preRef} {...props} />
    </div>
  );
}
