// Package yipada provides an OpenFeature provider for Yipada with
// real-time SSE support.
//
// This package wraps the OFREP provider for flag evaluation and adds
// real-time updates via Server-Sent Events (SSE).
//
// Example:
//
//	provider, err := yipada.NewProvider(
//	    "your-api-key",
//	    yipada.WithBaseURL("https://yipada.example.com"),
//	)
//	if err != nil {
//	    log.Fatal(err)
//	}
//	if err := openfeature.SetProviderAndWait(provider); err != nil {
//	    log.Fatal(err)
//	}
//	defer openfeature.Shutdown()
//
//	client := openfeature.NewClient("my-app")
//
//	darkMode, _ := client.BooleanValue(ctx, "dark-mode", false, openfeature.EvaluationContext{})
package yipada

import (
	"bytes"
	"context"
	"encoding/json"
	"errors"
	"fmt"
	"io"
	"log"
	"net/http"
	"net/url"
	"runtime"
	"runtime/debug"
	"strings"
	"sync"
	"time"

	"github.com/open-feature/go-sdk-contrib/providers/ofrep"
	"github.com/open-feature/go-sdk/openfeature"
)

const (
	modulePath            = "yipada.dev/go"
	defaultRequestTimeout = 10 * time.Second
)

var sdkVersion = getVersion()

func getVersion() string {
	if info, ok := debug.ReadBuildInfo(); ok {
		// Check dependencies for when this module is imported
		for _, dep := range info.Deps {
			if dep.Path == modulePath {
				return strings.TrimPrefix(dep.Version, "v")
			}
		}
		// Check main module for when running from the module itself
		if info.Main.Path == modulePath &&
			info.Main.Version != "" && info.Main.Version != "(devel)" {
			return strings.TrimPrefix(info.Main.Version, "v")
		}
	}
	return "dev"
}

// Provider is an OpenFeature provider for Yipada with
// real-time SSE support.
type Provider struct {
	baseURL        string
	apiKey         string
	enableRealtime bool
	httpClient     *http.Client

	ofrepProvider          *ofrep.Provider
	flagChangeListeners    map[int]FlagChangeHandler
	keyFlagChangeListeners map[string]map[int]FlagChangeHandler
	nextListenerID         int
	sseClient              *SseClient
	initialized            bool
	eventChan              chan openfeature.Event
	mu                     sync.RWMutex
	initMu                 sync.Mutex
}

// NewProvider creates a new Provider with the given API key.
// WithBaseURL is required. Returns an error if the API key or the base URL is
// missing, or if the base URL is not an http(s) URL.
func NewProvider(apiKey string, opts ...Option) (*Provider, error) {
	if apiKey == "" {
		return nil, errors.New("apiKey is required")
	}

	p := &Provider{
		apiKey:                 apiKey,
		enableRealtime:         true,
		httpClient:             &http.Client{Timeout: defaultRequestTimeout},
		flagChangeListeners:    make(map[int]FlagChangeHandler),
		keyFlagChangeListeners: make(map[string]map[int]FlagChangeHandler),
		eventChan:              make(chan openfeature.Event, 5),
	}

	for _, opt := range opts {
		opt(p)
	}

	baseURL, err := normalizeBaseURL(p.baseURL)
	if err != nil {
		return nil, err
	}
	p.baseURL = baseURL
	if p.httpClient == nil {
		p.httpClient = &http.Client{Timeout: defaultRequestTimeout}
	}

	// Create underlying OFREP provider for flag evaluation
	ofrepOpts := []ofrep.Option{
		ofrep.WithClient(p.httpClient),
		ofrep.WithHeader("X-API-Key", p.apiKey),
		ofrep.WithHeader("X-Yipada-SDK", p.getTelemetrySdkHeader()),
		ofrep.WithHeader("X-Yipada-Runtime", p.getTelemetryRuntimeHeader()),
		ofrep.WithHeader("X-Yipada-OS", p.getTelemetryOsHeader()),
		ofrep.WithHeader("X-Yipada-Features", p.getTelemetryFeaturesHeader()),
	}

	// Note: OFREP provider automatically appends /ofrep/v1 to the baseUrl
	p.ofrepProvider = ofrep.NewProvider(
		p.baseURL,
		ofrepOpts...,
	)

	return p, nil
}

