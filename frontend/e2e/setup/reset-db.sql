-- Reset database for e2e tests.
-- Preserves lookup tables (flag_value_types, match_types, actions)
-- and flyway_schema_history.

TRUNCATE TABLE
  audit_log,
  flag_rules_versions,
  email_confirmation_tokens,
  password_reset_tokens,
  device_codes,
  session_invalidations,
  refresh_tokens,
  user_preferences,
  sdk_usage_metrics,
  sdk_sse_connections,
  sdk_telemetry,
  observed_context_keys,
  flag_rule_conditions,
  flag_match_rules,
  flag_variants,
  flag_values,
  feature_flags,
  segment_rules,
  segments,
  api_keys,
  environments,
  projects,
  invitation_groups,
  organization_invitations,
  group_permissions,
  group_members,
  groups,
  organizations,
  system_admins,
  users
RESTART IDENTITY CASCADE;

-- Insert test users.
-- Password hashes are bcrypt of the listed passwords (cost=10).
-- admin123
INSERT INTO users (email, password_hash, first_name, last_name, auth_method, email_verified, created_at, updated_at)
VALUES (
  'e2e-admin@test.com',
  '$2a$10$CGGg/woXzPlhdSnnscKaBOHa8aJ/aXCMrgc7PwSNJgH01qkgVfhbq',
  'E2E',
  'Admin',
  'password',
  true,
  NOW(),
  NOW()
);

-- user123
INSERT INTO users (email, password_hash, first_name, last_name, auth_method, email_verified, created_at, updated_at)
VALUES (
  'e2e-user@test.com',
  '$2a$10$hOfjRBEAP3dY9CH.BfgyiOl71luOsMcdChC1bxBVNWfhoY/hRTeEC',
  'E2E',
  'User',
  'password',
  true,
  NOW(),
  NOW()
);

-- Make the admin user a system admin
INSERT INTO system_admins (user_id, created_at)
VALUES ((SELECT id FROM users WHERE email = 'e2e-admin@test.com'), NOW());
