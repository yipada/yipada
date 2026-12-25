import { source } from '@/lib/source';
import { createFromSource } from 'fumadocs-core/search/server';

// Static export: the search index is emitted as a JSON file at build time and
// queried in the browser (see `search` in app/layout.tsx).
export const revalidate = false;

export const { staticGET: GET } = createFromSource(source);
