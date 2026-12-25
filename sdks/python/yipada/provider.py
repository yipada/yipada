"""Yipada OpenFeature provider with real-time SSE support."""

import json
import logging
import platform
import re
import threading
from importlib.metadata import version, PackageNotFoundError
from typing import Any, Callable, Dict, List, Optional, Union
from urllib.parse import quote

import httpx
from openfeature.evaluation_context import EvaluationContext
from openfeature.exception import (
    ErrorCode,
    FlagNotFoundError,
    GeneralError,
    OpenFeatureError,
    ParseError,
    TypeMismatchError,
)
from openfeature.flag_evaluation import FlagResolutionDetails, Reason
from openfeature.event import ProviderEventDetails
from openfeature.provider import AbstractProvider, Metadata

from yipada.sse_client import SseClient, ConnectionStatus
from yipada.types import FlagChangeEvent, FlagEvaluation

logger = logging.getLogger(__name__)


def _get_sdk_version() -> str:
    """Get SDK version from installed package metadata."""
    try:
        return version("yipada-sdk")
    except PackageNotFoundError:
        return "dev"


SDK_VERSION = _get_sdk_version()


def _normalize_base_url(base_url: Optional[str]) -> str:
    """Check the server URL and remove trailing slashes.

    There is no default, because every Yipada server is self-hosted.
    """
    url = (base_url or "").strip()
    if not url:
        raise ValueError(
            "base_url is required. Set it to the URL of your Yipada server, "
            "for example 'https://yipada.example.com'."
        )
    if not re.match(r"https?://[^/]", url, re.IGNORECASE):
        raise ValueError(f"base_url must start with http:// or https://, got '{url}'.")
    return url.rstrip("/")


