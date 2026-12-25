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
    participant API as API/Admin Server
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
    participant API as API/Admin Server
    participant Cache as InMemoryFlagCache

    DB-->>Listener: NOTIFY api-key-rotated {environmentId, validUntil}
    Listener->>Cache: invalidateEnvironment(envId)
    Listener->>API: onEvent(ApiKeyRotatedEvent)
    API->>API: schedule timer until validUntil
    API->>Cache: invalidateEnvironment(envId) at grace expiry
    Note over Cache: Existing rotating key remains DB-valid until validUntil
```

#### Periodic fallback sync (every minute)
- Both API and Admin servers run `PeriodicFlagSync`.
- It reloads all environments (`listAll`) and replaces cache atomically (`storeAll`).
- Health is marked success/failure per sync attempt.

## Endpoints

### `POST /api/flags/v1/evaluate`
Evaluate all flags for a given context.

**Headers:**
- `X-API-Key: <api-key>` - Required

**Request Body:**
```json
{
  "id": "user-123",
  "traits": {
    "user_id": "123",
    "email": "user@example.com",
    "plan": "premium"
  }
}
```

**Response:**
```json
[
  {
    "key": "new-feature",
    "flagType": "Boolean",
    "defaultStringValue": "false",
    "stringValue": "true",
    "variant": "rule-0",
    "reason": "TARGETING_MATCH"
  }
]
```

## Usage

```bash
# Evaluate flags for a user
curl -X POST http://localhost:8080/api/flags \
  -H "X-API-Key: your-api-key" \
  -H "Content-Type: application/json" \
  -d '{"id": "user-123", "traits": {"user_id": "123", "plan": "premium"}}'
```
