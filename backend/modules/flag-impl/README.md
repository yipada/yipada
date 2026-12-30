# Flag API

The Flag API provides fast flag evaluation for client applications.

## Architecture

### Cache Backend
Each server caches flag configurations in memory, using `InMemoryFlagCache`.

### Cache Invalidation
Two mechanisms ensure cache freshness:
1. **PostgreSQL LISTEN/NOTIFY** - Instant invalidation when flag data changes
2. **Periodic sync** - Fallback reload every minute

### Sync Flow
```
PostgreSQL ──NOTIFY──> PostgresListener ──invalidate──> FlagCache
     │                                                    │
     └─────────periodic full sync (1 min)────────────────>│
```

### Cache Lifecycle

#### 1) Request path (lazy load on cache miss)
```mermaid
sequenceDiagram
    autonumber
    participant SDK as SDK Client
    participant API as api-server
    participant Cache as InMemoryFlagCache
    participant Repo as FlagRepo
    participant DB as PostgreSQL

    SDK->>API: Evaluate flags / SSE subscribe (X-API-Key)
    API->>Cache: getOrLoadByApiKey(apiKey)
    alt Cache hit
        Cache-->>API: Environment from memory
    else Cache miss
        Cache->>Repo: loader(apiKey)
        Repo->>DB: getByApiKey(apiKey)
        DB-->>Repo: Environment + active API keys
        Repo->>DB: updateApiKeyLastUsed(apiKey)
        Repo-->>Cache: Option[Environment]
        Cache->>Cache: storeEnvironment(environment)
        Cache-->>API: Environment
    end
    API-->>SDK: Evaluation / SSE response
```

#### 2) Change path (LISTEN/NOTIFY invalidation)
```mermaid
sequenceDiagram
    autonumber
    participant Admin as Admin write path
    participant DB as PostgreSQL (triggers)
    participant Listener as PostgresListener
    participant Cache as InMemoryFlagCache
    participant Bus as FlagChangeBroadcaster
    participant SSE as SSE clients

    Admin->>DB: UPDATE/INSERT/DELETE flag data
    DB-->>Listener: NOTIFY flag_change {environmentId,eventType,...}
    Listener->>Listener: Parse payload(s), dedupe environment IDs
    Listener->>Cache: invalidateEnvironment(envId)
    Listener->>Bus: publish(event)
    Bus-->>SSE: flag-updated/config-updated/api-key-rotated
    Note over Cache: Next request for env lazily reloads from DB
```

#### 3) Rotation path (grace-period expiry invalidation)
```mermaid
sequenceDiagram
    autonumber
    participant DB as PostgreSQL
    participant Listener as PostgresListener
    participant API as api-server
    participant Cache as InMemoryFlagCache

    DB-->>Listener: NOTIFY api-key-rotated {environmentId, validUntil}
    Listener->>Cache: invalidateEnvironment(envId)
    Listener->>API: onEvent(ApiKeyRotatedEvent)
    API->>API: schedule timer until validUntil
    API->>Cache: invalidateEnvironment(envId) at grace expiry
    Note over Cache: Existing rotating key remains DB-valid until validUntil
```

#### Periodic fallback sync (every minute)
- Every `api-server` runs `PeriodicFlagSync`.
- It reloads all environments (`listAll`) and replaces cache atomically (`storeAll`).
- Health is marked success/failure per sync attempt.

## Endpoints

| Endpoint | Purpose |
|----------|---------|
| `POST /ofrep/v1/evaluate/flags/{key}` | Evaluate one flag |
| `POST /ofrep/v1/evaluate/flags` | Evaluate all flags |
| `GET /api/v1/flags/events` | Changes as they happen (Server-Sent Events) |

Evaluation follows [OFREP](https://github.com/open-feature/protocol). All of them need the API key of an environment in the `X-API-Key` header. The full reference is in [api-spec/flag-api.yml](../../../api-spec/flag-api.yml).

## Usage

`api-server` serves these endpoints. See [backend/README.md](../../README.md) for how to start it.

```bash
curl -X POST http://localhost:8081/ofrep/v1/evaluate/flags/new-checkout \
  -H "X-API-Key: your-api-key" \
  -H "Content-Type: application/json" \
  -d '{"context": {"targetingKey": "user-123", "email": "ann@example.com"}}'
```
