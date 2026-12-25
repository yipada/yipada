# @yipada/server-provider

[OpenFeature](https://openfeature.dev) provider for Node.js, for [Yipada](https://github.com/yipada/yipada) feature flags. Flag changes arrive in real time over Server-Sent Events.

```bash
npm install @yipada/server-provider @openfeature/server-sdk
```

```typescript
import { YipadaServerProvider } from '@yipada/server-provider';
import { OpenFeature } from '@openfeature/server-sdk';

await OpenFeature.setProviderAndWait(new YipadaServerProvider({
  apiKey: 'your-api-key',
  baseUrl: 'https://yipada.example.com', // your Yipada server
}));

const client = OpenFeature.getClient();
const darkMode = await client.getBooleanValue('dark-mode', false, {
  targetingKey: 'user-123',
});
```

See the [documentation](https://docs.yipada.dev/docs/sdks/javascript) for all options.
