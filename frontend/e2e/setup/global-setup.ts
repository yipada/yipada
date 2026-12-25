import { execSync } from 'child_process';
import path from 'path';
import { fileURLToPath } from 'url';

const __dirname = path.dirname(fileURLToPath(import.meta.url));

async function checkService(url: string, name: string): Promise<void> {
  const maxRetries = 3;
  for (let i = 0; i < maxRetries; i++) {
    try {
      const res = await fetch(url);
      if (res.ok) return;
    } catch {
      // retry
    }
    if (i < maxRetries - 1) {
      await new Promise((r) => setTimeout(r, 1000));
    }
  }
  throw new Error(
    `${name} is not reachable at ${url}. ` +
      `Make sure the full stack is running:\n` +
      `  1. cd local_dev && docker compose up -d\n` +
      `  2. cd backend && sbt admin-server/run\n` +
      `  3. cd frontend && npm run dev`,
  );
}

export default async function globalSetup() {
  // Check that backend and frontend are running
  await checkService('http://localhost:8080/ready', 'Backend');
  await checkService('http://localhost:5173', 'Frontend');

  // Reset database to a clean state
  const sqlFile = path.resolve(__dirname, 'reset-db.sql');
  try {
    execSync(
      `psql -h localhost -p 5432 -U yipada -d yipada -f "${sqlFile}"`,
      {
        env: { ...process.env, PGPASSWORD: 'yipada' },
        stdio: 'pipe',
      },
    );
  } catch (err) {
    const message = err instanceof Error ? err.message : String(err);
    throw new Error(`Failed to reset database: ${message}`, { cause: err });
  }
}
