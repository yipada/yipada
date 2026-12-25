# AGENTS.md

This file provides guidance to AI coding agents when working with this repository.

## Documentation
For detailed documentation, see:
- **Project Overview & Quick Start**: [README.md](./README.md)
- **Backend Development**: [backend/README.md](./backend/README.md)
- **Frontend Development**: [frontend/README.md](./frontend/README.md)
- **Admin API Reference**: [backend/modules/admin-impl/README.md](./backend/modules/admin-impl/README.md)
- **Flag Evaluation API Reference**: [backend/modules/flag-impl/README.md](./backend/modules/flag-impl/README.md)
- **Self-hosting**: [docs/content/docs/self-hosting/index.mdx](./docs/content/docs/self-hosting/index.mdx)
- **Contributing**: [CONTRIBUTING.md](./CONTRIBUTING.md)

## Quick Reference

### Build Commands

```bash
# Backend
sbt compile              # Compile all modules
sbt test                 # Run unit tests
sbt ItTest/test          # Run integration tests
sbt scalafmtCheck        # Check code formatting
sbt scalafmt             # Format code
sbt scalafixAll          # Organize imports and remove unused ones (run before scalafmt)
sbt admin-server/run     # Run the admin server
sbt generateOpenApi      # Generate OpenAPI specs to api-spec/ (admin-api.yml + flag-api.yml)

# Frontend
cd frontend && npm run dev      # Start development server
cd frontend && npm run build    # Build for production
cd frontend && npm run lint     # Run ESLint
```

### Running Single Tests

```bash
sbt "core/testOnly *ProjectRepoTest"
sbt "admin-impl/ItTest/testOnly *ProjectRepoTest"  # Integration test
```

### Local Development

```bash
cd local_dev && docker compose up -d    # Start PostgreSQL
cd local_dev && docker compose down     # Stop services
```

**Database**: `yipada/yipada` on `localhost:5432`

On first start, open the dashboard and create the initial administrator through the setup screen.

## Project Structure

```
api-spec/                   # OpenAPI specifications (admin-api.yml, flag-api.yml)
backend/modules/core/       # Domain models, repositories, flag evaluation
backend/modules/admin-api/  # Admin API traits
backend/modules/admin-impl/ # Admin API implementation (auth, routes)
backend/modules/flag-api/   # Flag Evaluation API traits
backend/modules/flag-impl/  # Flag Evaluation API implementation (caching)
backend/apps/admin-server/  # Admin API server (port 8080)
backend/apps/api-server/    # Standalone flag server (port 8081)
frontend/                   # React/Vite dashboard
website/                    # yipada.dev: front page and the go get page (plain HTML)
sdks/javascript/            # OpenFeature providers for browsers and Node.js
sdks/python/                # OpenFeature provider for Python
sdks/java/                  # OpenFeature provider for Java
sdks/go/                    # OpenFeature provider for Go (module yipada.dev/go)
```

## Key Patterns

- **Repository Pattern**: Traits in `core/.../db/` with PostgreSQL implementations in `psql/` subdirectory
- **Type-safe Keys**: Iron refinement enforcing kebab-case (`^[a-z0-9]+(?:-[a-z0-9]+)*$`)
- **Authorization**: Resource-based permissions `{resource}:{id}:{role}` (e.g., `project:1:admin`)

## Adding/Modifying API Endpoints

When adding or modifying backend API endpoints, follow this workflow to keep frontend types in sync:

1. **Backend**: Implement the endpoint in the appropriate module (admin-api/admin-impl or flag-api/flag-impl)
2. **Generate OpenAPI spec**: Run `sbt generateOpenApi` to update `api-spec/admin-api.yml` and `api-spec/flag-api.yml`
3. **Frontend types**: Run `cd frontend && npm run generate:api` to regenerate `src/api/generated.ts`
4. **Export types**: Add type aliases in `frontend/src/api/types.ts` using the generated types:
   ```typescript
   export type MyNewType = components['schemas']['MyNewType'];
   ```
5. **Build frontend**: Run `npm run build` to verify types compile correctly

The frontend `npm run build` automatically runs `generate:api` via the `prebuild` script, but you should regenerate manually during development to get IDE type checking.

**Important**: Always use generated types from `components['schemas']` in `types.ts` rather than manually defining interfaces. This ensures frontend types stay in sync with the backend API.
