package dev.yipada;

import dev.openfeature.sdk.ErrorCode;
import dev.openfeature.sdk.ImmutableContext;
import dev.openfeature.sdk.MutableContext;
import dev.openfeature.sdk.Value;
import mockwebserver3.MockResponse;
import mockwebserver3.MockWebServer;
import mockwebserver3.RecordedRequest;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class FlagResolutionTest {

    private static final ImmutableContext CONTEXT = new ImmutableContext("user-1");

    private MockWebServer server;
    private YipadaProvider provider;

    @BeforeEach
    void setUp() throws Exception {
        server = new MockWebServer();
        server.start();
        provider = provider(server.url("/").toString());
    }

    @AfterEach
    void tearDown() {
        provider.shutdown();
        server.close();
    }

    private static YipadaProvider provider(String baseUrl) {
        return YipadaProvider.builder("test-key").baseUrl(baseUrl).enableRealtime(false).build();
    }

    private void respond(int code, String body) {
        server.enqueue(new MockResponse.Builder().code(code).body(body).build());
    }

    private void respondValue(String json) {
        respond(200, "{\"key\":\"flag\",\"value\":" + json
                + ",\"reason\":\"TARGETING_MATCH\",\"variant\":\"rule-0\",\"metadata\":{\"flagType\":\"boolean\"}}");
    }

    @ParameterizedTest
    @ValueSource(strings = {
        "http://yipada:3000",
        "http://yipada.internal",
        "http://yipada.local",
        "https://flags.corp",
        "http://yipada.default.svc.cluster.local:8081",
        "https://example.com/yipada"
    })
    void acceptsInternalServerAddresses(String url) {
        provider(url).shutdown();
    }

    @Test
    void returnsValueWithDetails() {
        respondValue("true");

        var result = provider.getBooleanEvaluation("flag", false, CONTEXT);

        assertEquals(true, result.getValue());
        assertEquals("TARGETING_MATCH", result.getReason());
        assertEquals("rule-0", result.getVariant());
        assertEquals("boolean", result.getFlagMetadata().getString("flagType"));
        assertNull(result.getErrorCode());
    }

    @Test
    void returnsEveryType() {
        respondValue("\"blue\"");
        assertEquals("blue", provider.getStringEvaluation("flag", "red", CONTEXT).getValue());
        respondValue("42");
        assertEquals(42, provider.getIntegerEvaluation("flag", 0, CONTEXT).getValue());
        respondValue("0.25");
        assertEquals(0.25, provider.getDoubleEvaluation("flag", 0.0, CONTEXT).getValue());
        respondValue("3");
        assertEquals(3.0, provider.getDoubleEvaluation("flag", 0.0, CONTEXT).getValue());
        respondValue("{\"columns\":2,\"ratio\":1.5,\"on\":true,\"tags\":[\"a\",null],\"inner\":{\"x\":\"y\"}}");
        var object = provider.getObjectEvaluation("flag", new Value(), CONTEXT).getValue().asStructure();
        assertEquals(2, object.getValue("columns").asInteger());
        assertEquals(1.5, object.getValue("ratio").asDouble());
        assertEquals(true, object.getValue("on").asBoolean());
        assertEquals("a", object.getValue("tags").asList().get(0).asString());
        assertTrue(object.getValue("tags").asList().get(1).isNull());
        assertEquals("y", object.getValue("inner").asStructure().getValue("x").asString());
    }

    @Test
    void disabledFlagReturnsTheDefaultWithoutAnError() {
        respond(200, "{\"key\":\"flag\",\"reason\":\"DISABLED\",\"metadata\":{\"flagType\":\"boolean\"}}");

        var result = provider.getBooleanEvaluation("flag", true, CONTEXT);

        assertEquals(true, result.getValue());
        assertEquals("DISABLED", result.getReason());
        assertNull(result.getErrorCode());
    }

    @ParameterizedTest
    @CsvSource({
        "404, FLAG_NOT_FOUND", "400, INVALID_CONTEXT", "401, GENERAL", "429, GENERAL", "500, GENERAL", "200, PARSE_ERROR"
    })
    void failedRequestReturnsTheDefault(int status, ErrorCode expected) {
        respond(status, "not json");

        var result = provider.getStringEvaluation("flag", "default", CONTEXT);

        assertEquals("default", result.getValue());
        assertEquals(expected, result.getErrorCode());
    }

    @Test
    void unreachableServerReturnsTheDefault() {
        server.close();

        var result = provider.getStringEvaluation("flag", "default", CONTEXT);

        assertEquals("default", result.getValue());
        assertEquals(ErrorCode.GENERAL, result.getErrorCode());
    }

    @Test
    void anotherTypeReturnsTheDefault() {
        respondValue("\"text\"");
        assertEquals(ErrorCode.TYPE_MISMATCH, provider.getBooleanEvaluation("flag", false, CONTEXT).getErrorCode());
        respondValue("1.5");
        var result = provider.getIntegerEvaluation("flag", 7, CONTEXT);
        assertEquals(ErrorCode.TYPE_MISMATCH, result.getErrorCode());
        assertEquals(7, result.getValue());
    }

    @Test
    void sendsTheContextAndApiKey() throws Exception {
        respondValue("true");

        provider.getBooleanEvaluation("my flag/1", false, new MutableContext("user-1").add("plan", "premium").add("age", 30));

        RecordedRequest request = server.takeRequest();
        assertEquals("/ofrep/v1/evaluate/flags/my%20flag%2F1", request.getUrl().encodedPath());
        assertEquals("test-key", request.getHeaders().get("X-API-Key"));
        String body = request.getBody().utf8();
        assertTrue(body.contains("\"targetingKey\":\"user-1\""), body);
        assertTrue(body.contains("\"plan\":\"premium\"") && body.contains("\"age\":30"), body);
    }
}
