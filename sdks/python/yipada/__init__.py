"""
Yipada SDK with real-time SSE support for OpenFeature.

This SDK wraps OFREP-compatible flag evaluation and tells you about
flag changes over Server-Sent Events (SSE). When flags change
in your Yipada dashboard, connected clients receive updates
in real-time.

Example:
    >>> from yipada import YipadaProvider
    >>> from openfeature import api
    >>>
    >>> provider = YipadaProvider(
    ...     api_key="your-api-key",
    ...     base_url="https://yipada.example.com",
    ... )
    >>>
    >>> api.set_provider_and_wait(provider)
    >>> client = api.get_client()
    >>>
    >>> # Flags automatically update when changed in dashboard
    >>> dark_mode = client.get_boolean_value("dark-mode", False)
"""

from importlib.metadata import version, PackageNotFoundError

from yipada.provider import YipadaProvider
from yipada.sse_client import SseClient, ConnectionStatus
from yipada.types import (
    FlagChangeEvent,
    FlagUpdatedEvent,
    ConfigUpdatedEvent,
    FlagEvaluation,
)

__all__ = [
    "YipadaProvider",
    "SseClient",
    "ConnectionStatus",
    "FlagChangeEvent",
    "FlagUpdatedEvent",
    "ConfigUpdatedEvent",
    "FlagEvaluation",
]


def _get_version() -> str:
    """Get version from installed package metadata."""
    try:
        return version("yipada-sdk")
    except PackageNotFoundError:
        return "dev"


__version__ = _get_version()
