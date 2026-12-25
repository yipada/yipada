import { execSync } from 'child_process';

/**
 * Run a SQL query against the local e2e database and return the trimmed output.
 */
function query(sql: string): string {
  return execSync(
    `psql -h localhost -p 5432 -U yipada -d yipada -t -A -c "${sql}"`,
    {
      env: { ...process.env, PGPASSWORD: 'yipada' },
      encoding: 'utf-8',
    },
  ).trim();
}

/**
 * Fetch the most recent email confirmation token for a given email address.
 */
export function getEmailConfirmationToken(email: string): string {
  const token = query(
    `SELECT token FROM email_confirmation_tokens WHERE email = '${email}' ORDER BY created_at DESC LIMIT 1`,
  );
  if (!token) {
    throw new Error(
      `No email confirmation token found for ${email}. Was a verification email requested?`,
    );
  }
  return token;
}

/**
 * Get the Administrators group ID for an organization.
 */
export function getAdminGroupId(orgId: number): number {
  const result = query(
    `SELECT id FROM groups WHERE organization_id = ${orgId} AND name = 'Administrators' LIMIT 1`,
  );
  if (!result) {
    throw new Error(
      `No Administrators group found for org ${orgId}. Was the org created?`,
    );
  }
  return parseInt(result, 10);
}

/**
 * Mark a user's email as unverified, as for an SSO user whose identity
 * provider did not confirm the address.
 */
export function unverifyUserEmail(email: string): void {
  query(`UPDATE users SET email_verified = false WHERE email = '${email}'`);
}
