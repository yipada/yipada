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

## Examples

The full reference is at http://localhost:8080/docs when the server is running, and in [api-spec/admin-api.yml](../../../api-spec/admin-api.yml). These examples use the `token` from above.

```bash
api=http://localhost:8080/api/v1
auth="Authorization: Bearer $token"
json="Content-Type: application/json"

# Create an organization, you become its administrator
curl "$api/orgs" -H "$auth" -H "$json" -d '{"name":"Acme"}'

# Create a project with an environment
curl "$api/orgs/1/projects" -H "$auth" -H "$json" -d '{
  "name": "Web shop",
  "color": "#3B82F6",
  "flagKeyStyle": "Kebab",
  "environments": [{"name": "Development", "color": "#10B981", "sortOrder": 0}]
}'

# List the environments
curl "$api/orgs/1/projects/1/environments" -H "$auth"

# Create a flag
curl "$api/orgs/1/projects/1/flags" -H "$auth" -H "$json" -d '{
  "key": "new-checkout",
  "name": "New checkout",
  "flagValueType": "Boolean"
}'

# Turn it on in one environment, for one user
curl -X PUT "$api/orgs/1/projects/1/flags/1/environments/1/rules" -H "$auth" -H "$json" -d '{
  "enabled": true,
  "defaultValue": "false",
  "matchRules": [{
    "condition": {"MatchConditions": {"conditions": [{"key": "email", "value": "ann@example.com", "matchType": "Equals"}]}},
    "flagValue": "true"
  }]
}'

# Get the API key that applications use to evaluate flags
curl "$api/orgs/1/projects/1/environments/1/api-keys" -H "$auth"
```
