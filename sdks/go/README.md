# Yipada Go SDK

[OpenFeature](https://openfeature.dev) provider for [Yipada](https://github.com/yipada/yipada) feature flags. Your application is told about flag changes in real time over Server-Sent Events (SSE).

Requires Go 1.26 or later.

```bash
go get yipada.dev/go
```

## Quick start

```go
package main

import (
	"context"
	"fmt"
	"log"

	"github.com/open-feature/go-sdk/openfeature"
	yipada "yipada.dev/go"
)

func main() {
	provider, err := yipada.NewProvider(
		"your-api-key",
		yipada.WithBaseURL("https://yipada.example.com"), // your Yipada server
	)
	if err != nil {
		log.Fatal(err)
	}
	if err := openfeature.SetProviderAndWait(provider); err != nil {
		log.Fatal(err)
	}
	defer openfeature.Shutdown()

	client := openfeature.NewClient("my-app")
	user := openfeature.NewEvaluationContext("user-123", map[string]any{"plan": "premium"})
	darkMode, _ := client.BooleanValue(context.Background(), "dark-mode", false, user)
	fmt.Println("dark-mode:", darkMode)
}
```

Every evaluation asks the server. If the server can't be reached, you get the default value you passed in.

## Options

| Option | Default | Description |
|--------|---------|-------------|
| `apiKey` | *required* | Environment API key from the dashboard |
| `WithBaseURL` | *required* | URL of your Yipada server |
| `WithRealtime` | `true` | Listen for flag changes over SSE |
| `WithHTTPClient` | 10 second timeout | Custom `http.Client`, for example to trust a private certificate authority |

## Flag changes

```go
// All changes. FlagKey is empty when any flag may have changed.
provider.AddFlagChangeListener(func(event yipada.FlagChangeEvent) {
	fmt.Println(event.FlagKey)
})

// One flag. The returned function stops listening.
cancel := provider.AddFlagKeyChangeListener("dark-mode", func(event yipada.FlagChangeEvent) {
	refresh()
})
cancel()

provider.GetSseStatus()
provider.ReconnectSse()
```

See the [documentation](https://docs.yipada.dev/docs/sdks/go) for bulk evaluation and HTTP server examples.

## Demo

```bash
go run ./examples/demo <api-key> <base-url>
```

## Contributing

See [CONTRIBUTING.md](https://github.com/yipada/yipada/blob/main/CONTRIBUTING.md). To run the tests, use `go test -race ./...` in `sdks/go`.

## License

Apache License 2.0, see [LICENSE](LICENSE).
