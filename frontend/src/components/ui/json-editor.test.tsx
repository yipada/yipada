import { useState } from 'react';
import { render, screen } from '@testing-library/react';
import { expect, test, vi } from 'vitest';
import { ThemeProvider } from '@/lib/theme-context';
import { JsonEditor } from './json-editor';

const editor = vi.hoisted(() => ({ type: vi.fn<(value: string) => void>() }));

vi.mock('./monaco-editor', () => ({
  default: ({ value, onChange }: { value: string; onChange: (value: string) => void }) => {
    editor.type.mockImplementation(onChange);
    return <pre data-testid="editor">{value}</pre>;
  },
}));

function Page() {
  const [value, setValue] = useState('{}');
  return <JsonEditor value={value} onChange={setValue} />;
}

test('hands a typed value back before the next character can be typed', async () => {
  render(<ThemeProvider><Page /></ThemeProvider>);
  const text = await screen.findByTestId('editor');

  // Not wrapped in act, which would hide a late update
  editor.type('{"a"');

  expect(text.textContent).toBe('{"a"');
});
