package dev.yipada;

import com.squareup.moshi.JsonAdapter;
import com.squareup.moshi.JsonDataException;
import com.squareup.moshi.JsonEncodingException;
import com.squareup.moshi.Moshi;
import com.squareup.moshi.Types;
import dev.openfeature.sdk.*;
import okhttp3.*;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.lang.reflect.Type;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;
import java.util.function.Function;

/**
 * Yipada OpenFeature provider with real-time SSE support.
 * <p>
 * Evaluates flags over the OpenFeature Remote Evaluation Protocol (OFREP) and
 * listens for flag changes over Server-Sent Events (SSE).
 * </p>
 *
 * <pre>{@code
 * YipadaProvider provider = YipadaProvider.builder("your-api-key")
 *     .baseUrl("https://yipada.example.com")
 *     .build();
 *
 * OpenFeatureAPI.getInstance().setProviderAndWait(provider);
 * Client client = OpenFeatureAPI.getInstance().getClient();
 *
 * boolean darkMode = client.getBooleanValue("dark-mode", false);
 * }</pre>
 */
public class YipadaProvider extends EventProvider {

    private static final Logger log = LoggerFactory.getLogger(YipadaProvider.class);
    private static final MediaType JSON = MediaType.parse("application/json; charset=utf-8");
    private static final String SDK_VERSION = getVersionFromManifest();
    private static final long DEFAULT_POLLING_INTERVAL_MS = 30000;
    private static final int DEFAULT_MAX_SSE_RETRIES = 5;

    private static String getVersionFromManifest() {
        String version = YipadaProvider.class.getPackage().getImplementationVersion();
        return version != null ? version : "dev";
    }

    private final String baseUrl;
    private final String apiKey;
    private final boolean enableRealtime;
    private final OkHttpClient httpClient;
    private final boolean ownsHttpClient;
    private final Moshi moshi;
    private final JsonAdapter<Map<String, Object>> mapAdapter;
    private final CopyOnWriteArrayList<Consumer<FlagChangeEvent>> flagChangeListeners;
    private final ConcurrentHashMap<String, CopyOnWriteArrayList<Consumer<FlagChangeEvent>>> keyFlagChangeListeners;

    // Polling fallback configuration
    private final boolean enablePollingFallback;
    private final long pollingIntervalMs;
    private final int maxSseRetries;
    private final ScheduledExecutorService pollingScheduler;
    private volatile int sseRetryCount = 0;
    private volatile boolean pollingActive = false;
    private ScheduledFuture<?> pollingFuture;

    private SseClient sseClient;
    private volatile ProviderState state = ProviderState.NOT_READY;

    private YipadaProvider(Builder builder) {
        this.baseUrl = normalizeBaseUrl(builder.baseUrl);
        this.apiKey = builder.apiKey;
        this.enableRealtime = builder.enableRealtime;
        this.ownsHttpClient = builder.httpClient == null;
        this.httpClient = builder.httpClient != null ? builder.httpClient : new OkHttpClient();
        this.moshi = new Moshi.Builder().build();
        Type mapType = Types.newParameterizedType(Map.class, String.class, Object.class);
        this.mapAdapter = moshi.adapter(mapType);
        this.flagChangeListeners = new CopyOnWriteArrayList<>();
        this.keyFlagChangeListeners = new ConcurrentHashMap<>();

        // Polling fallback configuration
        this.enablePollingFallback = builder.enablePollingFallback;
        this.pollingIntervalMs = builder.pollingIntervalMs;
        this.maxSseRetries = builder.maxSseRetries;
        this.pollingScheduler = Executors.newSingleThreadScheduledExecutor(r -> {
            Thread t = new Thread(r, "yipada-polling");
            t.setDaemon(true);
            return t;
        });
    }

    private static String normalizeBaseUrl(String baseUrl) {
        String url = baseUrl == null ? "" : baseUrl.trim();
        if (url.isEmpty()) {
            throw new IllegalArgumentException("baseUrl is required. Set it to the URL of your Yipada server, "
                    + "for example https://yipada.example.com");
        }
        if (HttpUrl.parse(url) == null) {
            throw new IllegalArgumentException("baseUrl must start with http:// or https://, got '" + url + "'");
        }
        return url.replaceAll("/+$", "");
    }

