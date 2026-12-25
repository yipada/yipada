// Sample application demonstrating Yipada integration with real-time SSE support.
//
// Run this demo with:
//
//	go run main.go <api-key> <base-url>
//
// Or set the YIPADA_BASE_URL environment variable:
//
//	YIPADA_BASE_URL=https://yipada.example.com go run main.go <api-key>
package main

import (
	"fmt"
	"os"
	"strings"
	"time"

	"github.com/open-feature/go-sdk/openfeature"

	yipada "yipada.dev/go"
)

func main() {
	if len(os.Args) < 2 {
		fmt.Fprintln(os.Stderr, "Usage: go run main.go <api-key> <base-url>")
		fmt.Fprintln(os.Stderr, "       Or set YIPADA_BASE_URL environment variable")
		os.Exit(1)
	}

	apiKey := os.Args[1]

	// Get base URL from command line or environment variable
	baseURL := ""
	if len(os.Args) >= 3 {
		baseURL = os.Args[2]
	} else if envURL := os.Getenv("YIPADA_BASE_URL"); envURL != "" {
		baseURL = envURL
	}

	fmt.Println("Yipada Go SDK Demo")
	fmt.Println("======================")
	fmt.Println()

	fmt.Printf("Server: %s\n", baseURL)
	provider, err := yipada.NewProvider(apiKey, yipada.WithBaseURL(baseURL))
	if err != nil {
		fmt.Fprintf(os.Stderr, "Failed to create provider: %v\n", err)
		os.Exit(1)
	}

	if err := openfeature.SetProviderAndWait(provider); err != nil {
		fmt.Fprintf(os.Stderr, "Failed to connect to Yipada: %v\n", err)
		os.Exit(1)
	}
	defer openfeature.Shutdown()

	fmt.Printf("Connected! SSE Status: %s\n", provider.GetSseStatus())

	// Create evaluation context with user information
	context := openfeature.FlattenedContext{
		"targetingKey": "user-123",
		"email":        "user@example.com",
		"plan":         "premium",
		"country":      "SE",
	}

	// Add a listener for flag changes - re-evaluate and show new value
	provider.AddFlagChangeListener(func(event yipada.FlagChangeEvent) {
		flagKey := event.FlagKey
		if flagKey == "" {
			flagKey = "all flags"
		}
		fmt.Printf("\n*** Flag changed: %s ***\n", flagKey)

		if event.FlagKey != "" {
			// Re-evaluate the specific flag that changed
			eval := provider.EvaluateFlag(event.FlagKey, context)
			if eval != nil {
				printFlag(*eval)
			}
		} else {
			// Bulk invalidation - re-evaluate all flags
			printAllFlags(provider, context)
		}
		fmt.Println()
	})

	fmt.Println("\nEvaluating flags for user: user-123")
	fmt.Println("Context: email=user@example.com, plan=premium, country=SE")
	fmt.Println()

	printAllFlags(provider, context)

	// Keep the application running to demonstrate real-time updates
	fmt.Println("\n--- Listening for real-time flag updates (Ctrl+C to exit) ---")
	fmt.Println("Change a flag in the Yipada dashboard to see it here!")
	fmt.Println()

	// Keep running for 5 minutes to demonstrate real-time updates
	time.Sleep(5 * time.Minute)

	fmt.Println("\nDemo complete!")
}

func printAllFlags(provider *yipada.Provider, context openfeature.FlattenedContext) {
	flags := provider.EvaluateAllFlags(context)

	if len(flags) == 0 {
		fmt.Println("No flags found.")
		return
	}

	fmt.Printf("Flags (%d):\n", len(flags))
	fmt.Println(strings.Repeat("-", 60))

	for _, flag := range flags {
		printFlag(flag)
	}
}

func printFlag(flag yipada.FlagEvaluation) {
	variantStr := ""
	if flag.Variant != "" {
		variantStr = ", variant=" + flag.Variant
	}
	fmt.Printf("  %-30s (%s) = %s\n", flag.Key, flag.ValueType, flag.GetValueAsString())
	fmt.Printf("    └─ reason=%s%s\n", flag.Reason, variantStr)
}
