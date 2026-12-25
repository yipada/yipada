export type SdkLanguage = 'javascript' | 'python' | 'go' | 'java';
export type SdkTab = SdkLanguage | 'other';

export interface SdkSnippets {
  install: string;
  initialize: string;
  evaluate: string;
}

// The dashboard and the flag API are served from the same address in the standard setup
const serverUrl = window.location.origin;

export function getSnippets(apiKey: string, flagKey: string): Record<SdkLanguage, SdkSnippets> {
  return {
    javascript: {
      install: 'npm install @yipada/web-provider @openfeature/web-sdk',
      initialize: `import { YipadaWebProvider } from '@yipada/web-provider';
import { OpenFeature } from '@openfeature/web-sdk';

const provider = new YipadaWebProvider({
  apiKey: '${apiKey}',
  baseUrl: '${serverUrl}'
});

await OpenFeature.setProviderAndWait(provider);
await OpenFeature.setContext({ targetingKey: 'user-123' });`,
      evaluate: `const client = OpenFeature.getClient();

const enabled = await client.getBooleanValue(
  '${flagKey}',
  false // default value
);

if (enabled) {
  // New feature code
} else {
  // Existing code
}`,
    },
    python: {
      install: 'pip install yipada-sdk',
      initialize: `from yipada import YipadaProvider
from openfeature import api

provider = YipadaProvider(
    api_key="${apiKey}",
    base_url="${serverUrl}",
)
api.set_provider_and_wait(provider)`,
      evaluate: `from openfeature.evaluation_context import EvaluationContext

client = api.get_client()

ctx = EvaluationContext(targeting_key="user-123")
enabled = client.get_boolean_value("${flagKey}", False, ctx)

if enabled:
    # New feature code
else:
    # Existing code`,
    },
    go: {
      install: 'go get yipada.dev/go',
      initialize: `import (
    "github.com/open-feature/go-sdk/openfeature"
    yipada "yipada.dev/go"
)

provider, err := yipada.NewProvider("${apiKey}", yipada.WithBaseURL("${serverUrl}"))
if err != nil {
    log.Fatal(err)
}

if err := openfeature.SetProviderAndWait(provider); err != nil {
    log.Fatal(err)
}
client := openfeature.NewClient("my-app")`,
      evaluate: `enabled, _ := client.BooleanValue(
    ctx,
    "${flagKey}",
    false, // default value
    openfeature.NewEvaluationContext("user-123", nil),
)

if enabled {
    // New feature code
} else {
    // Existing code
}`,
    },
    java: {
      install: `// Maven
<dependency>
    <groupId>dev.yipada</groupId>
    <artifactId>yipada-sdk</artifactId>
    <version>0.1.0</version>
</dependency>`,
      initialize: `import dev.yipada.YipadaProvider;
import dev.openfeature.sdk.OpenFeatureAPI;
import dev.openfeature.sdk.Client;

YipadaProvider provider = YipadaProvider.builder("${apiKey}")
    .baseUrl("${serverUrl}")
    .build();

OpenFeatureAPI api = OpenFeatureAPI.getInstance();
api.setProviderAndWait(provider);`,
      evaluate: `import dev.openfeature.sdk.MutableContext;

Client client = api.getClient();

MutableContext ctx = new MutableContext("user-123");
boolean enabled = client.getBooleanValue("${flagKey}", false, ctx);

if (enabled) {
    // New feature code
} else {
    // Existing code
}`,
    },
  };
}
