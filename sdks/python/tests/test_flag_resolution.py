"""Evaluation of a single flag over OFREP."""

import pytest
from openfeature.evaluation_context import EvaluationContext
from openfeature.exception import ErrorCode, OpenFeatureError
from openfeature.flag_evaluation import Reason

from yipada import YipadaProvider

URL = "/ofrep/v1/evaluate/flags/flag"


@pytest.fixture
def provider(httpserver):
    provider = YipadaProvider(
        api_key="test-key", base_url=httpserver.url_for(""), enable_realtime=False
    )
    yield provider
    provider.shutdown()


def respond(httpserver, value):
    httpserver.expect_request(URL).respond_with_json(
        {
            "key": "flag",
            "value": value,
            "reason": "TARGETING_MATCH",
            "variant": "rule-0",
            "metadata": {"flagType": "decimal"},
        }
    )


@pytest.mark.parametrize(
    "method, value, default",
    [
        ("boolean", True, False),
        ("string", "blue", "red"),
        ("integer", 42, 0),
        ("float", 0.25, 0.0),
        ("float", 3, 0.0),
        ("object", {"columns": 2}, {}),
        ("object", ["a"], []),
    ],
)
def test_returns_every_type(httpserver, provider, method, value, default):
    respond(httpserver, value)

    result = getattr(provider, f"resolve_{method}_details")("flag", default)

    assert result.value == value
    assert type(result.value) is type(default)
    assert result.reason == Reason.TARGETING_MATCH
    assert result.variant == "rule-0"
    assert result.flag_metadata == {"flagType": "decimal"}


@pytest.mark.parametrize(
    "method, value, default",
    [("boolean", "true", False), ("integer", True, 0), ("integer", 1.5, 0), ("float", True, 0.0), ("string", 1, "")],
)
def test_another_type_is_a_type_mismatch(httpserver, provider, method, value, default):
    respond(httpserver, value)

    with pytest.raises(OpenFeatureError) as error:
        getattr(provider, f"resolve_{method}_details")("flag", default)

    assert error.value.error_code == ErrorCode.TYPE_MISMATCH


@pytest.mark.parametrize(
    "status, body, code",
    [
        (404, "", ErrorCode.FLAG_NOT_FOUND),
        (400, "", ErrorCode.INVALID_CONTEXT),
        (400, '{"errorCode": "TARGETING_KEY_MISSING"}', ErrorCode.TARGETING_KEY_MISSING),
        (401, "", ErrorCode.GENERAL),
        (500, "", ErrorCode.GENERAL),
        (200, "not json", ErrorCode.PARSE_ERROR),
        (200, "[]", ErrorCode.PARSE_ERROR),
    ],
)
def test_failed_request_raises(httpserver, provider, status, body, code):
    httpserver.expect_request(URL).respond_with_data(body, status=status)

    with pytest.raises(OpenFeatureError) as error:
        provider.resolve_string_details("flag", "default")

    assert error.value.error_code == code


def test_unreachable_server_raises():
    provider = YipadaProvider(api_key="k", base_url="http://localhost:1", enable_realtime=False)

    with pytest.raises(OpenFeatureError) as error:
        provider.resolve_string_details("flag", "default")

    assert error.value.error_code == ErrorCode.GENERAL


def test_sends_the_context_and_escapes_the_key(httpserver, provider):
    httpserver.expect_request("/ofrep/v1/evaluate/flags/a/b").respond_with_json({"value": True})

    provider.resolve_boolean_details(
        "a/b", False, EvaluationContext("user-1", {"plan": "premium"})
    )

    request = httpserver.log[0][0]
    assert request.environ["REQUEST_URI"].endswith("/flags/a%2Fb")
    assert request.headers["X-API-Key"] == "test-key"
    assert request.json == {"context": {"targetingKey": "user-1", "plan": "premium"}}
