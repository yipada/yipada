# Yipada Admin API

This is the admin API for Yipada. It is used to manage projects, environments, feature flags, flag rules and API keys.

## Authentication

Authentication uses session tokens issued by the server. Log in with email and password (`AUTH_MODE=simple`) or through your OIDC provider at `/api/v1/auth/oidc/login` (`AUTH_MODE=oidc`), then pass the access token in the `Authorization: Bearer <token>` header. Tokens from the identity provider are not accepted directly.

To get a token for testing:
```bash
token=$(curl -s -X POST http://localhost:8080/api/v1/auth/login \
  -H 'Content-Type: application/json' \
  -d '{"email":"you@example.com","password":"your-password"}' | jq -r '.accessToken')
```

## Sample REST Commands

```bash
# Projects

# Create a project (auto-assigns project:N:admin role to creator)
curl -v http://localhost:8080/api/admin/projects -H "Authorization: Bearer $token" -d '{"key":"p1","name":"Project 1"}'

# Update a project
curl -v -X PUT http://localhost:8080/api/admin/projects/1 -H "Authorization: Bearer $token" -d '{"key":"p1","name":"Project 1"}'

# List all projects
curl -v http://localhost:8080/api/admin/projects -H "Authorization: Bearer $token"

# Environments

# Create an environment
curl -v http://localhost:8080/api/admin/projects/1/environments -H "Authorization: Bearer $token" -d '{"key":"dev","name":"Dev Environment"}'

# Update an environment
curl -v -X PUT http://localhost:8080/api/admin/projects/1/environments/1 -H "Authorization: Bearer $token" -d '{"key":"dev","name":"Dev Environment"}'

# List environments for a project
curl -v http://localhost:8080/api/admin/projects/1/environments -H "Authorization: Bearer $token"

# Feature Flags

# Create a feature flag
curl -v http://localhost:8080/api/admin/projects/1/flags -H "Authorization: Bearer $token" -d '{"key":"flag-1","name":"My first Flag","description": "This is my first feature flag","flagValueType":"String"}'

# Update a feature flag
curl -v -X PUT http://localhost:8080/api/admin/projects/1/flags/1 -H "Authorization: Bearer $token" -d '{"key":"flag-1","name":"Updated Flag"}'

# List feature flags for a project
curl -v http://localhost:8080/api/admin/projects/1/flags -H "Authorization: Bearer $token"

# Flag Rules

# Set flag rules
curl -v -X PUT http://localhost:8080/api/admin/projects/1/flags/1/environments/1/rules -H "Authorization: Bearer $token" -d '{"defaultValue":"some-value","matchRules":[{"key":"id","value":"12345","matchType":"Equals","flagValue":"some-other-value"},{"key":"name","value":"Ann","matchType":"StartsWith","flagValue":"some-third-value"}]}'

# Get flag rules
curl -v http://localhost:8080/api/admin/projects/1/flags/1/environments/1/rules -H "Authorization: Bearer $token"

# API Keys

# Create an API key
curl -v http://localhost:8080/api/admin/projects/1/environments/1/api_keys -H "Authorization: Bearer $token" -d '{"name":"Key 1"}'

# List API keys
curl -v http://localhost:8080/api/admin/projects/1/environments/1/api_keys -H "Authorization: Bearer $token"

# Delete an API key
curl -v -X DELETE http://localhost:8080/api/admin/projects/1/environments/1/api_keys/1 -H "Authorization: Bearer $token"
```
