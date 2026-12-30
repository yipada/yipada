# Yipada JavaScript SDKs

[![CI](https://github.com/yipada/yipada/actions/workflows/javascript-sdk.yml/badge.svg)](https://github.com/yipada/yipada/actions/workflows/javascript-sdk.yml)
[![License: Apache 2.0](https://img.shields.io/badge/License-Apache_2.0-blue.svg)](../../LICENSE)
[![OpenFeature](https://img.shields.io/badge/OpenFeature-compatible-blue)](https://openfeature.dev)

Yipada OpenFeature providers for JavaScript/TypeScript with real-time SSE support.

There are two providers, one for the browser and one for Node.js. They wrap OFREP flag evaluation and get told about flag changes over Server-Sent Events (SSE). When flags change in your Yipada dashboard, connected clients receive updates in real-time.

## Packages

| Package | Description | npm |
|---------|-------------|-----|
| [`@yipada/web-provider`](./packages/web) | Browser provider (React, Vue, etc.) | [![npm](https://img.shields.io/npm/v/@yipada/web-provider.svg)](https://www.npmjs.com/package/@yipada/web-provider) |
| [`@yipada/server-provider`](./packages/server) | Node.js server provider | [![npm](https://img.shields.io/npm/v/@yipada/server-provider.svg)](https://www.npmjs.com/package/@yipada/server-provider) |

## Which package should I use?

- **Browser apps** (React, Vue, Angular, etc.) → `@yipada/web-provider`
- **Server apps** (Express, Fastify, Next.js API routes, etc.) → `@yipada/server-provider`

The key difference: the **web provider** pre-fetches all flags on init and resolves them synchronously from memory, while the **server provider** evaluates each flag per-request with async HTTP calls and per-request context.

## Requirements

- Node.js 22 or later, or modern browsers (Chrome, Firefox, Safari, Edge)
- OpenFeature SDK (`@openfeature/web-sdk` or `@openfeature/server-sdk`)

## Quick Start

### Browser (React, Vue, etc.)

```bash
npm install @yipada/web-provider @openfeature/web-sdk
```

```typescript
import { YipadaWebProvider } from '@yipada/web-provider';
import { OpenFeature } from '@openfeature/web-sdk';

const provider = new YipadaWebProvider({
  apiKey: 'your-environment-api-key',
  baseUrl: 'https://yipada.example.com',
});

await OpenFeature.setProviderAndWait(provider);
const client = OpenFeature.getClient();

const darkMode = await client.getBooleanValue('dark-mode', false);
```

### Node.js (Server)

```bash
npm install @yipada/server-provider @openfeature/server-sdk
```

```typescript
import { YipadaServerProvider } from '@yipada/server-provider';
import { OpenFeature } from '@openfeature/server-sdk';

const provider = new YipadaServerProvider({
  apiKey: 'your-environment-api-key',
  baseUrl: 'https://yipada.example.com',
});

await OpenFeature.setProviderAndWait(provider);
const client = OpenFeature.getClient();

// Each evaluation is an async HTTP request with per-request context
const showFeature = await client.getBooleanValue('new-feature', false, {
  targetingKey: 'user-123',
  email: 'user@example.com',
  plan: 'premium',
});
```

## Configuration Options

### Shared options (both providers)

| Option | Type | Default | Description |
|--------|------|---------|-------------|
| `apiKey` | `string` | *required* | Environment API key from dashboard |
| `baseUrl` | `string` | *required* | URL of your Yipada server |
| `enableRealtime` | `boolean` | `true` | Enable SSE for real-time flag updates |
| `fetchImplementation` | `typeof fetch` | `fetch` | Custom fetch function |

### Web provider only

| Option | Type | Default | Description |
|--------|------|---------|-------------|
| `offlineMode` | `boolean` | `true` (browser) | Keep the last known values when the connection is lost |
| `enableVisibilityHandling` | `boolean` | `true` (browser) | Pause SSE when tab is hidden |
| `enablePollingFallback` | `boolean` | `true` | Fall back to polling when SSE fails |
| `pollingInterval` | `number` | `30000` | Polling interval in ms (fallback mode) |
| `maxSseRetries` | `number` | `5` | Max SSE retries before polling fallback |

## Real-Time Updates (SSE)

Both providers support real-time flag change notifications:

```typescript
// Listen for all flag changes (flagKey is null for bulk invalidation)
provider.on('flagChange', (event) => {
  console.log(`Flag changed: ${event.flagKey ?? 'all flags'}`);
});

// Listen for a specific flag (also fires on bulk invalidation)
const unsub = provider.on('flagChange', 'dark-mode', (event) => {
  console.log('dark-mode changed, re-evaluating...');
});
unsub(); // stop listening

// Monitor SSE connection status
provider.on('connectionStatusChange', (status) => {
  console.log(`SSE status: ${status}`);
});

provider.getSseStatus();  // current status
provider.reconnectSse();  // force reconnect
```

## Bulk Flag Evaluation

Both providers support evaluating all flags at once:

```typescript
const flags = await provider.evaluateAllFlags(context);
for (const flag of flags) {
  console.log(`${flag.key} (${flag.valueType}): ${flag.value}`);
}

// Single flag with full details
const flag = await provider.evaluateFlag('dark-mode', context);
```

## Browser-Specific Features

### Offline Support

```typescript
const provider = new YipadaWebProvider({
  apiKey: 'your-api-key',
  baseUrl: 'https://yipada.example.com',
  offlineMode: true,
});

if (provider.isOnline()) {
  console.log('Online - flags are fresh');
} else {
  console.log('Offline - using the last known values');
}
```

### Visibility API Integration

The web provider automatically pauses SSE when the browser tab is hidden to save resources, and resumes when the tab becomes visible again.

## Framework Integration

### React

```tsx
import { OpenFeature, OpenFeatureProvider, useFlag } from '@openfeature/react-sdk';
import { YipadaWebProvider } from '@yipada/web-provider';

const provider = new YipadaWebProvider({
  apiKey: 'your-api-key',
  baseUrl: 'https://yipada.example.com',
});
await OpenFeature.setProviderAndWait(provider);

function App() {
  return (
    <OpenFeatureProvider>
      <MyComponent />
    </OpenFeatureProvider>
  );
}

function MyComponent() {
  const { value: darkMode, isLoading } = useFlag('dark-mode', false);

  if (isLoading) return <div>Loading...</div>;

  return (
    <div className={darkMode ? 'dark' : 'light'}>
      Dark mode is {darkMode ? 'enabled' : 'disabled'}
    </div>
  );
}
```

## Testing

Mock the provider in your tests:

```typescript
import { OpenFeature, InMemoryProvider } from '@openfeature/web-sdk';

const testProvider = new InMemoryProvider({
  'dark-mode': { defaultVariant: 'on', variants: { on: true, off: false } },
  'max-items': { defaultVariant: 'default', variants: { default: 10 } },
});

await OpenFeature.setProviderAndWait(testProvider);
```

## Demo

Run the server provider demo:

```bash
npm install
npm run demo:server -- <your-api-key> <your-server-url>
```

## Contributing

See [CONTRIBUTING.md](../../CONTRIBUTING.md). To work on the SDK you need Node.js 22.18+. Run these in `sdks/javascript`:

```bash
npm install
npm run typecheck
npm run build
npm test
```

## License

Apache License 2.0, see [LICENSE](../../LICENSE).
