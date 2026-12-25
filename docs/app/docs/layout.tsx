import { DocsLayout } from 'fumadocs-ui/layouts/docs';
import { SidebarCollapseTrigger } from 'fumadocs-ui/components/sidebar/base';
import { PanelLeftClose } from 'lucide-react';
import type { ReactNode } from 'react';
import { baseOptions } from '@/app/layout.config';
import { source } from '@/lib/source';
import { DocsHeader } from '@/components/header';
import { ThemeToggle } from '@/components/ui/ThemeToggle';

export default function Layout({ children }: { children: ReactNode }) {
  return (
    <>
      <DocsHeader />
      <DocsLayout
        tree={source.pageTree}
        {...baseOptions}
        nav={{ enabled: true, title: '' }}
        themeSwitch={{ enabled: false }}
        sidebar={{
          banner: undefined,
          tabs: false,
          footer: (
            // fumadocs-ui 16.10 renders sidebar.footer inside a children array, so it needs a key
            <div key="docs-sidebar-footer" className="flex items-center justify-between">
              <ThemeToggle />
              <SidebarCollapseTrigger className="text-fd-muted-foreground hover:text-fd-foreground transition-colors p-2 max-md:hidden">
                <PanelLeftClose className="size-4" />
              </SidebarCollapseTrigger>
            </div>
          ),
        }}
      >
        {children}
      </DocsLayout>
    </>
  );
}
