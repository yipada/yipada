'use client';

import { type ReactNode } from 'react';

interface CodeBlockProps {
  children: ReactNode;
  title?: string;
  language?: string;
}

export function CodeBlock({ children, title, language }: CodeBlockProps) {
  return (
    <div className="my-4 overflow-hidden rounded-lg border border-fd-border">
      {title && (
        <div className="flex items-center justify-between border-b border-fd-border bg-fd-muted px-4 py-2">
          <span className="text-sm font-medium text-fd-muted-foreground">{title}</span>
          {language && (
            <span className="text-xs text-fd-muted-foreground uppercase">{language}</span>
          )}
        </div>
      )}
      <div className="bg-fd-card">{children}</div>
    </div>
  );
}