class YipadaProvider(AbstractProvider):
    """Yipada OpenFeature provider with real-time SSE support.

    Evaluates flags over the OpenFeature Remote Evaluation Protocol (OFREP) and
    listens for flag changes over Server-Sent Events (SSE).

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
        >>> dark_mode = client.get_boolean_value("dark-mode", False)
    """

    def __init__(
        self,
        api_key: str,
        base_url: str,
        enable_realtime: bool = True,
        http_client: Optional[httpx.Client] = None,
    ):
        """Create a new YipadaProvider.

        Args:
            api_key: The environment API key (required).
            base_url: The URL of your Yipada server (required).
            enable_realtime: Enable SSE for real-time flag updates.
            http_client: Custom HTTP client, for example to trust a private
                certificate authority (optional). Its timeout does not apply to
                the SSE connection.

        Raises:
            ValueError: If api_key or base_url is missing, or base_url is not a URL.
        """
        if not api_key:
            raise ValueError("api_key is required")

        self._base_url = _normalize_base_url(base_url)
        self._api_key = api_key
        self._enable_realtime = enable_realtime
        self._http_client = http_client or httpx.Client()
        self._owns_http_client = http_client is None

        self._flag_change_listeners: List[Callable[[FlagChangeEvent], None]] = []
        self._key_flag_change_listeners: Dict[str, List[Callable[[FlagChangeEvent], None]]] = {}
        self._listener_lock = threading.Lock()
        self._sse_client: Optional[SseClient] = None
        self._initialized = False

    def _get_telemetry_sdk_header(self) -> str:
        """Get SDK telemetry header value."""
        return f"python/{SDK_VERSION}"

    def _get_telemetry_runtime_header(self) -> str:
        """Get runtime telemetry header value."""
        return f"python/{platform.python_version()}"

    def _get_telemetry_os_header(self) -> str:
        """Get OS telemetry header value."""
        os_name = platform.system().lower()
        arch = platform.machine().lower()

        # Normalize OS name
        if os_name == "darwin":
            os_name = "darwin"
        elif os_name == "windows":
            os_name = "windows"
        elif os_name == "linux":
            os_name = "linux"

        # Normalize architecture
        if arch in ("x86_64", "amd64"):
            arch = "amd64"
        elif arch in ("aarch64", "arm64"):
            arch = "arm64"

        return f"{os_name}/{arch}"

    def _get_telemetry_features_header(self) -> str:
        """Get features telemetry header value."""
        return f"sse={str(self._enable_realtime).lower()}"

    def _get_headers(self) -> Dict[str, str]:
        """Get headers for HTTP requests."""
        return {
            "X-API-Key": self._api_key,
            "X-Yipada-SDK": self._get_telemetry_sdk_header(),
            "X-Yipada-Runtime": self._get_telemetry_runtime_header(),
            "X-Yipada-OS": self._get_telemetry_os_header(),
            "X-Yipada-Features": self._get_telemetry_features_header(),
        }

    def get_metadata(self) -> Metadata:
        """Get provider metadata."""
        return Metadata(name="yipada")

    def initialize(self, evaluation_context: EvaluationContext) -> None:
        """Initialize the provider.

        Validates the API key and starts SSE connection if real-time is enabled.

        Args:
            evaluation_context: The evaluation context.

        Raises:
            OpenFeatureError: If initialization fails.
        """
        # Validate API key first
        self._validate_api_key()

        # Start SSE connection for real-time updates
        if self._enable_realtime:
            self._start_sse_connection()

        self._initialized = True
        logger.info(f"Yipada provider initialized (realtime={self._enable_realtime})")

    def _validate_api_key(self) -> None:
        """Validate the API key by making a bulk evaluation request.

        Raises:
            OpenFeatureError: If the API key is invalid or server error.
        """
        url = f"{self._base_url}/ofrep/v1/evaluate/flags"
        headers = {
            "Content-Type": "application/json",
            **self._get_headers(),
        }
        body = {"context": {"targetingKey": "_init_"}}

        try:
            response = self._http_client.post(url, headers=headers, json=body)

            if response.status_code in (401, 403):
                raise OpenFeatureError(
                    ErrorCode.PROVIDER_NOT_READY,
                    "Invalid API key",
                )

            if not response.is_success and response.status_code != 404:
                raise OpenFeatureError(
                    ErrorCode.GENERAL,
                    f"Failed to connect to Yipada: {response.status_code}",
                )
        except httpx.HTTPError as e:
            raise OpenFeatureError(
                ErrorCode.GENERAL,
                f"Failed to connect to Yipada: {e}",
            )

    def shutdown(self) -> None:
        """Shutdown the provider."""
        if self._sse_client:
            self._sse_client.close()
            self._sse_client = None

        if self._owns_http_client:
            self._http_client.close()

        self._initialized = False
        logger.info("Yipada provider shut down")

    def _start_sse_connection(self) -> None:
        """Start the SSE connection for real-time updates."""
        telemetry_headers = self._get_telemetry_headers_dict()
        self._sse_client = SseClient(
            base_url=self._base_url,
            api_key=self._api_key,
            on_flag_change=self._handle_flag_change,
            on_status_change=self._handle_status_change,
            telemetry_headers=telemetry_headers,
            http_client=None if self._owns_http_client else self._http_client,
        )
        self._sse_client.connect()

    def _get_telemetry_headers_dict(self) -> dict[str, str]:
        """Get telemetry headers as a dictionary."""
        return {
            "X-Yipada-SDK": self._get_telemetry_sdk_header(),
            "X-Yipada-Runtime": self._get_telemetry_runtime_header(),
            "X-Yipada-OS": self._get_telemetry_os_header(),
            "X-Yipada-Features": self._get_telemetry_features_header(),
        }

    def _handle_flag_change(self, event: FlagChangeEvent) -> None:
        """Handle a flag change event from SSE.

        Evaluations always ask the server, so there is nothing to refresh here.
        """
        # Emit OpenFeature configuration changed event
        if event.flag_key is not None:
            self.emit_provider_configuration_changed(
                ProviderEventDetails(flags_changed=[event.flag_key])
            )
        else:
            self.emit_provider_configuration_changed(ProviderEventDetails())

        # Notify global listeners
        for listener in self._flag_change_listeners:
            try:
                listener(event)
            except Exception as e:
                logger.error(f"Error in flag change listener: {e}")

        # Notify key-specific listeners
        with self._listener_lock:
            if event.flag_key is not None:
                # Targeted change — fire only matching key listeners
                listeners = self._key_flag_change_listeners.get(event.flag_key, [])
                listeners = list(listeners)  # snapshot
            else:
                # Bulk invalidation — fire ALL key-specific listeners
                listeners = []
                for key_listeners in self._key_flag_change_listeners.values():
                    listeners.extend(key_listeners)

        for listener in listeners:
            try:
                listener(event)
            except Exception as e:
                logger.error(f"Error in flag change listener: {e}")

    def _handle_status_change(self, status: ConnectionStatus) -> None:
        """Handle SSE connection status change."""
        if status == ConnectionStatus.ERROR:
            logger.warning("SSE connection error, will reconnect")
        elif status == ConnectionStatus.CONNECTED:
            logger.info("SSE connected")

    def add_flag_change_listener(
        self,
        listener: Callable[[FlagChangeEvent], None],
        *,
        flag_key: Optional[str] = None,
    ) -> Callable[[], None]:
        """Add a listener for flag change events.

        Args:
            listener: The callback to invoke on flag changes.
            flag_key: If provided, the listener only fires for changes to this
                specific flag key (and on bulk invalidations with null flag_key).

        Returns:
            A callable that removes the listener when called.
        """
        if flag_key is not None:
            with self._listener_lock:
                if flag_key not in self._key_flag_change_listeners:
                    self._key_flag_change_listeners[flag_key] = []
                self._key_flag_change_listeners[flag_key].append(listener)

            def unsubscribe() -> None:
                with self._listener_lock:
                    listeners = self._key_flag_change_listeners.get(flag_key)
                    if listeners and listener in listeners:
                        listeners.remove(listener)
                        if not listeners:
                            del self._key_flag_change_listeners[flag_key]

            return unsubscribe
        else:
            self._flag_change_listeners.append(listener)

            def unsubscribe() -> None:
                if listener in self._flag_change_listeners:
                    self._flag_change_listeners.remove(listener)

            return unsubscribe

    def remove_flag_change_listener(
        self,
        listener: Callable[[FlagChangeEvent], None],
        *,
        flag_key: Optional[str] = None,
    ) -> None:
        """Remove a flag change listener.

        Args:
            listener: The listener to remove.
            flag_key: If provided, removes from the key-specific listener list.
        """
        if flag_key is not None:
            with self._listener_lock:
                listeners = self._key_flag_change_listeners.get(flag_key)
                if listeners and listener in listeners:
                    listeners.remove(listener)
                    if not listeners:
                        del self._key_flag_change_listeners[flag_key]
        else:
            if listener in self._flag_change_listeners:
                self._flag_change_listeners.remove(listener)

    def get_sse_status(self) -> ConnectionStatus:
        """Get SSE connection status."""
        if self._sse_client:
            return self._sse_client.get_status()
        return ConnectionStatus.DISCONNECTED

    def reconnect_sse(self) -> None:
        """Force reconnect SSE connection."""
        if self._enable_realtime and self._sse_client:
            self._sse_client.close()
            self._start_sse_connection()

    # ===============================
    # Flag Resolution Methods
    # ===============================

    def _resolve(
        self,
        flag_key: str,
        default_value: Any,
        evaluation_context: Optional[EvaluationContext],
        convert: Callable[[Any], Any],
    ) -> FlagResolutionDetails[Any]:
        """Evaluate a flag on the server.

        Args:
            convert: Returns the value as the requested type, or None if it has
                another type.
        """
        try:
            response = self._http_client.post(
                f"{self._base_url}/ofrep/v1/evaluate/flags/{quote(flag_key, safe='')}",
                headers=self._get_headers(),
                json={"context": self._transform_context(evaluation_context)},
            )
        except httpx.HTTPError as e:
            raise GeneralError(f"Failed to evaluate flag '{flag_key}': {e}") from e

        if response.status_code == 404:
            raise FlagNotFoundError(f"Flag '{flag_key}' not found")
        if response.status_code == 400:
            raise self._bad_request_error(flag_key, response)
        if not response.is_success:
            raise GeneralError(
                f"Failed to evaluate flag '{flag_key}': HTTP {response.status_code}"
            )

        try:
            data = response.json()
        except ValueError as e:
            raise ParseError(f"Invalid response for flag '{flag_key}'") from e
        if not isinstance(data, dict):
            raise ParseError(f"Invalid response for flag '{flag_key}'")

        # The server leaves out the value of a disabled flag, so the default in the code is used
        value = data.get("value")
        converted = default_value if value is None else convert(value)
        if value is not None and converted is None:
            raise TypeMismatchError(f"Flag '{flag_key}' has another type")

        reason = data.get("reason")
        return FlagResolutionDetails(
            value=converted,
            reason=Reason.__members__.get(reason, reason),
            variant=data.get("variant"),
            flag_metadata=data.get("metadata") or {},
        )

    @staticmethod
    def _bad_request_error(flag_key: str, response: httpx.Response) -> OpenFeatureError:
        try:
            code = ErrorCode(response.json()["errorCode"])
        except (ValueError, KeyError, TypeError):
            code = ErrorCode.INVALID_CONTEXT
        return OpenFeatureError(code, f"Invalid request for flag '{flag_key}'")

    def resolve_boolean_details(
        self,
        flag_key: str,
        default_value: bool,
        evaluation_context: Optional[EvaluationContext] = None,
    ) -> FlagResolutionDetails[bool]:
        """Resolve a boolean flag."""
        return self._resolve(
            flag_key,
            default_value,
            evaluation_context,
            lambda v: v if isinstance(v, bool) else None,
        )

    def resolve_string_details(
        self,
        flag_key: str,
        default_value: str,
        evaluation_context: Optional[EvaluationContext] = None,
    ) -> FlagResolutionDetails[str]:
        """Resolve a string flag."""
        return self._resolve(
            flag_key,
            default_value,
            evaluation_context,
            lambda v: v if isinstance(v, str) else None,
        )

    def resolve_integer_details(
        self,
        flag_key: str,
        default_value: int,
        evaluation_context: Optional[EvaluationContext] = None,
    ) -> FlagResolutionDetails[int]:
        """Resolve an integer flag."""
        return self._resolve(
            flag_key,
            default_value,
            evaluation_context,
            lambda v: v if isinstance(v, int) and not isinstance(v, bool) else None,
        )

    def resolve_float_details(
        self,
        flag_key: str,
        default_value: float,
        evaluation_context: Optional[EvaluationContext] = None,
    ) -> FlagResolutionDetails[float]:
        """Resolve a float flag."""
        return self._resolve(
            flag_key,
            default_value,
            evaluation_context,
            # A decimal such as 3.0 can arrive as 3
            lambda v: float(v) if isinstance(v, (int, float)) and not isinstance(v, bool) else None,
        )

    def resolve_object_details(
        self,
        flag_key: str,
        default_value: Union[Dict, List],
        evaluation_context: Optional[EvaluationContext] = None,
    ) -> FlagResolutionDetails[Union[Dict, List]]:
        """Resolve an object flag."""
        return self._resolve(
            flag_key,
            default_value,
            evaluation_context,
            lambda v: v if isinstance(v, (dict, list)) else None,
        )

    # ===============================
    # Bulk Flag Evaluation
    # ===============================

    def _transform_context(
        self, context: Optional[EvaluationContext]
    ) -> Dict[str, Any]:
        """Transform OpenFeature context to OFREP context format."""
        if not context:
            return {}

        result: Dict[str, Any] = {}

        if context.targeting_key:
            result["targetingKey"] = context.targeting_key

        # Copy all context attributes
        if context.attributes:
            for key, value in context.attributes.items():
                if key != "targetingKey":
                    result[key] = value

        return result

    def _infer_type(self, value: Any) -> str:
        """Infer the type of a value."""
        if value is None:
            return "null"
        if isinstance(value, bool):
            return "boolean"
        if isinstance(value, int):
            return "integer"
        if isinstance(value, float):
            return "number"
        if isinstance(value, str):
            return "string"
        if isinstance(value, list):
            return "array"
        if isinstance(value, dict):
            return "object"
        return "unknown"

    def _get_flag_type(self, flag: Dict[str, Any]) -> str:
        """Get flag type from metadata or infer from value."""
        # Prefer metadata.flagType if available
        metadata = flag.get("metadata", {})
        if metadata and "flagType" in metadata:
            meta_type = metadata["flagType"]
            if meta_type == "boolean":
                return "boolean"
            if meta_type == "string":
                return "string"
            if meta_type == "integer":
                return "integer"
            if meta_type == "decimal":
                return "number"

        # Fall back to inferring from value
        return self._infer_type(flag.get("value"))

    def evaluate_all_flags(
        self, context: Optional[EvaluationContext] = None
    ) -> List[FlagEvaluation]:
        """Evaluate all flags for the given context.

        Returns a list of all flag evaluations with their keys, values, types, and reasons.

        Args:
            context: The evaluation context.

        Returns:
            List of flag evaluations.
        """
        results: List[FlagEvaluation] = []

        try:
            url = f"{self._base_url}/ofrep/v1/evaluate/flags"
            headers = {
                "Content-Type": "application/json",
                **self._get_headers(),
            }
            body = {"context": self._transform_context(context)}

            response = self._http_client.post(url, headers=headers, json=body)

            if not response.is_success:
                logger.error(f"Failed to evaluate all flags: {response.status_code}")
                return results

            data = response.json()
            flags = data.get("flags", [])

            for flag in flags:
                key = flag.get("key")
                if key:
                    results.append(
                        FlagEvaluation(
                            key=key,
                            value=flag.get("value"),
                            value_type=self._get_flag_type(flag),
                            reason=flag.get("reason"),
                            variant=flag.get("variant"),
                        )
                    )

        except Exception as e:
            logger.error(f"Error evaluating all flags: {e}")

        return results

    def evaluate_flag(
        self, flag_key: str, context: Optional[EvaluationContext] = None
    ) -> Optional[FlagEvaluation]:
        """Evaluate a single flag and return its evaluation result.

        Note: This method makes direct HTTP calls for demo purposes.
        For standard flag evaluation, use the OpenFeature client methods.

        Args:
            flag_key: The flag key to evaluate.
            context: The evaluation context.

        Returns:
            The flag evaluation, or None if the flag doesn't exist.
        """
        try:
            url = f"{self._base_url}/ofrep/v1/evaluate/flags/{quote(flag_key, safe='')}"
            headers = {
                "Content-Type": "application/json",
                **self._get_headers(),
            }
            body = {"context": self._transform_context(context)}

            response = self._http_client.post(url, headers=headers, json=body)

            if not response.is_success:
                return None

            data = response.json()

            return FlagEvaluation(
                key=data.get("key", flag_key),
                value=data.get("value"),
                value_type=self._get_flag_type(data),
                reason=data.get("reason"),
                variant=data.get("variant"),
            )

        except Exception as e:
            logger.error(f"Error evaluating flag '{flag_key}': {e}")
            return None
