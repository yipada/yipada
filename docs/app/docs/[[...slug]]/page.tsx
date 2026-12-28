import { source } from '@/lib/source';
import {
  DocsPage,
  DocsBody,
  DocsDescription,
  DocsTitle,
} from 'fumadocs-ui/layouts/docs/page';
import { notFound } from 'next/navigation';
import { useMDXComponents } from '@/mdx-components';
import { createOpenAPI } from 'fumadocs-openapi/server';
import { type OpenAPIPageProps_Preloaded } from 'fumadocs-openapi/ui';
import { OpenAPIPage } from '@/components/openapi-page';
import type { Metadata } from 'next';
import { join } from 'node:path';
import Markdown from 'react-markdown';
import remarkGfm from 'remark-gfm';

// The ID must match the one in openapi/generate.mjs: the generated MDX refers to it.
// It is published with the pages, so it must not contain the local file path.
const openapi = createOpenAPI({
  input: { 'flag-api': join(process.cwd(), '..', 'api-spec', 'flag-api.yml') },
});

export default async function Page(props: {
  params: Promise<{ slug?: string[] }>;
}) {
  const params = await props.params;
  const page = source.getPage(params.slug);
  if (!page) notFound();

  const { body: MDX, toc } = await page.data.load();
  const isApiPage = '_openapi' in page.data;

  // Get our custom MDX components.
  // For API pages, the generated MDX renders <OpenAPIPage document=.. operations=.. />;
  // we inject the preloaded schema for the current page (fumadocs-openapi v11).
  // eslint-disable-next-line react-hooks/rules-of-hooks, react-x/rules-of-hooks -- useMDXComponents is not a React hook, it's a Next.js MDX convention
  const mdxComponents = useMDXComponents({
    // Must close over `page` to preload that page's schema, so it can't be hoisted to module scope.
    // eslint-disable-next-line react-x/no-nested-component-definitions, react-x/component-hook-factories -- intentional per-page OpenAPI binding
    OpenAPIPage: async (componentProps: Omit<OpenAPIPageProps_Preloaded, 'preloaded'>) => (
      <OpenAPIPage {...(await openapi.preloadOpenAPIPage(page))} {...componentProps} />
    ),
  });

  return (
    <DocsPage toc={toc} full={page.data.full}>
      <DocsTitle>{page.data.title}</DocsTitle>
      {isApiPage ? (
        // API descriptions are full markdown (headings, lists), which are block
        // elements and cannot live inside DocsDescription's <p>. Use a <div>.
        <div className="api-description mb-8 text-fd-muted-foreground prose prose-sm dark:prose-invert max-w-none">
          <Markdown remarkPlugins={[remarkGfm]}>{page.data.description}</Markdown>
        </div>
      ) : (
        <DocsDescription>{page.data.description}</DocsDescription>
      )}
      <DocsBody>
        <MDX components={mdxComponents} />
      </DocsBody>
    </DocsPage>
  );
}

export async function generateStaticParams() {
  return source.generateParams();
}

export async function generateMetadata(props: {
  params: Promise<{ slug?: string[] }>;
}): Promise<Metadata> {
  const params = await props.params;
  const page = source.getPage(params.slug);
  if (!page) notFound();

  return {
    title: page.data.title,
    description: page.data.description,
  };
}