    private String getTelemetrySdkHeader() {
        return "java/" + SDK_VERSION;
    }

    private String getTelemetryRuntimeHeader() {
        return "java/" + System.getProperty("java.version", "unknown");
    }

    private String getTelemetryOsHeader() {
        String os = System.getProperty("os.name", "unknown").toLowerCase();
        String arch = System.getProperty("os.arch", "unknown").toLowerCase();

        // Normalize OS name
        if (os.contains("mac") || os.contains("darwin")) {
            os = "darwin";
        } else if (os.contains("win")) {
            os = "windows";
        } else if (os.contains("linux")) {
            os = "linux";
        }

        // Normalize architecture
        if (arch.equals("amd64") || arch.equals("x86_64")) {
            arch = "amd64";
        } else if (arch.equals("aarch64")) {
            arch = "arm64";
        }

        return os + "/" + arch;
    }

    private String getTelemetryFeaturesHeader() {
        return "sse=" + enableRealtime;
    }

    /**
     * Create a new builder for YipadaProvider.
     *
     * @param apiKey The environment API key (required)
     */
    public static Builder builder(String apiKey) {
        return new Builder(apiKey);
    }

    @Override
    public Metadata getMetadata() {
        return () -> "yipada";
    }

    @Override
    public ProviderState getState() {
        return state;
    }

    @Override
    public void initialize(EvaluationContext context) throws Exception {
        state = ProviderState.NOT_READY;

        // Validate API key first
        validateApiKey();

        // Start SSE connection
        if (enableRealtime) {
            startSseConnection();
        }

        state = ProviderState.READY;
        log.info("Yipada provider initialized (realtime={})", enableRealtime);
    }

    /**
     * Validate the API key by making a bulk evaluation request.
     */
    private void validateApiKey() throws IOException {
        RequestBody body = RequestBody.create("{\"context\":{\"targetingKey\":\"_init_\"}}", JSON);
        Request.Builder requestBuilder = new Request.Builder()
                .url(baseUrl + "/ofrep/v1/evaluate/flags")
                .header("Content-Type", "application/json")
                .header("X-API-Key", apiKey)
                .post(body);

        addTelemetryHeaders(requestBuilder);

        try (Response response = httpClient.newCall(requestBuilder.build()).execute()) {
            if (response.code() == 401 || response.code() == 403) {
                state = ProviderState.ERROR;
                throw new IOException("Invalid API key");
            }
            if (!response.isSuccessful() && response.code() != 404) {
                state = ProviderState.ERROR;
                throw new IOException("Failed to connect to Yipada: " + response.code());
            }
        }
    }

    /**
     * Add telemetry headers to the request.
     */
    private void addTelemetryHeaders(Request.Builder requestBuilder) {
        requestBuilder.header("X-Yipada-SDK", getTelemetrySdkHeader());
        requestBuilder.header("X-Yipada-Runtime", getTelemetryRuntimeHeader());
        requestBuilder.header("X-Yipada-OS", getTelemetryOsHeader());
        requestBuilder.header("X-Yipada-Features", getTelemetryFeaturesHeader());
    }

    @Override
    public void shutdown() {
        // Stop polling if active
        stopPolling();
        pollingScheduler.shutdownNow();

        if (sseClient != null) {
            sseClient.close();
            sseClient = null;
        }
        super.shutdown();
        if (ownsHttpClient) {
            // Otherwise idle threads keep the JVM running for up to a minute
            httpClient.dispatcher().executorService().shutdown();
            httpClient.connectionPool().evictAll();
        }
        state = ProviderState.NOT_READY;
        log.info("Yipada provider shut down");
    }

