# Yipada Frontend

React dashboard for managing feature flags, projects, environments, and segments.

## Development

### Prerequisites

- Node.js 22.18+
- The backend on http://localhost:8080, see [backend/README.md](../backend/README.md)

### Commands

```bash
npm ci               # Install dependencies
npm run generate:api # Generate the API types, which lint and your editor need
npm run dev          # Start development server (http://localhost:5173)
npm run build        # Build for production (includes TypeScript check)
npm run lint         # Run ESLint
npm test             # Run unit tests
npm run preview      # Preview production build
```

### Environment Variables

None are needed for development: the development server sends `/api` to `http://localhost:8080`. To use another backend, set `VITE_API_URL` in a `.env.local` file. Don't commit that file.

### Production builds

`VITE_API_URL` is baked in at build time. Leave it empty to call the API on the same origin, which is how the bundled Docker setup works (nginx proxies `/api` to the backend).

## E2E Tests

End-to-end tests use [Playwright](https://playwright.dev/) and live under `e2e/`.

```bash
npx playwright install chromium      # Install the browser, once
npx playwright test                  # Run all e2e tests
npx playwright test invite           # Run a single spec
npx playwright test --headed         # Run with a visible browser
```

**Prerequisites:** PostgreSQL, the backend and the dashboard have to be running, and `psql` has to be installed.

**This deletes your local data:** the tests empty the `yipada` database on `localhost:5432` before each run.

**Guideline:** E2E tests cover **happy-path scenarios only** — they exist to verify that the main user flows work end-to-end. Negative scenarios, validation errors, and edge cases should be covered by unit and integration tests, which are faster and more targeted.

## Project Structure

```
src/
├── api/              # API client and generated types
│   ├── client.ts     # HTTP client with auth handling
│   ├── generated.ts  # Generated from the OpenAPI spec, not in Git
│   ├── types.ts      # Names for the generated types
│   └── *.ts          # API functions, one file per resource
├── components/
│   ├── dashboard/    # Usage charts
│   ├── layout/       # Page layouts (sidebar, navigation)
│   ├── projects/     # Project-specific components
│   ├── shared/       # Reusable business components
│   └── ui/           # shadcn/ui primitives (Button, Dialog, etc.)
├── hooks/            # Custom React hooks
├── lib/              # Contexts (auth, permissions, theme) and utilities
└── pages/            # Route components
    ├── admin/        # System administration
    ├── auth/         # Login, OAuth callbacks
    ├── environments/ # Environment management
    ├── flags/        # Flag configuration and rules
    ├── organizations/# Organization settings
    ├── onboarding/   # First-run setup
    ├── projects/     # Project list and settings
    ├── segments/     # User segment management
    └── settings/     # User settings, API keys
```

## Tech Stack

- **React 19** with TypeScript
- **Vite** for build tooling
- **Tailwind CSS v4** for styling
- **Radix UI** primitives (via shadcn/ui)
- **React Query** (TanStack Query) for server state
- **React Router v7** for routing
- **React Hook Form** + **Zod** for forms
- **Lucide React** for icons

## API Client

The API client in `src/api/client.ts` handles:
- Base URL configuration via `VITE_API_URL`
- Automatic credential handling (cookies)
- Response parsing and error handling

### API Type Generation

Types are auto-generated from the backend OpenAPI spec using `openapi-typescript`:

```bash
npm run generate:api  # Regenerates src/api/generated.ts from api-spec/admin-api.yml
```

**Workflow when backend API changes:**

1. After modifying backend endpoints, run `sbt generateOpenApi` in the backend directory
2. Run `npm run generate:api` to update `src/api/generated.ts`
3. Add/update type aliases in `src/api/types.ts`:
   ```typescript
   // Always import from generated types - never define manually
   export type MyNewType = components['schemas']['MyNewType'];
   ```
4. Run `npm run build` to verify types compile correctly

**Important:** The `prebuild` script runs `generate:api` automatically during `npm run build`, but you should regenerate manually during development for IDE type checking.

**File structure:**
- `src/api/generated.ts` - Auto-generated, never edit manually
- `src/api/types.ts` - Re-exports from generated.ts with friendly names
- `src/api/*.ts` - API functions that use the exported types

### Example Usage

```typescript
import { useQuery } from '@tanstack/react-query';
import { getProjects } from '@/api/projects';

function ProjectList({ orgId }: { orgId: number }) {
  const { data: projects, isLoading } = useQuery({
    queryKey: ['projects', orgId],
    queryFn: () => getProjects(orgId),
  });

  if (isLoading) return <Spinner />;

  return (
    <ul>
      {projects?.map(p => <li key={p.id}>{p.name}</li>)}
    </ul>
  );
}
```

## Adding UI Components

This project uses [shadcn/ui](https://ui.shadcn.com/) components. To add a new component:

```bash
npx shadcn@latest add button
```

Components are added to `src/components/ui/`.
