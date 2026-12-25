import type { MDXComponents } from 'mdx/types';
import defaultComponents from 'fumadocs-ui/mdx';
import { CodeBlock } from '@/components/code-block/CodeBlock';
import { LanguageTabs } from '@/components/code-block/LanguageTabs';
import { CodePre } from '@/components/code-block/CodePre';

export function useMDXComponents(components: MDXComponents): MDXComponents {
  return {
    ...defaultComponents,
    ...components,
    pre: CodePre,
    CodeBlock,
    LanguageTabs,
  };
}