    /**
     * Start polling fallback when SSE fails.
     */
    private void startPollingFallback() {
        if (pollingActive || !enablePollingFallback) {
            return;
        }

        log.info("Starting polling fallback (interval: {}ms)", pollingIntervalMs);
        pollingActive = true;
        pollingFuture = pollingScheduler.scheduleAtFixedRate(
                this::pollFlags,
                pollingIntervalMs,
                pollingIntervalMs,
                TimeUnit.MILLISECONDS
        );
    }

    /**
     * Poll for flag updates.
     */
    private void pollFlags() {
        // We don't know what changed, but this makes applications evaluate their flags again
        log.debug("Polling: checking for flag updates");
        emitProviderConfigurationChanged(ProviderEventDetails.builder().build());
    }

    /**
     * Stop polling fallback.
     */
    private void stopPolling() {
        if (!pollingActive) {
            return;
        }

        pollingActive = false;
        if (pollingFuture != null) {
            pollingFuture.cancel(false);
            pollingFuture = null;
        }
    }

    /**
     * Check if polling fallback is active.
     */
    public boolean isPollingActive() {
        return pollingActive;
    }

    /**
     * Start the SSE connection for real-time updates.
     */
    private void startSseConnection() {
        Map<String, String> telemetryHeaders = getTelemetryHeadersMap();
        sseClient = new SseClient(
                baseUrl,
                apiKey,
                telemetryHeaders,
                this::handleFlagChange,
                status -> {
                    if (status == SseClient.ConnectionStatus.ERROR) {
                        sseRetryCount++;
                        log.warn("SSE connection error (retry {}), provider is stale", sseRetryCount);

                        // Check if we should fall back to polling
                        if (sseRetryCount >= maxSseRetries && enablePollingFallback) {
                            log.warn("SSE failed after {} retries - falling back to polling", sseRetryCount);
                            startPollingFallback();
                        }

                        state = ProviderState.STALE;
                        emitProviderStale(ProviderEventDetails.builder().build());
                    } else if (status == SseClient.ConnectionStatus.CONNECTED) {
                        // SSE connected - reset retry count and stop polling
                        sseRetryCount = 0;

                        if (pollingActive) {
                            log.info("SSE reconnected - stopping polling fallback");
                            stopPolling();
                        }

                        if (state == ProviderState.STALE) {
                            state = ProviderState.READY;
                            emitProviderReady(ProviderEventDetails.builder().build());
                        }
                    }
                },
                httpClient
        );
        sseClient.connect();
    }

    /**
     * Get telemetry headers as a map.
     */
    private Map<String, String> getTelemetryHeadersMap() {
        Map<String, String> headers = new LinkedHashMap<>();
        headers.put("X-Yipada-SDK", getTelemetrySdkHeader());
        headers.put("X-Yipada-Runtime", getTelemetryRuntimeHeader());
        headers.put("X-Yipada-OS", getTelemetryOsHeader());
        headers.put("X-Yipada-Features", getTelemetryFeaturesHeader());
        return headers;
    }

    /**
     * Handle a flag change event from SSE.
     * Emits PROVIDER_CONFIGURATION_CHANGED to trigger re-evaluation.
     */
    private void handleFlagChange(FlagChangeEvent event) {
        // Notify global listeners
        for (Consumer<FlagChangeEvent> listener : flagChangeListeners) {
            try {
                listener.accept(event);
            } catch (Exception e) {
                log.error("Error in flag change listener: {}", e.getMessage());
            }
        }

        // Notify key-specific listeners
        if (event.flagKey() != null) {
            // Targeted change — fire only matching key listeners
            CopyOnWriteArrayList<Consumer<FlagChangeEvent>> listeners = keyFlagChangeListeners.get(event.flagKey());
            if (listeners != null) {
                for (Consumer<FlagChangeEvent> listener : listeners) {
                    try {
                        listener.accept(event);
                    } catch (Exception e) {
                        log.error("Error in flag change listener: {}", e.getMessage());
                    }
                }
            }
        } else {
            // Bulk invalidation — fire ALL key-specific listeners
            for (CopyOnWriteArrayList<Consumer<FlagChangeEvent>> listeners : keyFlagChangeListeners.values()) {
                for (Consumer<FlagChangeEvent> listener : listeners) {
                    try {
                        listener.accept(event);
                    } catch (Exception e) {
                        log.error("Error in flag change listener: {}", e.getMessage());
                    }
                }
            }
        }

        // Emit configuration changed event - OpenFeature clients will re-evaluate flags
        ProviderEventDetails.ProviderEventDetailsBuilder<?, ?> detailsBuilder = ProviderEventDetails.builder();
        if (event.flagKey() != null) {
            detailsBuilder.flagsChanged(List.of(event.flagKey()));
        }
        emitProviderConfigurationChanged(detailsBuilder.build());
    }

