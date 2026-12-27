#!/usr/bin/env bash
# Signs in to the running example as both users, and checks what they get. CI runs this.
# It needs a new example: it creates the organization that the README has you create.
set -euo pipefail
yipada=http://yipada.localhost:3001
cookies=$(mktemp -d)
trap 'rm -rf "${cookies:?}"' EXIT
curl=(curl -sS --max-time 20)

fail() { echo "FAILED: $1" >&2; exit 1; }
expect() { [ "$2" = "$3" ] || fail "$1: got '$3', expected '$2'"; echo "ok: $1"; }

# Goes through Keycloak's sign-in form like a browser, and prints an access token for Yipada
sign_in() {
  local jar="$cookies/$1" headers="$cookies/$1.headers" form action keycloak_cookies landed
  form=$("${curl[@]}" -L -D "$headers" -c "$jar" -b "$jar" "$yipada/api/v1/auth/oidc/login")
  action=$(grep -o 'action="[^"]*"' <<<"$form" | head -1 | cut -d'"' -f2 | sed 's/&amp;/\&/g')
  [ -n "$action" ] || fail "Keycloak showed no sign-in form for $1"
  # Keycloak's cookies are "Secure". Browsers accept those from *.localhost over HTTP, but curl doesn't.
  keycloak_cookies=$(tr -d '\r' < "$headers" | sed -nE 's/^set-cookie: ((AUTH_|KC_)[^;]*).*/\1/Ip' | paste -sd ';' -)
  landed=$("${curl[@]}" -L -o /dev/null -w '%{url_effective}' -c "$jar" -b "$jar" -H "Cookie: $keycloak_cookies" \
    --data-urlencode "username=$1" --data-urlencode "password=$2" "$action")
  [ "$landed" = "$yipada/auth/callback" ] || fail "Signing in as $1 ended at $landed"
  "${curl[@]}" -f -X POST -c "$jar" -b "$jar" "$yipada/api/v1/auth/refresh" | jq -re .accessToken
}

api() { # token, method, path, [body]
  "${curl[@]}" -f -X "$2" -H "Authorization: Bearer $1" -H 'Content-Type: application/json' ${4:+-d "$4"} "$yipada/api/v1$3"
}

alice=$(sign_in alice alice)
expect "Alice is a system administrator" true "$(api "$alice" GET /auth/me | jq .isSystemAdmin)"

api "$alice" POST /orgs '{"name":"Example"}' > /dev/null
org=$(api "$alice" GET /orgs | jq '.[] | select(.name == "Example" or .data.name == "Example") | .id')
api "$alice" POST "/orgs/$org/groups" '{"name":"Developers"}' > /dev/null

bob=$(sign_in bob bob)
expect "Bob is not a system administrator" false "$(api "$bob" GET /auth/me | jq .isSystemAdmin)"
expect "Bob is in the default group" Developers \
  "$(api "$alice" GET "/orgs/$org/members" | jq -r '.items[] | select(.email == "bob@example.com") | [.groups[].name] | join(",")')"
