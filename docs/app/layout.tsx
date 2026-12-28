import './global.css';
import { RootProvider } from 'fumadocs-ui/provider/next';
import type { ReactNode } from 'react';
import type { Metadata } from 'next';
import { LanguageProvider } from '@/components/code-block';
import { StaticSearchDialog } from '@/components/search-dialog';

export const metadata: Metadata = {
  title: {
    template: '%s | Yipada Docs',
    default: 'Yipada Documentation',
  },
  description: 'Guides, SDK references and API docs for Yipada feature flags.',
  metadataBase: new URL('https://docs.yipada.dev'),
  openGraph: {
    images: [
      {
        url: '/og-image.png',
        width: 1200,
        height: 630,
      },
    ],
  },
  twitter: {
    card: 'summary_large_image',
    images: ['/og-image.png'],
  },
};

export default function RootLayout({ children }: { children: ReactNode }) {
  return (
    <html lang="en" suppressHydrationWarning>
      <body className="flex flex-col min-h-screen">
        <RootProvider
          search={{ SearchDialog: StaticSearchDialog }}
          theme={{
            defaultTheme: 'dark',
            attribute: 'class',
            enableSystem: true,
            storageKey: 'yipada-theme',
          }}
        >
          <LanguageProvider>
            {children}
          </LanguageProvider>
        </RootProvider>
      </body>
    </html>
  );
}