    /**
     * Add a listener for all flag change events.
     *
     * @param listener The listener to add.
     * @return A {@link Runnable} that removes the listener when called.
     */
    public Runnable addFlagChangeListener(Consumer<FlagChangeEvent> listener) {
        flagChangeListeners.add(listener);
        return () -> flagChangeListeners.remove(listener);
    }

    /**
     * Add a listener for changes to a specific flag key.
     * The listener fires on targeted changes matching the key AND on bulk invalidations
     * (events with null flagKey).
     *
     * @param flagKey  The flag key to listen for.
     * @param listener The listener to add.
     * @return A {@link Runnable} that removes the listener when called.
     */
    public Runnable addFlagChangeListener(String flagKey, Consumer<FlagChangeEvent> listener) {
        keyFlagChangeListeners.computeIfAbsent(flagKey, k -> new CopyOnWriteArrayList<>()).add(listener);
        return () -> {
            CopyOnWriteArrayList<Consumer<FlagChangeEvent>> listeners = keyFlagChangeListeners.get(flagKey);
            if (listeners != null) {
                listeners.remove(listener);
                if (listeners.isEmpty()) {
                    keyFlagChangeListeners.remove(flagKey, listeners);
                }
            }
        };
    }

    /**
     * Remove a global flag change listener.
     */
    public void removeFlagChangeListener(Consumer<FlagChangeEvent> listener) {
        flagChangeListeners.remove(listener);
    }

    /**
     * Remove a flag-key-specific change listener.
     *
     * @param flagKey  The flag key the listener was registered for.
     * @param listener The listener to remove.
     */
    public void removeFlagChangeListener(String flagKey, Consumer<FlagChangeEvent> listener) {
        CopyOnWriteArrayList<Consumer<FlagChangeEvent>> listeners = keyFlagChangeListeners.get(flagKey);
        if (listeners != null) {
            listeners.remove(listener);
            if (listeners.isEmpty()) {
                keyFlagChangeListeners.remove(flagKey, listeners);
            }
        }
    }

    /**
     * Get SSE connection status.
     */
    public SseClient.ConnectionStatus getSseStatus() {
        return sseClient != null ? sseClient.getStatus() : SseClient.ConnectionStatus.DISCONNECTED;
    }

    /**
     * Force reconnect SSE connection.
     */
    public void reconnectSse() {
        if (enableRealtime && sseClient != null) {
            sseClient.close();
            startSseConnection();
        }
    }

    // ===============================
    // Flag Resolution Methods
    // ===============================

    @Override
    public ProviderEvaluation<Boolean> getBooleanEvaluation(String key, Boolean defaultValue,
                                                            EvaluationContext ctx) {
        return resolve(key, defaultValue, ctx, value -> value instanceof Boolean b ? b : null);
    }

    @Override
    public ProviderEvaluation<String> getStringEvaluation(String key, String defaultValue,
                                                          EvaluationContext ctx) {
        return resolve(key, defaultValue, ctx, value -> value instanceof String s ? s : null);
    }

    @Override
    public ProviderEvaluation<Integer> getIntegerEvaluation(String key, Integer defaultValue,
                                                            EvaluationContext ctx) {
        return resolve(key, defaultValue, ctx, value -> toInteger(value));
    }

