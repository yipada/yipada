import { lazy, Suspense, useCallback, useRef, useMemo, useEffect } from 'react';
import { flushSync } from 'react-dom';
import type { OnMount } from '@monaco-editor/react';
import type * as Monaco from 'monaco-editor';
import { cn } from '@/lib/utils';
import { useTheme } from '@/lib/theme-context';

const Editor = lazy(() => import('./monaco-editor'));

interface JsonEditorProps {
  value: string;
  onChange: (value: string) => void;
  onValidationChange?: (isValid: boolean) => void;
  disabled?: boolean;
  className?: string;
  minHeight?: string;
}

function handleBeforeMount(monaco: typeof Monaco) {
  monaco.editor.defineTheme('yipada-light', {
    base: 'vs',
    inherit: true,
    rules: [
      { token: 'string.key.json', foreground: '3e6fa8' },
      { token: 'string.value.json', foreground: '0b1220' },
      { token: 'number', foreground: '8a5a12' },
      { token: 'keyword', foreground: '75578f' },
    ],
    colors: {
      'editor.background': '#ffffff',
      'editor.foreground': '#0b1220',
      'editor.lineHighlightBackground': '#f5f6f2',
      'editorLineNumber.foreground': '#7a8290',
      'editorLineNumber.activeForeground': '#5b6472',
      'editor.selectionBackground': '#3e6fa833',
      'editorCursor.foreground': '#3e6fa8',
    },
  });

  monaco.editor.defineTheme('yipada-dark', {
    base: 'vs-dark',
    inherit: true,
    rules: [
      { token: 'string.key.json', foreground: '8fb0de' },
      { token: 'string.value.json', foreground: 'e2e8f0' },
      { token: 'number', foreground: 'd0a358' },
      { token: 'keyword', foreground: 'b59fd0' },
    ],
    colors: {
      'editor.background': '#0b1220',
      'editor.foreground': '#e2e8f0',
      'editor.lineHighlightBackground': '#111a2b',
      'editorLineNumber.foreground': '#6f7a8c',
      'editorLineNumber.activeForeground': '#a3acba',
      'editor.selectionBackground': '#8fb0de33',
      'editorCursor.foreground': '#8fb0de',
    },
  });
}

function isValidJson(value: string): boolean {
  if (!value.trim()) return false;
  try {
    JSON.parse(value);
    return true;
  } catch {
    return false;
  }
}

export function JsonEditor({
  value,
  onChange,
  onValidationChange,
  disabled = false,
  className,
  minHeight = '120px'
}: JsonEditorProps) {
  const { theme } = useTheme();
  const editorRef = useRef<Monaco.editor.IStandaloneCodeEditor | null>(null);
  const monacoTheme = theme === 'dark' ? 'yipada-dark' : 'yipada-light';
  const prevValidRef = useRef<boolean | null>(null);

  const isValid = useMemo(() => isValidJson(value), [value]);

  // Notify parent of validation changes
  useEffect(() => {
    if (prevValidRef.current !== isValid) {
      prevValidRef.current = isValid;
      onValidationChange?.(isValid);
    }
  }, [isValid, onValidationChange]);

  const handleMount: OnMount = useCallback((editor) => {
    editorRef.current = editor;

    // Format on blur
    editor.onDidBlurEditorWidget(() => {
      const currentValue = editor.getValue();
      if (isValidJson(currentValue)) {
        const action = editor.getAction('editor.action.formatDocument');
        if (action) {
          void action.run();
        }
      }
    });
  }, []);

  const handleChange = useCallback((newValue: string | undefined) => {
    // The editor writes `value` back whenever it differs from its text. Without flushSync, React can still have
    // the previous value when the next character is typed, and that character is lost.
    // eslint-disable-next-line react-dom/no-flush-sync
    flushSync(() => { onChange(newValue ?? ''); });
  }, [onChange]);

  return (
    <div
      className={cn(
        'rounded-md border overflow-hidden',
        isValid ? 'border-border' : 'border-destructive',
        disabled && 'opacity-50',
        className
      )}
      style={{ minHeight }}
    >
      <Suspense fallback={null}>
        <Editor
          height={minHeight}
          defaultLanguage="json"
          value={value}
          onChange={handleChange}
          beforeMount={handleBeforeMount}
          onMount={handleMount}
          theme={monacoTheme}
          options={{
            readOnly: disabled,
            minimap: { enabled: false },
            lineNumbers: 'on',
            scrollBeyondLastLine: false,
            wordWrap: 'on',
            formatOnPaste: true,
            // Typing over a selected value replaces it, instead of wrapping it in the typed bracket or quote
            autoSurround: 'never',
            fontSize: 14,
            fontFamily: "'JetBrains Mono', ui-monospace, SFMono-Regular, Menlo, Monaco, Consolas, monospace",
            tabSize: 2,
            automaticLayout: true,
            folding: true,
            glyphMargin: false,
            renderLineHighlight: 'none',
            scrollbar: {
              vertical: 'auto',
              horizontal: 'auto',
              verticalScrollbarSize: 8,
              horizontalScrollbarSize: 8,
            },
            overviewRulerLanes: 0,
            hideCursorInOverviewRuler: true,
            overviewRulerBorder: false,
            padding: { top: 8, bottom: 8 },
            quickSuggestions: false,
            suggestOnTriggerCharacters: false,
            parameterHints: { enabled: false },
          }}
        />
      </Suspense>
    </div>
  );
}
