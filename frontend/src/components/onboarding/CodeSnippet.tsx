import { useState, useEffect } from 'react';
import { cn } from '@/lib/utils';
import { Check, Copy } from 'lucide-react';
import { Button } from '@/components/ui/button';
import { createHighlighterCore, type HighlighterCore } from 'shiki/core';
import { createJavaScriptRegexEngine } from 'shiki/engine/javascript';
import shikiThemeGithubDark from '@shikijs/themes/github-dark';
import shikiThemeGithubLight from '@shikijs/themes/github-light';
import type { LanguageRegistration } from '@shikijs/types';

type SupportedLanguage = 'javascript' | 'typescript' | 'python' | 'go' | 'java' | 'bash' | 'xml';
interface ShikiLanguageModule {
  default: LanguageRegistration[];
}

const languageLoaders: Record<SupportedLanguage, () => Promise<ShikiLanguageModule>> = {
  javascript: () => import('@shikijs/langs/javascript'),
  typescript: () => import('@shikijs/langs/typescript'),
  python: () => import('@shikijs/langs/python'),
  go: () => import('@shikijs/langs/go'),
  java: () => import('@shikijs/langs/java'),
  bash: () => import('@shikijs/langs/bash'),
  xml: () => import('@shikijs/langs/xml'),
};

// Singleton highlighter — created once, reused across all CodeSnippet instances
let highlighterPromise: Promise<HighlighterCore> | null = null;
const loadedLanguages = new Set<SupportedLanguage>();

function normalizeLanguage(language?: string): SupportedLanguage | null {
  switch (language?.toLowerCase()) {
    case 'js':
    case 'javascript':
      return 'javascript';
    case 'ts':
    case 'typescript':
      return 'typescript';
    case 'py':
    case 'python':
      return 'python';
    case 'go':
      return 'go';
    case 'java':
      return 'java';
    case 'bash':
    case 'sh':
      return 'bash';
    case 'xml':
      return 'xml';
    default:
      return null;
  }
}

async function ensureLanguageLoaded(highlighter: HighlighterCore, language: SupportedLanguage): Promise<void> {
  if (loadedLanguages.has(language)) return;
  const mod = await languageLoaders[language]();
  await highlighter.loadLanguage(...mod.default);
  loadedLanguages.add(language);
}

function getHighlighter() {
  highlighterPromise ??= createHighlighterCore({
    themes: [shikiThemeGithubDark, shikiThemeGithubLight],
    langs: [],
    engine: createJavaScriptRegexEngine(),
  });
  return highlighterPromise;
}

interface CodeSnippetProps {
  code: string;
  language?: string;
  title?: string;
  className?: string;
}

export function CodeSnippet({ code, language, title, className }: CodeSnippetProps) {
  const [copied, setCopied] = useState(false);
  const [highlightedHtml, setHighlightedHtml] = useState<string | null>(null);
  const normalizedLanguage = normalizeLanguage(language);

  useEffect(() => {
    let cancelled = false;

    if (!normalizedLanguage) {
      return () => { cancelled = true; };
    }

    getHighlighter()
      .then(async (highlighter) => {
        await ensureLanguageLoaded(highlighter, normalizedLanguage);
        if (cancelled) return;
        const html = highlighter.codeToHtml(code, {
          lang: normalizedLanguage,
          themes: {
            light: 'github-light',
            dark: 'github-dark',
          },
          defaultColor: false,
        });
        setHighlightedHtml(html);
      })
      .catch(() => {
        // Highlighting failed — plain text fallback remains
      });
    return () => { cancelled = true; };
  }, [code, normalizedLanguage]);

  const handleCopy = async () => {
    try {
      await navigator.clipboard.writeText(code);
      setCopied(true);
      setTimeout(() => setCopied(false), 2000);
    } catch {
      // Clipboard API not available
    }
  };

  return (
    <div className={cn('rounded-lg border border-border bg-surface overflow-hidden', className)}>
      {title && (
        <div className="flex items-center justify-between px-4 py-2 border-b border-border bg-surface-elevated">
          <span className="text-sm font-medium text-muted-foreground">{title}</span>
          {language && (
            <span className="text-xs text-muted-foreground uppercase">{language}</span>
          )}
        </div>
      )}
      <div className="relative group">
        {normalizedLanguage && highlightedHtml ? (
          <div
            className="code-snippet-highlighted overflow-x-auto text-sm leading-relaxed [&_pre]:p-4 [&_pre]:m-0 [&_pre]:bg-transparent! [&_code]:font-mono"
            // eslint-disable-next-line react-dom/no-dangerously-set-innerhtml -- HTML is generated locally by Shiki from in-app strings.
            dangerouslySetInnerHTML={{ __html: highlightedHtml }}
          />
        ) : (
          <pre className="p-4 overflow-x-auto text-sm leading-relaxed">
            <code className="text-foreground font-mono">{code}</code>
          </pre>
        )}
        <Button
          variant="ghost"
          size="icon"
          className={cn(
            'absolute top-2 right-2 h-8 w-8 opacity-0 group-hover:opacity-100 transition-opacity',
            copied && 'opacity-100'
          )}
          onClick={() => { void handleCopy(); }}
        >
          {copied ? (
            <Check className="h-4 w-4 text-primary" />
          ) : (
            <Copy className="h-4 w-4" />
          )}
        </Button>
      </div>
    </div>
  );
}
