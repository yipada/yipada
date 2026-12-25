import type { MetadataRoute } from 'next';
import { source } from '@/lib/source';

export const dynamic = 'force-static';

const BASE_URL = 'https://docs.yipada.dev';

export default function sitemap(): MetadataRoute.Sitemap {
  const pages = source.getPages().map((page) => ({
    url: `${BASE_URL}${page.url}`,
    lastModified: new Date(),
  }));

  return [{ url: BASE_URL, lastModified: new Date() }, ...pages];
}
