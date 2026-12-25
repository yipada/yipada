# Yipada Python SDK

[OpenFeature](https://openfeature.dev) provider for [Yipada](https://github.com/yipada/yipada) feature flags. Your application is told about flag changes in real time over Server-Sent Events (SSE).

Requires Python 3.10 or later.

```bash
pip install yipada-sdk
```

## Quick start

```python
from openfeature import api
from openfeature.evaluation_context import EvaluationContext
from yipada import YipadaProvider

api.set_provider_and_wait(YipadaProvider(
    api_key="your-api-key",
    base_url="https://yipada.example.com",  # your Yipada server
))

client = api.get_client()
context = EvaluationContext(targeting_key="user-123", attributes={"plan": "premium"})
dark_mode = client.get_boolean_value("dark-mode", False, context)
```

Every evaluation asks the server. If the server can't be reached, you get the default value you passed in.

## Options

| Option | Type | Default | Description |
|--------|------|---------|-------------|
| `api_key` | `str` | *required* | Environment API key from the dashboard |
| `base_url` | `str` | *required* | URL of your Yipada server |
| `enable_realtime` | `bool` | `True` | Listen for flag changes over SSE |
| `http_client` | `httpx.Client` | `None` | Custom HTTP client, for example to trust a private certificate authority |

## Flag changes

```python
# All changes. flag_key is None when any flag may have changed.
provider.add_flag_change_listener(lambda event: print(event.flag_key))

# One flag. The returned function stops listening.
unsubscribe = provider.add_flag_change_listener(on_change, flag_key="dark-mode")
unsubscribe()

provider.get_sse_status()
provider.reconnect_sse()
```

Call `provider.shutdown()` when your application stops.

See the [documentation](https://docs.yipada.dev/docs/sdks/python) for bulk evaluation, FastAPI and Django.

## Demo

```bash
pip install -e .
python examples/demo.py <api-key> <base-url>
```

## Contributing

See [CONTRIBUTING.md](https://github.com/yipada/yipada/blob/main/CONTRIBUTING.md). To run the tests, in `sdks/python`:

```bash
python -m venv .venv && . .venv/bin/activate
pip install -e ".[dev]"
pytest
```

## License

Apache License 2.0, see [LICENSE](LICENSE).
