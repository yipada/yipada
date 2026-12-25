import { defineDocs, defineConfig } from 'fumadocs-mdx/config';

export const { docs, meta } = defineDocs({
  dir: 'content/docs',
});

export default defineConfig({
  mdxOptions: {
    rehypeCodeOptions: {
      // The "default" variants keep comments and keywords readable on our surfaces
      themes: { light: 'github-light-default', dark: 'github-dark-default' },
    },
  },
});