    @Override
    public ProviderEvaluation<Double> getDoubleEvaluation(String key, Double defaultValue,
                                                          EvaluationContext ctx) {
        return resolve(key, defaultValue, ctx, value -> value instanceof Number n ? n.doubleValue() : null);
    }

    @Override
    public ProviderEvaluation<Value> getObjectEvaluation(String key, Value defaultValue,
                                                         EvaluationContext ctx) {
        return resolve(key, defaultValue, ctx, value -> toValue(value));
    }

    /**
     * Evaluate a flag on the server.
     *
     * @param convert Converts the JSON value to the requested type, or returns null if it has another type
     */
    private <T> ProviderEvaluation<T> resolve(String key, T defaultValue, EvaluationContext ctx,
                                              Function<Object, T> convert) {
        try (Response response = postEvaluation(key, ctx)) {
            if (response.code() == 404) {
                return error(defaultValue, ErrorCode.FLAG_NOT_FOUND, "Flag '" + key + "' not found");
            }
            if (response.code() == 400) {
                return error(defaultValue, ErrorCode.INVALID_CONTEXT, "Invalid context for flag '" + key + "'");
            }
            if (!response.isSuccessful()) {
                return error(defaultValue, ErrorCode.GENERAL,
                        "Failed to evaluate flag '" + key + "': HTTP " + response.code());
            }

            Map<String, Object> result = mapAdapter.fromJson(response.body().string());
            if (result == null) {
                return error(defaultValue, ErrorCode.PARSE_ERROR, "Empty response for flag '" + key + "'");
            }

            // The server leaves out the value of a disabled flag, so the default in the code is used
            Object value = result.get("value");
            T converted = value == null ? defaultValue : convert.apply(value);
            if (value != null && converted == null) {
                return error(defaultValue, ErrorCode.TYPE_MISMATCH, "Flag '" + key + "' has another type");
            }

            ImmutableMetadata.ImmutableMetadataBuilder metadata = ImmutableMetadata.builder();
            String flagType = extractFlagTypeFromMetadata(result);
            if (flagType != null) {
                metadata.addString("flagType", flagType);
            }

            return ProviderEvaluation.<T>builder()
                    .value(converted)
                    .variant(getStringValue(result, "variant"))
                    .reason(getStringValue(result, "reason"))
                    .flagMetadata(metadata.build())
                    .build();
        } catch (JsonDataException | JsonEncodingException e) {
            return error(defaultValue, ErrorCode.PARSE_ERROR, "Invalid response for flag '" + key + "'");
        } catch (Exception e) {
            return error(defaultValue, ErrorCode.GENERAL,
                    "Failed to evaluate flag '" + key + "': " + e.getMessage());
        }
    }

    private static <T> ProviderEvaluation<T> error(T defaultValue, ErrorCode code, String message) {
        return ProviderEvaluation.<T>builder()
                .value(defaultValue)
                .reason(Reason.ERROR.name())
                .errorCode(code)
                .errorMessage(message)
                .build();
    }

    /** Moshi reads every JSON number as a Double. */
    private static Integer toInteger(Object value) {
        return value instanceof Double d && d == d.intValue() ? d.intValue() : null;
    }

    private static Value toValue(Object value) {
        if (value instanceof List<?> list) {
            return new Value(list.stream().map(YipadaProvider::toValue).toList());
        }
        if (value instanceof Map<?, ?> map) {
            Map<String, Value> attributes = new LinkedHashMap<>();
            map.forEach((k, v) -> attributes.put((String) k, toValue(v)));
            return new Value(new ImmutableStructure(attributes));
        }
        if (value instanceof Double d) {
            Integer integer = toInteger(d);
            return integer != null ? new Value(integer) : new Value(d);
        }
        if (value instanceof Boolean b) {
            return new Value(b);
        }
        return value instanceof String s ? new Value(s) : new Value();
    }

