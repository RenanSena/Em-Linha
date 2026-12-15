#!/usr/bin/env bash
# Pushes one vehicle moving along a fixed route in central Leiria, a position batch every 5 seconds.
# Shows the push integration format (POST /api/v1/ingest/positions, API key in the X-Api-Key header).
#
#   API_URL=http://localhost:8080 API_KEY=<your key> ./scripts/push-positions-example.sh
set -euo pipefail

: "${API_URL:?API_URL is required, e.g. http://localhost:8080}"
: "${API_KEY:?API_KEY is required (the plain key; only its SHA-256 is stored by the server)}"

VEHICLE_REF="${VEHICLE_REF:-demo-bus-1}"
INTERVAL_SECONDS=5

# "lat lon" pairs through central Leiria (Praca Rodrigues Lobo area), looped forever.
COORDINATES=(
  "39.7436 -8.8071"
  "39.7441 -8.8059"
  "39.7447 -8.8047"
  "39.7453 -8.8035"
  "39.7459 -8.8023"
  "39.7452 -8.8014"
  "39.7444 -8.8022"
  "39.7437 -8.8034"
  "39.7432 -8.8048"
  "39.7433 -8.8062"
)

index=0
while true; do
  read -r lat lon <<<"${COORDINATES[index]}"
  now="$(date -u +%Y-%m-%dT%H:%M:%SZ)"
  body="$(cat <<JSON
{
  "positions": [
    {"vehicleRef": "${VEHICLE_REF}", "lat": ${lat}, "lon": ${lon}, "observedAt": "${now}"}
  ]
}
JSON
)"
  # The key goes through stdin (-H @-), so it never appears in the process list. curl's own error (-sS) goes to
  # stderr so the reason for a failure is visible; it never contains the key. A failed request is logged and the
  # loop goes on (curl prints 000 when it cannot connect).
  status="$(printf 'X-Api-Key: %s\n' "${API_KEY}" | curl -sS -o /dev/null -w '%{http_code}' \
    -X POST "${API_URL}/api/v1/ingest/positions" -H "Content-Type: application/json" -H @- \
    --data "${body}")" || status="${status:-000} (curl failed)"
  echo "${now} ${VEHICLE_REF} ${lat},${lon} -> HTTP ${status}"
  index=$(( (index + 1) % ${#COORDINATES[@]} ))
  sleep "${INTERVAL_SECONDS}"
done
