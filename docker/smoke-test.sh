#!/usr/bin/env bash
# Checks a running Yipada: the dashboard, and that both servers answer through it
set -euo pipefail
url=${1:-http://localhost:3000}

status() { curl -s -o /dev/null -w '%{http_code}' "$@"; }
expect() { echo "$1: got $3, expected $2"; [ "$2" = "$3" ]; }

expect "Dashboard" 200 "$(status "$url/")"
expect "Admin server" 200 "$(status "$url/api/v1/setup/status")"
expect "Flag server" 401 "$(status -X POST -H 'X-API-Key: wrong' -H 'Content-Type: application/json' -d '{"context":{}}' "$url/ofrep/v1/evaluate/flags")"
