<h1>
  <picture>
    <source media="(prefers-color-scheme: dark)" srcset=".github/assets/logo-dark.svg">
    <img src=".github/assets/logo-light.svg" alt="Yipada" height="56">
  </picture>
</h1>

**Open-source, community-driven feature flags**

Self-hosted feature flag management, built on [OpenFeature](https://openfeature.dev). Yipada gives you a dashboard and API for managing flags, targeting rules and rollouts, and it serves them to your applications through the standard [OFREP](https://github.com/open-feature/protocol) protocol, with real-time updates over Server-Sent Events.

Single sign-on, roles and an audit log are included, with unlimited projects and environments. There is no paid version.

## Status

The [JavaScript, Python, Java and Go SDKs](https://docs.yipada.dev/docs/sdks) and the server are released. The APIs can change before version 1.0.

## Features

### For your team

- **Single sign-on**: sign in through any OpenID Connect provider, such as Entra ID, Okta, Google Workspace or Keycloak, or use email and password (chosen per instance). [Try it with Keycloak](examples/oidc-keycloak).
- **Roles**: groups with permissions (RBAC) for organizations, projects and single environments. For example, everyone can change flags in staging, but only some in production.
- **Audit log**: who changed a flag, what they changed, and when.
- **Webhooks and Slack**: signed webhooks with retries and a delivery log, and messages in Slack when a flag changes.

### For your code

- **OpenFeature native**: OFREP-compliant evaluation API, so any OpenFeature SDK with OFREP support works.
- **Real-time updates**: flag changes are pushed to connected clients over SSE.
- **Rich targeting**: segments, percentage rollouts, A/B variants, regex matching, flag versioning with rollback.
- **Observability**: Prometheus metrics and optional Sentry error reporting.

## Quick start (Docker)

You need Docker with Compose. The images run on amd64 and arm64.

```bash
mkdir yipada && cd yipada
curl -fO https://raw.githubusercontent.com/yipada/yipada/main/docker-compose.yml
curl -fo .env https://raw.githubusercontent.com/yipada/yipada/main/.env.example
# Edit .env: set POSTGRES_PASSWORD, JWT_SECRET and ENCRYPTION_KEY (the file explains how)
docker compose up -d
```

Open <http://localhost:3000> and follow the first-run setup to create the initial administrator, organization and project.

The dashboard, admin API (`/api/v1/...`) and flag evaluation API (`/ofrep/v1/...`) are all served from that one address. Point your OpenFeature OFREP provider at it, with the environment API key in the `X-API-Key` header:

```bash
curl -X POST http://localhost:3000/ofrep/v1/evaluate/flags/my-flag \
  -H "X-API-Key: <environment api key>" \
  -H "Content-Type: application/json" \
  -d '{"context": {"targetingKey": "user-123"}}'
```

For production, put Yipada behind a TLS-terminating proxy, set `YIPADA_URL` to the public URL and `SECURE_COOKIES=true`, configure SMTP, choose a version with `YIPADA_VERSION`, and back up both the database and `ENCRYPTION_KEY`. See the [self-hosting guide](https://docs.yipada.dev/docs/self-hosting) for details and for how to upgrade.

## SDKs

The SDKs for [JavaScript](sdks/javascript), [Python](sdks/python), [Java](sdks/java) and [Go](sdks/go) are OpenFeature providers that also receive flag changes in real time. Yipada speaks standard OFREP, so in other languages you can use the [OpenFeature OFREP providers](https://openfeature.dev/ecosystem).

## Repository layout

| Path | Contents |
|------|----------|
| `backend/` | Scala 3 services: `admin-server` (dashboard API) and `api-server` (flag evaluation) |
| `frontend/` | React and Vite dashboard |
| `docs/` | Documentation site (Next.js and Fumadocs) |
| `website/` | Front page of yipada.dev |
| `sdks/` | OpenFeature SDKs for applications that use Yipada |
| `api-spec/` | Generated OpenAPI specs for both APIs |
| `docker/` | Dockerfiles, nginx config, and Compose files for building from source |
| `examples/` | Complete setups to try out, such as single sign-on with Keycloak |
| `local_dev/` | Docker services for development (PostgreSQL) |

## Development

You need JDK 21+, sbt, Node.js 22.18+ and Docker.

Start PostgreSQL and the admin server, which the dashboard uses:

```bash
(cd local_dev && docker compose up -d)

export JWT_SECRET=dev
export ENCRYPTION_KEY=ZGV2LWVuY3J5cHRpb24ta2V5LWV4YWN0bHktMzJieSE=
export SECURE_COOKIES=false
cd backend && sbt admin-server/run
```

These values are only for development.

Applications get their flags from the API server. Start it in another terminal, with its own port for metrics because the admin server already uses 9090:

```bash
cd backend && METRICS_BIND_PORT=9091 sbt api-server/run
```

The admin server listens on <http://localhost:8080> and the API server on <http://localhost:8081>.

Start the dashboard in a third terminal, then open <http://localhost:5173> and create the first administrator:

```bash
cd frontend
npm ci
npm run dev
```

To build and start everything in Docker, the way it is released:

```bash
docker compose -f docker-compose.yml -f docker/compose.build.yml up -d --build
```

More detail is in [backend/README.md](backend/README.md) and [frontend/README.md](frontend/README.md). [CONTRIBUTING.md](CONTRIBUTING.md) lists the checks to run before you open a pull request.

## Community

Anyone can suggest a feature, pick up an issue or open a pull request. [CONTRIBUTING.md](CONTRIBUTING.md) explains how, and [GOVERNANCE.md](GOVERNANCE.md) describes how decisions are made and how to become a maintainer.

Report security problems as described in [SECURITY.md](SECURITY.md). Participation is governed by the [Code of Conduct](CODE_OF_CONDUCT.md).

## License

Apache License 2.0. See [LICENSE](LICENSE) and [NOTICE](NOTICE).
