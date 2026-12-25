package dev.yipada;

import dev.openfeature.sdk.ImmutableContext;
import mockwebserver3.Dispatcher;
import mockwebserver3.MockResponse;
import mockwebserver3.MockWebServer;
import mockwebserver3.RecordedRequest;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.tls.HandshakeCertificates;
import okhttp3.tls.HeldCertificate;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * A server with a certificate that only the custom client trusts.
 */
class CustomHttpClientTest {

    private final AtomicInteger sseRequests = new AtomicInteger();
    private MockWebServer server;
    private OkHttpClient httpClient;
    private YipadaProvider provider;

    @BeforeEach
    void setUp() throws Exception {
        HeldCertificate certificate = new HeldCertificate.Builder().addSubjectAlternativeName("localhost").build();
        HandshakeCertificates serverSide = new HandshakeCertificates.Builder().heldCertificate(certificate).build();
        HandshakeCertificates clientSide = new HandshakeCertificates.Builder()
                .addTrustedCertificate(certificate.certificate()).build();

        server = new MockWebServer();
        server.useHttps(serverSide.sslSocketFactory());
        server.setDispatcher(new Dispatcher() {
            @Override
            public MockResponse dispatch(RecordedRequest request) {
                if (request.getUrl().encodedPath().equals("/api/v1/flags/events")) {
                    sseRequests.incrementAndGet();
                    // Stays open for several seconds
                    return new MockResponse.Builder()
                            .addHeader("Content-Type", "text/event-stream")
                            .body("event: heartbeat\ndata: {}\n\n".repeat(50))
                            .throttleBody(27, 100, TimeUnit.MILLISECONDS)
                            .build();
                }
                return new MockResponse.Builder()
                        .body("{\"key\":\"flag\",\"value\":true,\"reason\":\"DEFAULT\",\"variant\":\"default\"}")
                        .build();
            }
        });
        server.start();

        httpClient = new OkHttpClient.Builder()
                .sslSocketFactory(clientSide.sslSocketFactory(), clientSide.trustManager())
                .callTimeout(Duration.ofMillis(700))
                .readTimeout(Duration.ofMillis(700))
                .build();
        provider = YipadaProvider.builder("test-key")
                .baseUrl("https://localhost:" + server.getPort())
                .httpClient(httpClient)
                .build();
    }

    @AfterEach
    void tearDown() {
        provider.shutdown();
        server.close();
    }

    @Test
    void isUsedForEvaluationAndLiveUpdates() throws Exception {
        provider.initialize(new ImmutableContext());

        assertEquals(true, provider.getBooleanEvaluation("flag", false, new ImmutableContext("user")).getValue());

        // Longer than the client's timeouts, which must not end the stream
        Thread.sleep(1500);
        assertEquals(SseClient.ConnectionStatus.CONNECTED, provider.getSseStatus());
        assertEquals(1, sseRequests.get());
    }

    @Test
    void stillWorksAfterReconnectAndShutdown() throws Exception {
        provider.initialize(new ImmutableContext());
        provider.reconnectSse();
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
        while (provider.getSseStatus() != SseClient.ConnectionStatus.CONNECTED && System.nanoTime() < deadline) {
            Thread.sleep(20);
        }
        assertEquals(SseClient.ConnectionStatus.CONNECTED, provider.getSseStatus());

        provider.shutdown();

        try (var response = httpClient.newCall(new Request.Builder().url(server.url("/")).build()).execute()) {
            assertTrue(response.isSuccessful());
        }
    }
}