    /**
     * Send an evaluation request.
     *
     * @param flagKey The flag to evaluate, or null for all flags
     */
    private Response postEvaluation(String flagKey, EvaluationContext context) throws IOException {
        HttpUrl.Builder url = HttpUrl.get(baseUrl + "/ofrep/v1/evaluate/flags").newBuilder();
        if (flagKey != null) {
            url.addPathSegment(flagKey);
        }

        Map<String, Object> contextMap = context == null ? Map.of() : transformContext(context);
        RequestBody body = RequestBody.create(mapAdapter.toJson(Map.of("context", contextMap)), JSON);

        Request.Builder requestBuilder = new Request.Builder()
                .url(url.build())
                .header("X-API-Key", apiKey)
                .post(body);
        addTelemetryHeaders(requestBuilder);

        return httpClient.newCall(requestBuilder.build()).execute();
    }

    // ===============================
    // Bulk Flag Evaluation
    // ===============================

    /**
     * Evaluate all flags for the given context.
     * Returns a list of all flag evaluations with their keys, values, types, and reasons.
     *
     * @param context The evaluation context
     * @return List of flag evaluations
     */
    public List<FlagEvaluation> evaluateAllFlags(EvaluationContext context) {
        List<FlagEvaluation> results = new ArrayList<>();

        try {
            try (Response response = postEvaluation(null, context)) {
                if (!response.isSuccessful()) {
                    log.error("Failed to evaluate all flags: {}", response.code());
                    return results;
                }

                String responseBody = response.body() != null ? response.body().string() : "{}";
                Map<String, Object> result = mapAdapter.fromJson(responseBody);

                if (result != null) {
                    Object flagsObj = result.get("flags");
                    if (flagsObj instanceof List<?> flags) {
                        for (Object flagObj : flags) {
                            if (flagObj instanceof Map<?, ?> flag) {
                                @SuppressWarnings("unchecked")
                                Map<String, Object> flagMap = (Map<String, Object>) flag;
                                String key = getStringValue(flagMap, "key");
                                Object value = flagMap.get("value");
                                String reason = getStringValue(flagMap, "reason");
                                String variant = getStringValue(flagMap, "variant");
                                String flagType = extractFlagTypeFromMetadata(flagMap);

                                if (key != null) {
                                    results.add(new FlagEvaluation(key, value, reason, variant, flagType));
                                }
                            }
                        }
                    }
                }
            }
        } catch (Exception e) {
            log.error("Error evaluating all flags: {}", e.getMessage());
        }

        return results;
    }

    /**
     * Evaluate a single flag and return its evaluation result.
     *
     * For standard flag evaluation, use the OpenFeature client methods.
     *
     * @param flagKey The flag key to evaluate
     * @param context The evaluation context
     * @return The flag evaluation, or null if the flag doesn't exist
     */
    public FlagEvaluation evaluateFlag(String flagKey, EvaluationContext context) {
        try {
            try (Response response = postEvaluation(flagKey, context)) {
                if (!response.isSuccessful()) {
                    return null;
                }

                String responseBody = response.body() != null ? response.body().string() : "{}";
                Map<String, Object> result = mapAdapter.fromJson(responseBody);

                if (result != null) {
                    String key = getStringValue(result, "key");
                    if (key == null) key = flagKey;
                    Object value = result.get("value");
                    String reason = getStringValue(result, "reason");
                    String variant = getStringValue(result, "variant");
                    String flagType = extractFlagTypeFromMetadata(result);

                    return new FlagEvaluation(key, value, reason, variant, flagType);
                }
            }
        } catch (Exception e) {
            log.error("Error evaluating flag '{}': {}", flagKey, e.getMessage());
        }
        return null;
    }

    /**
     * Safely get a String value from a map.
     */
    private String getStringValue(Map<String, Object> map, String key) {
        Object value = map.get(key);
        return value instanceof String ? (String) value : null;
    }

    /**
     * Extract flagType from metadata if available.
     */
    private String extractFlagTypeFromMetadata(Map<String, Object> flagMap) {
        Object metadataObj = flagMap.get("metadata");
        if (metadataObj instanceof Map<?, ?> metadata) {
            Object flagType = metadata.get("flagType");
            if (flagType instanceof String) {
                return (String) flagType;
            }
        }
        return null;
    }

