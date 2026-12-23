#!/usr/bin/env bash
# Kills one of the two servers while orders are flowing, brings it back, and checks the books.
# Everything runs in its own compose project, which is deleted at the end.
set -euo pipefail
cd "$(dirname "$0")/.."

RATE=${RATE:-1200}        # orders per minute
COURIERS=${COURIERS:-600}
SECONDS_OF_ORDERS=${SECONDS_OF_ORDERS:-40}

export WEB_PORT=${WEB_PORT:-8090}
compose() { docker compose -p handoff-crash "$@"; }
sql() { compose exec -T db psql -U handoff -Atc "$1"; }
trap 'compose down -v --timeout 2 >/dev/null 2>&1' EXIT

[[ -n ${SKIP_BUILD:-} ]] || compose build --quiet
compose up -d --wait --no-build db kafka app-1 app-2 web

compose run --rm --no-deps -T sim live --servers http://web:8000 --couriers "$COURIERS" \
  --orders-per-minute "$RATE" --seconds "$SECONDS_OF_ORDERS" --speed 150 --heartbeat-ms 1000 &
sim=$!

sleep $((SECONDS_OF_ORDERS / 3))
echo "Killing app-1 (SIGKILL). Orders placed so far: $(sql 'select count(*) from orders')"
compose kill -s KILL app-1
sleep 10
echo "Starting app-1 again"
compose start app-1

status=0
wait $sim || status=1

# The stats come through Kafka, so give the last events a moment to arrive.
for _ in $(seq 30); do
  [[ $(sql 'select coalesce(sum(delivered), 0) from minute_stats') == $(sql 'select count(*) from orders') ]] && break
  sleep 1
done

check() { # description, expected, actual
  if [[ $2 == "$3" ]]; then echo "ok    $1: $3"; else echo "FAIL  $1: expected $2, got $3"; status=1; fi
}
orders=$(sql 'select count(*) from orders')
check "orders delivered" "$orders" "$(sql "select count(*) from orders where status = 'DELIVERED'")"
check "orders completed by exactly one courier" "$orders" \
  "$(sql "select count(*) from (select order_id from offers where status = 'COMPLETED' group by order_id having count(*) = 1) t")"
check "couriers holding two jobs at once" 0 "$(sql "
  select count(*) from offers a join offers b on a.courier_id = b.courier_id and a.id < b.id
  where tstzrange(a.created_at, a.closed_at) && tstzrange(b.created_at, b.closed_at)")"
check "events left unsent" 0 "$(sql 'select count(*) from outbox where published_at is null')"
check "orders placed, according to the event stream" "$orders" "$(sql 'select sum(placed) from minute_stats')"
check "orders delivered, according to the event stream" "$orders" "$(sql 'select sum(delivered) from minute_stats')"
echo "Longest wait for a courier: $(sql "select round(max(extract(epoch from assigned_at - created_at)), 1) from orders") s"
exit $status
