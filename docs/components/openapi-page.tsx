'use client';

import { createOpenAPIPage } from 'fumadocs-openapi/ui';

// createOpenAPIPage() is a client-only factory (fumadocs-openapi v11), so it must
// be instantiated in a Client Component module and imported into the server page.
export const OpenAPIPage = createOpenAPIPage();
