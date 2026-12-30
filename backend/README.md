# Yipada Backend

Scala 3 backend providing the Admin API and Flag API for feature flag management.

## Development

### Prerequisites

- JDK 21+
- sbt
- Docker, for PostgreSQL

### Start the server

Start PostgreSQL in `local_dev/`. It also creates the database for the integration tests:

```bash
docker compose up -d
```

Then start the server in `backend/`:

```bash
export JWT_SECRET=dev
export ENCRYPTION_KEY=ZGV2LWVuY3J5cHRpb24ta2V5LWV4YWN0bHktMzJieSE=
export SECURE_COOKIES=false
sbt admin-server/run
```

These values are only for development. The server listens on http://localhost:8080, and the API reference is at http://localhost:8080/docs. The first time, open the [dashboard](../frontend/README.md) to create the first administrator.

Applications evaluate flags with a separate server. To try that too, start it in another terminal, with a free port for its metrics:

```bash
METRICS_BIND_PORT=9091 sbt api-server/run
```

It listens on http://localhost:8081.

### Commands

```bash
sbt compile              # Compile all modules
sbt test                 # Run unit tests
sbt format               # Organize imports, then format
sbt integration-tests/test  # Run integration tests (needs PostgreSQL)
sbt generateOpenApi      # Update api-spec/ after changing an endpoint
sbt admin-server/run     # Run the admin server (port 8080)
sbt api-server/run       # Run standalone flag server (port 8081)
```

`sbt test` leaves out the integration tests, so it works without a database. sbt skips tests that passed and haven't changed. To run them anyway, such as with another version of PostgreSQL, use `sbt integration-tests/testFull`.

### Running Single Tests

```bash
sbt "admin-impl/testOnly *GroupServerEndpointsTest"
sbt "integration-tests/testOnly *ProjectRepoPsqlTest"
```

## Module Structure

```
backend/
├── modules/
│   ├── core/           # Domain models, configuration, database access, HTTP middleware
│   ├── admin-api/      # Admin API endpoint definitions
│   ├── admin-impl/     # Admin API implementation (auth, routes, repositories, migrations)
│   ├── flag-api/       # Flag API endpoint definitions
│   ├── flag-impl/      # Flag API implementation (evaluation, caching, LISTEN/NOTIFY)
│   └── integration-tests/  # Integration tests (needs PostgreSQL)
└── apps/
    ├── admin-server/   # Admin API server (port 8080)
    └── api-server/     # Standalone Flag API server (port 8081)
```

### Module Dependencies

```
admin-server ─> admin-impl ─> admin-api ─> core

api-server ───> flag-impl ──> flag-api ──> core
```

## Key Abstractions

### Repository Pattern

Traits in the `db/` package of `admin-impl` and `flag-impl`, with PostgreSQL implementations in the `psql/` subdirectory. Repositories return `ConnectionIO`, and the caller runs it in a transaction.

### Flag Evaluation

`FlagService` in `flag-impl` evaluates flags using `FlagRules`, which has a default value, targeting rules and optional variants for rollouts. The models and match types are in `core/.../model/model.scala`.

### Refined types

`Key` (non-empty) and `Email` (normalized) use [Iron](https://github.com/Iltotore/iron), so an invalid value can't be created.

### Authentication & Authorization

- **Authentication**: session tokens issued by the server; sign in with a password or through an OIDC identity provider (chosen per instance with `AUTH_MODE`)
- **Authorization**: groups get actions, such as `org:member_manage` or `env:flag_rule_manage`, for a whole organization, a project or an environment. The actions are in `auth/permissions.scala`, and endpoints check them with `PermissionChecks`. System administrators are separate, and manage the instance.

## Configuration

Environment variables with defaults:

| Variable | Default | Description |
|----------|---------|-------------|
| `DB_USERNAME` | yipada | PostgreSQL username |
| `DB_PASSWORD` | yipada | PostgreSQL password |
| `DB_URL` | jdbc:postgresql://localhost:5432/yipada | PostgreSQL URL |
| `BIND_HOST` | 0.0.0.0 | Server bind host |
| `BIND_PORT` | 8080 | Server bind port |
| `JWT_SECRET` | none (required) | Signs session tokens |
| `ENCRYPTION_KEY` | none (required) | Base64 encoded 32 byte AES key |
| `AUTH_MODE` | simple | `simple` (password) or `oidc` (single sign-on) |
| `OIDC_ISSUER_URL`, `OIDC_CLIENT_ID`, `OIDC_CLIENT_SECRET`, `OIDC_REDIRECT_URL` | required with `AUTH_MODE=oidc` | OIDC provider and client, see the self-hosting configuration docs |

See the [self-hosting configuration page](../docs/content/docs/self-hosting/configuration.mdx) for the full list.

## Tech Stack

- **Scala 3** with Cats Effect for functional IO
- **http4s** with Ember server for HTTP
- **Doobie** for database access
- **Circe** for JSON serialization
- **PostgreSQL** with Flyway migrations
- **jwt-scala** for JWT validation, BCrypt for password hashing
- **Iron** for refined types

## API Documentation

- [Admin API](./modules/admin-impl/README.md) - CRUD operations with curl examples
- [Flag API](./modules/flag-impl/README.md) - Flag evaluation and caching architecture