func normalizeBaseURL(baseURL string) (string, error) {
	baseURL = strings.TrimSpace(baseURL)
	if baseURL == "" {
		return "", errors.New("base URL is required: use WithBaseURL with the URL of your Yipada server, " +
			"for example https://yipada.example.com")
	}
	parsed, err := url.Parse(baseURL)
	if err != nil || (parsed.Scheme != "http" && parsed.Scheme != "https") || parsed.Host == "" {
		return "", fmt.Errorf("base URL must start with http:// or https://, got %q", baseURL)
	}
	return strings.TrimRight(baseURL, "/"), nil
}

func (p *Provider) getTelemetrySdkHeader() string {
	return "go/" + sdkVersion
}

func (p *Provider) getTelemetryRuntimeHeader() string {
	return "go/" + runtime.Version()[2:] // Strip "go" prefix from go1.21.0
}

func (p *Provider) getTelemetryOsHeader() string {
	return runtime.GOOS + "/" + runtime.GOARCH
}

func (p *Provider) getTelemetryFeaturesHeader() string {
	if p.enableRealtime {
		return "sse=true"
	}
	return "sse=false"
}

func (p *Provider) setTelemetryHeaders(req *http.Request) {
	req.Header.Set("X-Yipada-SDK", p.getTelemetrySdkHeader())
	req.Header.Set("X-Yipada-Runtime", p.getTelemetryRuntimeHeader())
	req.Header.Set("X-Yipada-OS", p.getTelemetryOsHeader())
	req.Header.Set("X-Yipada-Features", p.getTelemetryFeaturesHeader())
}

// Option is a functional option for configuring the provider.
type Option func(*Provider)

// WithBaseURL sets the URL of your Yipada server (required).
// There is no default, because every Yipada server is self-hosted.
func WithBaseURL(baseURL string) Option {
	return func(p *Provider) {
		p.baseURL = baseURL
	}
}

// WithRealtime enables or disables real-time SSE updates.
func WithRealtime(enabled bool) Option {
	return func(p *Provider) {
		p.enableRealtime = enabled
	}
}

// WithHTTPClient sets a custom HTTP client, for example to trust a private
// certificate authority. Its timeout does not apply to the SSE connection.
func WithHTTPClient(client *http.Client) Option {
	return func(p *Provider) {
		p.httpClient = client
	}
}

// Metadata returns the provider metadata.
func (p *Provider) Metadata() openfeature.Metadata {
	return openfeature.Metadata{
		Name: "yipada",
	}
}

// Init initializes the provider. Validates the API key and starts SSE connection
// if real-time is enabled.
func (p *Provider) Init(evaluationContext openfeature.EvaluationContext) error {
	p.initMu.Lock()
	defer p.initMu.Unlock()

	// Prevent double initialization (OpenFeature may call Init multiple times)
	p.mu.Lock()
	if p.initialized {
		p.mu.Unlock()
		return nil
	}
	p.mu.Unlock()

	// Validate API key first
	if err := p.validateAPIKey(); err != nil {
		return err
	}

	// Start SSE connection for real-time updates
	if p.enableRealtime {
		p.startSseConnection()
	}

	p.mu.Lock()
	p.initialized = true
	p.mu.Unlock()

	log.Printf("[Yipada] Provider initialized (realtime=%v)", p.enableRealtime)
	return nil
}

func (p *Provider) validateAPIKey() error {
	endpoint := p.baseURL + "/ofrep/v1/evaluate/flags"

	body := map[string]interface{}{
		"context": map[string]string{
			"targetingKey": "_init_",
		},
	}
	bodyBytes, _ := json.Marshal(body)

	req, err := http.NewRequest("POST", endpoint, bytes.NewReader(bodyBytes))
	if err != nil {
		return err
	}

	req.Header.Set("Content-Type", "application/json")
	req.Header.Set("X-API-Key", p.apiKey)
	p.setTelemetryHeaders(req)

	resp, err := p.httpClient.Do(req)
	if err != nil {
		return fmt.Errorf("failed to connect to Yipada: %w", err)
	}
	defer resp.Body.Close()

	if resp.StatusCode == 401 || resp.StatusCode == 403 {
		return errors.New("invalid API key")
	}

	if resp.StatusCode >= 500 {
		return fmt.Errorf("failed to connect to Yipada: %d", resp.StatusCode)
	}

	return nil
}

