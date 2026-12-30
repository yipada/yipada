# Yipada Java SDK

[OpenFeature](https://openfeature.dev) provider for [Yipada](https://github.com/yipada/yipada) feature flags. Your application is told about flag changes in real time over Server-Sent Events (SSE).

Requires Java 17 or later. The library is `dev.yipada:yipada-sdk` on [Maven Central](https://central.sonatype.com/artifact/dev.yipada/yipada-sdk).

## Quick start

```java
import dev.openfeature.sdk.Client;
import dev.openfeature.sdk.MutableContext;
import dev.openfeature.sdk.OpenFeatureAPI;
import dev.yipada.YipadaProvider;

YipadaProvider provider = YipadaProvider.builder("your-api-key")
    .baseUrl("https://yipada.example.com") // your Yipada server
    .build();

OpenFeatureAPI api = OpenFeatureAPI.getInstance();
api.setProviderAndWait(provider);

Client client = api.getClient();
MutableContext context = new MutableContext("user-123");
context.add("plan", "premium");
boolean darkMode = client.getBooleanValue("dark-mode", false, context);
```

Every evaluation asks the server. If the server can't be reached, you get the default value you passed in.

## Options

| Option | Type | Default | Description |
|--------|------|---------|-------------|
| `apiKey` | `String` | *required* | Environment API key from the dashboard |
| `baseUrl` | `String` | *required* | URL of your Yipada server |
| `enableRealtime` | `boolean` | `true` | Listen for flag changes over SSE |
| `httpClient` | `OkHttpClient` | default | Custom HTTP client, for example to trust a private certificate authority |
| `enablePollingFallback` | `boolean` | `true` | Send change events at an interval when SSE fails |
| `pollingIntervalMs` | `long` | `30000` | The interval, in milliseconds |
| `maxSseRetries` | `int` | `5` | Failed SSE attempts before the interval starts |

## Flag changes

```java
// All changes. flagKey() is null when any flag may have changed.
provider.addFlagChangeListener(event -> System.out.println(event.flagKey()));

// One flag. The returned Runnable stops listening.
Runnable cancel = provider.addFlagChangeListener("dark-mode", event -> refresh());
cancel.run();

provider.getSseStatus();
provider.reconnectSse();
```

Call `OpenFeatureAPI.getInstance().shutdown()` when your application stops.

See the [documentation](https://docs.yipada.dev/docs/sdks/java) for bulk evaluation and Spring Boot.

## Demo

```bash
mvn test-compile exec:java -Dexec.mainClass=dev.yipada.examples.YipadaDemo -Dexec.args="<api-key> <base-url>"
```

## Contributing

See [CONTRIBUTING.md](https://github.com/yipada/yipada/blob/main/CONTRIBUTING.md). To run the tests you need JDK 17+ and Maven. Use `mvn verify` in `sdks/java`.

## License

Apache License 2.0, see [LICENSE](LICENSE).
