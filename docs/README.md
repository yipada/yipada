# Yipada Documentation

This directory contains the Yipada documentation site built with [Fumadocs](https://fumadocs.vercel.app/).

## Development

```bash
# Install dependencies
npm install

# Start development server
npm run dev
```

The site will be available at `http://localhost:3000`.

## Building

```bash
# Build for production (includes API reference generation)
npm run build

# Start production server
npm start
```

## Project Structure

```
docs/
├── app/                    # Next.js App Router pages
│   ├── docs/              # Documentation pages
│   ├── api-reference/     # API reference pages
│   └── layout.tsx         # Root layout with providers
├── components/            # React components
│   └── code-block/        # Code blocks, language switcher
├── content/docs/          # MDX documentation content
│   ├── index.mdx          # Introduction
│   ├── quickstart/        # Getting started guide
│   ├── concepts/          # Core concepts
│   ├── sdks/              # SDK documentation
│   ├── api-reference/     # API reference
│   └── guides/            # How-to guides
├── lib/                   # Utilities
├── openapi/               # OpenAPI generation scripts
└── public/                # Static assets
```

## Writing Documentation

Documentation is written in MDX (Markdown with JSX). Place files in `content/docs/`.

### Frontmatter

```mdx
---
title: Page Title
description: Brief description for SEO and previews
---

# Page Title

Content here...
```

### Navigation

Edit `content/docs/meta.json` to configure the sidebar navigation order.

### Components

Fumadocs provides several built-in components:

```mdx
import { Callout } from 'fumadocs-ui/components/callout';
import { Tab, Tabs } from 'fumadocs-ui/components/tabs';
import { Cards, Card } from 'fumadocs-ui/components/card';
import { Steps, Step } from 'fumadocs-ui/components/steps';

<Callout type="info">
  An informational note.
</Callout>

<Tabs items={['Tab 1', 'Tab 2']}>
  <Tab value="Tab 1">Content 1</Tab>
  <Tab value="Tab 2">Content 2</Tab>
</Tabs>
```

### Custom Components

- `<LanguageTabs>` - Synchronized language tabs (JS/Java/cURL)

## API Reference

The API reference is auto-generated from the OpenAPI spec:

```bash
# Generate API reference manually
npm run generate:api
```

This is automatically run during `npm run build`.

## Deployment

`docs.yipada.dev` is deployed by Cloudflare Workers Builds (root directory `docs`, build command `npm run build`, since Cloudflare installs the packages itself, deploy command `npx wrangler deploy`, build variable `NODE_VERSION=24`). The configuration is in `wrangler.jsonc`.

The docs site is a static export (`output: 'export'`, written to `out/`). Serve the `out/` directory with any static host. Redirects live in `public/_redirects` and response headers in `public/_headers`; translate them to your host's format if needed. Search uses a static index (`/api/search`) that is queried in the browser.
