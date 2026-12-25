"""A server with a certificate that only the custom client trusts."""

import ssl
import time

import httpx
import pytest
import trustme
from openfeature.evaluation_context import EvaluationContext
from pytest_httpserver import HTTPServer
from werkzeug import Response

from yipada import YipadaProvider
from yipada.types import ConnectionStatus


@pytest.fixture
def ca():
    return trustme.CA()


@pytest.fixture
def server(ca):
    context = ssl.SSLContext(ssl.PROTOCOL_TLS_SERVER)
    ca.issue_cert("localhost").configure_cert(context)
    with HTTPServer(host="localhost", ssl_context=context, threaded=True) as server:
        server.expect_request("/ofrep/v1/evaluate/flags").respond_with_json({"flags": []})
        server.expect_request("/ofrep/v1/evaluate/flags/flag").respond_with_json(
            {"key": "flag", "value": True, "reason": "DEFAULT", "variant": "default"}
        )
        yield server


def test_is_used_for_evaluation_and_live_updates(ca, server):
    connections = []

    def stream(request):
        connections.append(request)

        def events():
            yield "event: flag-updated\ndata: {\"flagKey\": \"flag\", \"timestamp\": \"t\"}\n\n"
            time.sleep(1.2)
            yield "event: flag-updated\ndata: {\"flagKey\": \"late\", \"timestamp\": \"t\"}\n\n"
            time.sleep(0.5)

        return Response(events(), mimetype="text/event-stream")

    server.expect_request("/api/v1/flags/events").respond_with_handler(stream)

    trust = ssl.create_default_context()
    ca.configure_trust(trust)
    with httpx.Client(verify=trust, timeout=0.7) as client:
        provider = YipadaProvider(
            api_key="test-key", base_url=server.url_for(""), http_client=client
        )
        changed = []
        provider.add_flag_change_listener(lambda event: changed.append(event.flag_key))
        provider.initialize(EvaluationContext())
        try:
            assert provider.resolve_boolean_details("flag", False).value is True

            # The second event comes after the client's timeout, which must not end the stream
            deadline = time.monotonic() + 5
            while "late" not in changed and time.monotonic() < deadline:
                time.sleep(0.02)
            assert changed == ["flag", "late"]
            assert len(connections) == 1
            assert provider.get_sse_status() == ConnectionStatus.CONNECTED
        finally:
            provider.shutdown()

        assert not client.is_closed
        assert client.post(server.url_for("/ofrep/v1/evaluate/flags")).status_code == 200
