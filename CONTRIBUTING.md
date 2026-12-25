# Contributing to Yipada

Thanks for helping. Bug reports, fixes, docs and new features are all welcome.

## Before you start

- For anything larger than a small fix, open an issue first so we can agree on the approach.
- Security problems go through [SECURITY.md](SECURITY.md), not public issues.

## Setup

See the Development section of the [README](README.md). Run `sbt` from the `backend/` directory.

## Checks to run before opening a pull request

```bash
cd backend
sbt "scalafixAll; scalafmtAll"   # organize imports, then format; commit any changes
sbt test
sbt ItTest/test       # needs PostgreSQL at localhost:5432, database integration_test, user and password yipada

cd ../frontend
npm run lint
npm test
npm run build

cd ../sdks/javascript
npm run typecheck
npm run build
npm test

cd ../python
pip install -e ".[dev]"    # in a virtual environment
pytest

cd ../java
mvn verify

cd ../go
go vet ./...
go test -race ./...
```

Integration tests connect to `jdbc:postgresql://localhost:5432/integration_test` as `yipada`/`yipada`. A throwaway container works:

```bash
docker run -d --rm --name yipada-it -p 5432:5432 \
  -e POSTGRES_USER=yipada -e POSTGRES_PASSWORD=yipada -e POSTGRES_DB=integration_test \
  postgres:18 -c max_connections=300
```

## Changing the API

When you add or change a backend endpoint:

1. Implement it in `admin-api`/`admin-impl` or `flag-api`/`flag-impl`.
2. Run `sbt generateOpenApi` to update `api-spec/*.yml`.
3. Run `cd frontend && npm run generate:api` to regenerate `src/api/generated.ts`.
4. Export new types from `frontend/src/api/types.ts` using `components['schemas'][...]`. Do not hand-write interfaces for API types.
5. Run `npm run build` to confirm the frontend still compiles.

## Database migrations

Migrations live in `backend/modules/admin-impl/src/main/resources/db/migration`. Add a new `V<n>__description.sql`; never edit one that has been released.

## Style

- Scala is formatted with scalafmt (`sbt scalafmt`) and imports are organized with scalafix (`sbt scalafixAll`, then `sbt scalafmt`). CI rejects both unformatted code and unorganized imports.
- Keys are kebab-case, enforced by the Iron refinements in `core`.
- Keep commits focused and write messages that explain why.

## License

By contributing you agree that your contributions are licensed under the Apache License 2.0.

## CI

Every pull request runs `.github/workflows/ci.yml`. It looks at which files changed and only runs the checks for those parts, so a change in `sdks/go` doesn't build the backend. The backend is compiled once, in `server-build.yml`, and the backend, Docker and E2E checks use the result. A new part of the repository needs a filter and a job there. To run everything, start the CI workflow by hand from the Actions tab.

## Releases

Each part has its own version. Maintainers release one by publishing a GitHub release with one of these tags:

| Tag | Publishes |
|-----|-----------|
| `server/v1.2.3` | Docker images `ghcr.io/yipada/yipada-{admin-server,api-server,frontend}` |
| `sdks/javascript/v1.2.3` | `@yipada/web-provider` and `@yipada/server-provider` on npm |
| `sdks/python/v1.2.3` | `yipada-sdk` on PyPI |
| `sdks/java/v1.2.3` | `dev.yipada:yipada-sdk` on Maven Central |
| `sdks/go/v1.2.3` | `yipada.dev/go`: the tag itself is the release |
