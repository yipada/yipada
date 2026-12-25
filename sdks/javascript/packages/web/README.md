# @yipada/web-provider

[OpenFeature](https://openfeature.dev) provider for browsers, for [Yipada](https://github.com/yipada/yipada) feature flags. Flag changes arrive in real time over Server-Sent Events.

```bash
npm install @yipada/web-provider @openfeature/web-sdk
```

```typescript
import { YipadaWebProvider } from '@yipada/web-provider';
import { OpenFeature } from '@openfeature/web-sdk';

await OpenFeature.setProviderAndWait(new YipadaWebProvider({
  apiKey: 'your-api-key',
  baseUrl: 'https://yipada.example.com', // your Yipada server
}));

const client = OpenFeature.getClient();
const darkMode = client.getBooleanValue('dark-mode', false);
```

See the [documentation](https://docs.yipada.dev/docs/sdks/javascript) for all options.
