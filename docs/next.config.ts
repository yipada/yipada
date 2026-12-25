import { createMDX } from 'fumadocs-mdx/next';
import type { NextConfig } from 'next';

const withMDX = createMDX();

const config: NextConfig = {
  reactStrictMode: true,
  // Fully static site.
  // Redirects live in public/_redirects since export mode doesn't support redirects().
  output: 'export',
};

export default withMDX(config);
