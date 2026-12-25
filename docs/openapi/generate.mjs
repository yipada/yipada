#!/usr/bin/env node

/**
 * Script to generate API reference documentation from OpenAPI specs.
 *
 * Usage: node openapi/generate.mjs
 *
 * Generates documentation from:
 * - ../api-spec/admin-api.yml -> Admin API documentation
 * - ../api-spec/flag-api.yml -> Flag Evaluation API documentation
 */

import { generateFiles } from 'fumadocs-openapi';
import { createOpenAPI } from 'fumadocs-openapi/server';
import { rimraf } from 'rimraf';
import { join, dirname } from 'path';
import { fileURLToPath } from 'url';
import { writeFile, readdir, stat } from 'fs/promises';

const __dirname = dirname(fileURLToPath(import.meta.url));
const rootDir = join(__dirname, '..');

/**
 * Create meta.json files for navigation
 */
async function createMetaFiles(flagDir) {
  // Flag Evaluation API meta
  await writeFile(
    join(flagDir, 'meta.json'),
    JSON.stringify({
      title: 'Flag Evaluation API',
      pages: ['...'],
    }, null, 2)
  );

  // Create meta for each flag subfolder
  const flagFolders = await readdir(flagDir);
  for (const folder of flagFolders) {
    const folderPath = join(flagDir, folder);
    const folderStat = await stat(folderPath);
    if (!folderStat.isDirectory()) continue;

    const title = folder
      .replace(/--/g, ' ')
      .replace(/-/g, ' ')
      .replace(/\b\w/g, c => c.toUpperCase())
      .replace(/a p i/gi, 'API')
      .replace(/o f r e p/gi, 'OFREP');

    await writeFile(
      join(folderPath, 'meta.json'),
      JSON.stringify({ title, pages: ['...'] }, null, 2)
    );
  }
}

async function generate() {
  // Output directly to flag/ folder (no intermediate 'generated' folder)
  const outputDir = './content/docs/api-reference/flag';
  const absoluteOutputDir = join(rootDir, 'content', 'docs', 'api-reference', 'flag');

  // Clean previous generated files
  await rimraf(absoluteOutputDir);

  console.log('Generating API reference documentation...');

  // Generate Flag API docs - use relative path for document reference
  console.log('  - Flag API...');
  const flagOpenAPI = createOpenAPI({
    // The ID ends up in the generated pages, so don't use the file path as the ID
    input: { 'flag-api': join(rootDir, '../api-spec/flag-api.yml') },
  });
  await generateFiles({
    input: flagOpenAPI,
    output: outputDir,
    per: 'operation',
  });

  // Create navigation meta files
  console.log('  - Creating navigation...');
  await createMetaFiles(absoluteOutputDir);

  console.log('API reference documentation generated successfully!');
}

generate().catch((err) => {
  console.error('Failed to generate API reference:', err);
  process.exit(1);
});
