import { DocsLogo } from './DocsLogo';

export function DocsHeader() {
  return (
    <header className="sticky top-0 z-50 w-full border-b border-fd-border bg-fd-card">
      <div className="flex h-16 items-center px-4 md:px-6">
        <DocsLogo />
      </div>
    </header>
  );
}