// Shutdown shuts down the provider and closes all connections.
func (p *Provider) Shutdown() {
	p.mu.Lock()
	client := p.sseClient
	p.sseClient = nil
	p.initialized = false
	p.mu.Unlock()

	if client != nil {
		client.Close()
	}

	log.Println("[Yipada] Provider shut down")
}

func (p *Provider) startSseConnection() {
	client := NewSseClient(p.baseURL, p.apiKey, p.getTelemetryHeaders(), p.handleFlagChange, nil)

	// Same transport as the other requests, but a stream must not time out
	httpClient := *p.httpClient
	httpClient.Timeout = 0
	client.httpClient = &httpClient

	p.mu.Lock()
	previous := p.sseClient
	p.sseClient = client
	p.mu.Unlock()

	if previous != nil {
		previous.Close()
	}
	client.Connect()
}

func (p *Provider) getTelemetryHeaders() map[string]string {
	return map[string]string{
		"X-Yipada-SDK":      p.getTelemetrySdkHeader(),
		"X-Yipada-Runtime":  p.getTelemetryRuntimeHeader(),
		"X-Yipada-OS":       p.getTelemetryOsHeader(),
		"X-Yipada-Features": p.getTelemetryFeaturesHeader(),
	}
}

// EventChannel returns the channel for OpenFeature provider events.
// Implements the openfeature.EventHandler interface.
func (p *Provider) EventChannel() <-chan openfeature.Event {
	return p.eventChan
}

func (p *Provider) handleFlagChange(event FlagChangeEvent) {
	// Emit OpenFeature ProviderConfigChange event
	ofEvent := openfeature.Event{
		ProviderName:         "yipada",
		EventType:            openfeature.ProviderConfigChange,
		ProviderEventDetails: openfeature.ProviderEventDetails{},
	}
	if event.FlagKey != "" {
		ofEvent.FlagChanges = []string{event.FlagKey}
	}
	select {
	case p.eventChan <- ofEvent:
	default:
		log.Println("[Yipada] Event channel full, dropping config change event")
	}

	// Snapshot global listeners
	p.mu.RLock()
	globalListeners := make([]FlagChangeHandler, 0, len(p.flagChangeListeners))
	for _, listener := range p.flagChangeListeners {
		globalListeners = append(globalListeners, listener)
	}

	// Snapshot key-specific listeners
	var keyListeners []FlagChangeHandler
	if event.FlagKey != "" {
		// Targeted change — fire only matching key listeners
		if listeners, ok := p.keyFlagChangeListeners[event.FlagKey]; ok {
			keyListeners = make([]FlagChangeHandler, 0, len(listeners))
			for _, listener := range listeners {
				keyListeners = append(keyListeners, listener)
			}
		}
	} else {
		// Bulk invalidation — fire ALL key-specific listeners
		for _, listeners := range p.keyFlagChangeListeners {
			for _, listener := range listeners {
				keyListeners = append(keyListeners, listener)
			}
		}
	}
	p.mu.RUnlock()

	// Fire global listeners
	for _, listener := range globalListeners {
		func() {
			defer func() {
				if r := recover(); r != nil {
					log.Printf("[Yipada] Error in flag change listener: %v", r)
				}
			}()
			listener(event)
		}()
	}

	// Fire key-specific listeners
	for _, listener := range keyListeners {
		func() {
			defer func() {
				if r := recover(); r != nil {
					log.Printf("[Yipada] Error in flag change listener: %v", r)
				}
			}()
			listener(event)
		}()
	}
}

// AddFlagChangeListener adds a listener for all flag change events.
// Returns a CancelFunc that removes the listener when called.
func (p *Provider) AddFlagChangeListener(handler FlagChangeHandler) CancelFunc {
	p.mu.Lock()
	id := p.nextListenerID
	p.nextListenerID++
	p.flagChangeListeners[id] = handler
	p.mu.Unlock()

	return func() {
		p.mu.Lock()
		defer p.mu.Unlock()
		delete(p.flagChangeListeners, id)
	}
}

