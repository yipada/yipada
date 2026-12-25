# Yipada Backend

Scala 3 backend providing the Admin API and Flag API for feature flag management.

## Development

### Prerequisites

- Java 21+
- sbt

### Commands

```bash
sbt compile              # Compile all modules
sbt test                 # Run unit tests
sbt ItTest/test          # Run integration tests
sbt scalafmtCheck        # Check code formatting
sbt scalafmt             # Format code
sbt scalafixAll          # Organize imports and remove unused ones (run before scalafmt)
sbt admin-server/run     # Run the admin server (port 8080)
sbt api-server/run       # Run standalone flag server (port 8081)
```

### Running Single Tests

```bash
sbt "core/testOnly *ProjectRepoTest"
sbt "admin-impl/ItTest/testOnly *ProjectRepoTest"  # Integration test
```

## Module Structure

```
backend/
├── modules/
│   ├── core/           # Domain models, repositories, flag evaluation logic
│   ├── admin-api/      # Admin API trait definitions
│   ├── admin-impl/     # Admin API implementation (auth, routes)
│   ├── flag-api/       # Flag API trait definitions
│   └── flag-impl/      # Flag API implementation (caching, LISTEN/NOTIFY)
└── apps/
    ├── admin-server/   # Admin API server (port 8080)
    └── api-server/     # Standalone Flag API server (port 8081)
```

### Module Dependencies

```
admin-server ─┬─> admin-impl ─> admin-api ─> core
              └─> flag-impl ─> flag-api ─> core

api-server ───> flag-impl ─> flag-api ─> core
```

## Key Abstractions

### Repository Pattern

Abstract trait interfaces in `core/src/main/scala/yipada/flags/db/` with PostgreSQL implementations in the `psql/` subdirectory. Repositories return `ConnectionIO` which gets transformed to `IO` via Doobie's natural transformation.

### Flag Evaluation

`FlagService` evaluates flags using `FlagRules`:
- `defaultValue` - Returned when no rules match
- `matchRules` - List of rules with trait key, expected value, match type, and flag value

Match types: `Equals`, `Contains`, `StartsWith`, `EndsWith`, `Regex`, `GreaterThan`, `LessThan`, `In`, `NotIn`

### Type-safe Keys

The `Key` type uses [Iron](https://github.com/Iltotore/iron) refinement to enforce kebab-case notation:
```
^[a-z0-9]+(?:-[a-z0-9]+)*$
```

### Authentication & Authorization

- **Authentication**: session tokens issued by the server; sign in with a password or through an OIDC identity provider (chosen per instance with `AUTH_MODE`)
- **Authorization**: Resource-based permissions `{resource}:{id}:{role}`

Permission examples:
- `system:admin` - Full system access
- `project:{id}:admin` - Full access to a project
- `project:{id}:member` - Read access to a project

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

See the self-hosting configuration page in `docs/` for the full list. For local development, any value works for `JWT_SECRET`, and `ENCRYPTION_KEY=ZGV2LWVuY3J5cHRpb24ta2V5LWV4YWN0bHktMzJieSE=` is a valid key.

## Tech Stack

- **Scala 3.3** with Cats Effect for functional IO
- **http4s** with Ember server for HTTP
- **Doobie** for database access
- **Circe** for JSON serialization
- **PostgreSQL** with Flyway migrations
- **jwt-scala** for JWT validation, BCrypt for password hashing
- **Iron** for refined types

## API Documentation

- [Admin API](./modules/admin-impl/README.md) - CRUD operations with curl examples
- [Flag API](./modules/flag-impl/README.md) - Flag evaluation and caching architecture