    /**
     * Transform OpenFeature context to OFREP context format.
     */
    private Map<String, Object> transformContext(EvaluationContext context) {
        Map<String, Object> map = new LinkedHashMap<>();

        if (context.getTargetingKey() != null) {
            map.put("targetingKey", context.getTargetingKey());
        }

        for (Map.Entry<String, Value> entry : context.asMap().entrySet()) {
            String key = entry.getKey();
            if (!"targetingKey".equals(key)) {
                map.put(key, valueToObject(entry.getValue()));
            }
        }

        return map;
    }

    /**
     * Convert an OpenFeature Value to a plain Java object.
     */
    Object valueToObject(Value value) {
        if (value.isBoolean()) {
            return value.asBoolean();
        } else if (value.isString()) {
            return value.asString();
        } else if (value.isNumber()) {
            double number = value.asDouble();
            if (number == (int) number) {
                return (int) number;
            }
            // Written as a whole number, so 1700000000000 isn't sent as 1.7E12
            return number == (long) number && Math.abs(number) < 1L << 53 ? (Object) (long) number : (Object) number;
        } else if (value.isList()) {
            List<Object> list = new ArrayList<>();
            for (Value item : value.asList()) {
                list.add(valueToObject(item));
            }
            return list;
        } else if (value.isStructure()) {
            Map<String, Object> structMap = new LinkedHashMap<>();
            for (Map.Entry<String, Value> entry : value.asStructure().asMap().entrySet()) {
                structMap.put(entry.getKey(), valueToObject(entry.getValue()));
            }
            return structMap;
        } else if (value.isInstant()) {
            return value.asInstant().toString();
        }
        return null;
    }

    /**
     * Builder for YipadaProvider.
     */
    public static class Builder {
        private final String apiKey;
        private String baseUrl;
        private boolean enableRealtime = true;
        private OkHttpClient httpClient;
        private boolean enablePollingFallback = true;
        private long pollingIntervalMs = DEFAULT_POLLING_INTERVAL_MS;
        private int maxSseRetries = DEFAULT_MAX_SSE_RETRIES;

        private Builder(String apiKey) {
            if (apiKey == null || apiKey.isEmpty()) {
                throw new IllegalArgumentException("apiKey is required");
            }
            this.apiKey = apiKey;
        }

        /**
         * Set the URL of your Yipada server (required).
         * There is no default, because every Yipada server is self-hosted.
         */
        public Builder baseUrl(String baseUrl) {
            this.baseUrl = baseUrl;
            return this;
        }

        /**
         * Enable or disable real-time SSE updates.
         * Defaults to true.
         */
        public Builder enableRealtime(boolean enableRealtime) {
            this.enableRealtime = enableRealtime;
            return this;
        }

        /**
         * Set a custom OkHttpClient, for example to trust a private certificate authority.
         * Its read and call timeouts do not apply to the SSE connection.
         */
        public Builder httpClient(OkHttpClient httpClient) {
            this.httpClient = httpClient;
            return this;
        }

        /**
         * Enable or disable polling fallback when SSE fails.
         * Defaults to true.
         */
        public Builder enablePollingFallback(boolean enablePollingFallback) {
            this.enablePollingFallback = enablePollingFallback;
            return this;
        }

        /**
         * Set the polling interval in milliseconds for fallback mode.
         * Defaults to 30000 (30 seconds).
         */
        public Builder pollingIntervalMs(long pollingIntervalMs) {
            this.pollingIntervalMs = pollingIntervalMs;
            return this;
        }

        /**
         * Set the maximum SSE retry attempts before falling back to polling.
         * Defaults to 5.
         */
        public Builder maxSseRetries(int maxSseRetries) {
            this.maxSseRetries = maxSseRetries;
            return this;
        }

        /**
         * Build the provider.
         *
         * @throws IllegalArgumentException if the base URL is missing or is not an http(s) URL
         */
        public YipadaProvider build() {
            return new YipadaProvider(this);
        }
    }
}