// AddFlagKeyChangeListener adds a listener for changes to a specific flag key.
// The listener fires on targeted changes matching the key AND on bulk
// invalidations (events with empty FlagKey).
// Returns a CancelFunc that removes the listener when called.
func (p *Provider) AddFlagKeyChangeListener(flagKey string, handler FlagChangeHandler) CancelFunc {
	p.mu.Lock()
	id := p.nextListenerID
	p.nextListenerID++
	if _, ok := p.keyFlagChangeListeners[flagKey]; !ok {
		p.keyFlagChangeListeners[flagKey] = make(map[int]FlagChangeHandler)
	}
	p.keyFlagChangeListeners[flagKey][id] = handler
	p.mu.Unlock()

	return func() {
		p.mu.Lock()
		defer p.mu.Unlock()
		if listeners, ok := p.keyFlagChangeListeners[flagKey]; ok {
			delete(listeners, id)
			if len(listeners) == 0 {
				delete(p.keyFlagChangeListeners, flagKey)
			}
		}
	}
}

// GetSseStatus returns the current SSE connection status.
func (p *Provider) GetSseStatus() ConnectionStatus {
	if client := p.currentSseClient(); client != nil {
		return client.GetStatus()
	}
	return StatusDisconnected
}

// ReconnectSse forces a reconnection of the SSE client.
func (p *Provider) ReconnectSse() {
	if p.currentSseClient() != nil {
		p.startSseConnection()
	}
}

func (p *Provider) currentSseClient() *SseClient {
	p.mu.RLock()
	defer p.mu.RUnlock()
	return p.sseClient
}

// ===============================
// Flag Resolution Methods - Delegated to OFREP Provider
// ===============================

// Hooks returns any hooks the provider implements.
func (p *Provider) Hooks() []openfeature.Hook {
	return p.ofrepProvider.Hooks()
}

// BooleanEvaluation evaluates a boolean flag.
func (p *Provider) BooleanEvaluation(
	ctx context.Context,
	flag string,
	defaultValue bool,
	evalCtx openfeature.FlattenedContext,
) openfeature.BoolResolutionDetail {
	return p.ofrepProvider.BooleanEvaluation(ctx, flag, defaultValue, evalCtx)
}

// StringEvaluation evaluates a string flag.
func (p *Provider) StringEvaluation(
	ctx context.Context,
	flag string,
	defaultValue string,
	evalCtx openfeature.FlattenedContext,
) openfeature.StringResolutionDetail {
	return p.ofrepProvider.StringEvaluation(ctx, flag, defaultValue, evalCtx)
}

// FloatEvaluation evaluates a float flag.
func (p *Provider) FloatEvaluation(
	ctx context.Context,
	flag string,
	defaultValue float64,
	evalCtx openfeature.FlattenedContext,
) openfeature.FloatResolutionDetail {
	return p.ofrepProvider.FloatEvaluation(ctx, flag, defaultValue, evalCtx)
}

// IntEvaluation evaluates an integer flag.
func (p *Provider) IntEvaluation(
	ctx context.Context,
	flag string,
	defaultValue int64,
	evalCtx openfeature.FlattenedContext,
) openfeature.IntResolutionDetail {
	return p.ofrepProvider.IntEvaluation(ctx, flag, defaultValue, evalCtx)
}

// ObjectEvaluation evaluates an object flag.
func (p *Provider) ObjectEvaluation(
	ctx context.Context,
	flag string,
	defaultValue interface{},
	evalCtx openfeature.FlattenedContext,
) openfeature.InterfaceResolutionDetail {
	return p.ofrepProvider.ObjectEvaluation(ctx, flag, defaultValue, evalCtx)
}

// ===============================
// Bulk Flag Evaluation
// ===============================

func transformContext(evalCtx openfeature.FlattenedContext) map[string]interface{} {
	result := make(map[string]interface{})

	for k, v := range evalCtx {
		result[k] = v
	}

	return result
}

func inferType(value interface{}) string {
	if value == nil {
		return "null"
	}
	switch value.(type) {
	case bool:
		return "boolean"
	case int, int64:
		return "integer"
	case float64:
		return "number"
	case string:
		return "string"
	case []interface{}:
		return "array"
	case map[string]interface{}:
		return "object"
	default:
		return "unknown"
	}
}

func getFlagType(data map[string]interface{}) string {
	if metadata, ok := data["metadata"].(map[string]interface{}); ok {
		if flagType, ok := metadata["flagType"].(string); ok {
			switch flagType {
			case "boolean":
				return "boolean"
			case "string":
				return "string"
			case "integer":
				return "integer"
			case "decimal":
				return "number"
			}
		}
	}
	return inferType(data["value"])
}

