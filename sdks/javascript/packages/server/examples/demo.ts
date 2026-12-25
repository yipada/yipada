/**
 * Yipada Server Provider Demo
 *
 * Run this demo with:
 *   npx tsx packages/server/examples/demo.ts <your-api-key> <base-url>
 */

import { YipadaServerProvider, type FlagEvaluation, formatValue } from '../src';

const apiKey = process.argv[2];
const baseUrl = process.argv[3] || process.env.YIPADA_BASE_URL;

if (!apiKey || !baseUrl) {
  console.error('Usage: npx tsx packages/server/examples/demo.ts <api-key> <base-url>');
  console.error('       The URL can also be set with YIPADA_BASE_URL');
  process.exit(1);
}

// Evaluation context
const context = {
  targetingKey: 'user-123',
  email: 'user@example.com',
  plan: 'premium',
  country: 'SE',
};

let provider: YipadaServerProvider;

function printFlag(flag: FlagEvaluation) {
  const variant = flag.variant ? `, variant=${flag.variant}` : '';
  console.log(`  ${flag.key.padEnd(30)} (${flag.valueType}) = ${formatValue(flag.value)}`);
  console.log(`    └─ reason=${flag.reason}${variant}`);
}

async function printAllFlags() {
  const flags = await provider.evaluateAllFlags(context);

  if (flags.length === 0) {
    console.log('No flags found.');
    return;
  }

  console.log(`Flags (${flags.length}):`);
  console.log('-'.repeat(60));

  for (const flag of flags) {
    printFlag(flag);
  }
}

async function main() {
  console.log('Yipada Server Provider Demo');
  console.log('===============================\n');

  console.log(`Server: ${baseUrl}`);

  // Create server provider
  provider = new YipadaServerProvider({ apiKey, baseUrl });

  // Subscribe to flag changes
  provider.on('flagChange', async (event) => {
    const flagKey = event.flagKey;
    console.log(`\n*** Flag changed: ${flagKey ?? 'all flags'} ***`);

    if (flagKey) {
      const flag = await provider.evaluateFlag(flagKey, context);
      if (flag) {
        printFlag(flag);
      }
    } else {
      await printAllFlags();
    }
    console.log();
  });

  // Subscribe to connection status changes
  provider.on('connectionStatusChange', (status) => {
    if (status === 'error') {
      console.log('\n[SSE] Connection error - will reconnect...');
    } else if (status === 'connected') {
      console.log('[SSE] Connected');
    }
  });

  // Initialize the provider
  try {
    await provider.initialize();
  } catch (error) {
    console.error(`Failed to connect to Yipada: ${error instanceof Error ? error.message : error}`);
    process.exit(1);
  }

  console.log(`Connected! SSE Status: ${provider.getSseStatus()}`);

  console.log('\nEvaluating flags for user: user-123');
  console.log('Context: email=user@example.com, plan=premium, country=SE\n');

  await printAllFlags();

  console.log('\n--- Listening for real-time flag updates (Ctrl+C to exit) ---');
  console.log('Change a flag in the Yipada dashboard to see it here!\n');

  // Keep running for 5 minutes
  await new Promise((resolve) => setTimeout(resolve, 300000));

  await provider.onClose();
  console.log('\nDemo complete!');
}

main().catch(console.error);