func getString(data map[string]interface{}, key, defaultValue string) string {
	if v, ok := data[key].(string); ok {
		return v
	}
	return defaultValue
}

func isSuccess(statusCode int) bool {
	return statusCode >= 200 && statusCode < 300
}

// EvaluateAllFlags evaluates all flags for the given context.
// Returns a list of all flag evaluations with their keys, values, types, and reasons.
func (p *Provider) EvaluateAllFlags(evalCtx openfeature.FlattenedContext) []FlagEvaluation {
	results := make([]FlagEvaluation, 0)

	endpoint := p.baseURL + "/ofrep/v1/evaluate/flags"

	body := map[string]interface{}{
		"context": transformContext(evalCtx),
	}
	bodyBytes, _ := json.Marshal(body)

	req, err := http.NewRequest("POST", endpoint, bytes.NewReader(bodyBytes))
	if err != nil {
		log.Printf("[Yipada] Error evaluating all flags: %v", err)
		return results
	}

	req.Header.Set("Content-Type", "application/json")
	req.Header.Set("X-API-Key", p.apiKey)
	p.setTelemetryHeaders(req)

	resp, err := p.httpClient.Do(req)
	if err != nil {
		log.Printf("[Yipada] Error evaluating all flags: %v", err)
		return results
	}
	defer resp.Body.Close()

	if !isSuccess(resp.StatusCode) {
		log.Printf("[Yipada] Failed to evaluate all flags: %d", resp.StatusCode)
		return results
	}

	respBody, err := io.ReadAll(resp.Body)
	if err != nil {
		log.Printf("[Yipada] Error reading response: %v", err)
		return results
	}

	var data map[string]interface{}
	if err := json.Unmarshal(respBody, &data); err != nil {
		log.Printf("[Yipada] Error parsing response: %v", err)
		return results
	}

	if flags, ok := data["flags"].([]interface{}); ok {
		for _, f := range flags {
			if flag, ok := f.(map[string]interface{}); ok {
				if key, ok := flag["key"].(string); ok {
					results = append(results, FlagEvaluation{
						Key:       key,
						Value:     flag["value"],
						ValueType: getFlagType(flag),
						Reason:    getString(flag, "reason", ""),
						Variant:   getString(flag, "variant", ""),
					})
				}
			}
		}
	}

	return results
}

// EvaluateFlag evaluates a single flag and returns its evaluation result.
// Returns nil if the flag doesn't exist.
//
// For standard flag evaluation, use the OpenFeature client methods.
func (p *Provider) EvaluateFlag(flagKey string, evalCtx openfeature.FlattenedContext) *FlagEvaluation {
	endpoint := p.baseURL + "/ofrep/v1/evaluate/flags/" + url.PathEscape(flagKey)

	body := map[string]interface{}{
		"context": transformContext(evalCtx),
	}
	bodyBytes, _ := json.Marshal(body)

	req, err := http.NewRequest("POST", endpoint, bytes.NewReader(bodyBytes))
	if err != nil {
		log.Printf("[Yipada] Error evaluating flag '%s': %v", flagKey, err)
		return nil
	}

	req.Header.Set("Content-Type", "application/json")
	req.Header.Set("X-API-Key", p.apiKey)
	p.setTelemetryHeaders(req)

	resp, err := p.httpClient.Do(req)
	if err != nil {
		log.Printf("[Yipada] Error evaluating flag '%s': %v", flagKey, err)
		return nil
	}
	defer resp.Body.Close()

	if resp.StatusCode == 404 {
		return nil
	}

	if !isSuccess(resp.StatusCode) {
		log.Printf("[Yipada] Failed to evaluate flag '%s': %d", flagKey, resp.StatusCode)
		return nil
	}

	respBody, err := io.ReadAll(resp.Body)
	if err != nil {
		log.Printf("[Yipada] Error reading response: %v", err)
		return nil
	}

	var data map[string]interface{}
	if err := json.Unmarshal(respBody, &data); err != nil {
		log.Printf("[Yipada] Error parsing response: %v", err)
		return nil
	}

	return &FlagEvaluation{
		Key:       getString(data, "key", flagKey),
		Value:     data["value"],
		ValueType: getFlagType(data),
		Reason:    getString(data, "reason", ""),
		Variant:   getString(data, "variant", ""),
	}
}
