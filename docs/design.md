# Handoff design

## The problem

Orders and couriers change constantly, and several servers act on them at the same time. Three things must stay true:

1. A courier has at most one live offer or job, and so does an order.
2. Every order the API confirmed is eventually delivered, as long as couriers are available.
3. Anything built from events, such as the statistics, agrees with the orders themselves.

## An order's life

```mermaid
stateDiagram-v2
  [*] --> WAITING: placed
  WAITING --> OFFERED: matched to a courier
  OFFERED --> ASSIGNED: accepted
  OFFERED --> WAITING: declined, or 15 s pass
  ASSIGNED --> PICKED_UP: collected
  ASSIGNED --> WAITING: courier silent for 60 s
  PICKED_UP --> DELIVERED: handed over
```

Every arrow is one SQL update that names the state it expects, such as `... where status = 'PENDING' and expires_at > now()`. PostgreSQL applies updates to one row in turn. When a courier accepts at the moment an offer expires, one update changes the row and the other finds nothing to change.

## Decisions

### Row locks for safety, one lock for quality

A round reads the waiting orders and free couriers, matches them, then locks the chosen rows with `for update skip locked` and checks their status again. Two rounds at once can't take the same row, and because they skip locked rows instead of waiting, they can't deadlock. Couriers are locked first, then only the orders matched to them. Locking both sides fully let two rounds block each other and offer nothing, which a repeated test caught.

A PostgreSQL advisory lock also keeps rounds to one at a time. That lock is only for quality: two rounds running together would each see half the couriers. `ConcurrencyTest` runs 12 rounds at once without it and finds no double booking.

I considered electing one server as leader. It would need a lease and a timeout, and dispatch would stop until the timeout passed. PostgreSQL drops an advisory lock as soon as its connection closes.

### The database has the last word

Two partial unique indexes allow one live offer per courier and one per order. The code should never hit them. They are there so that a future bug causes an error instead of a double booking.

### An outbox between PostgreSQL and Kafka

Saving an order and then sending an event is two steps, and a crash between them loses the event. So the event is written to an `outbox` table in the same transaction as the change, and a relay sends it to Kafka and marks it sent.

A crash after sending but before marking sends it twice. Each consumer saves the event's id in the same transaction as its own update, so the repeat does nothing. `EventsTest` sends every event twice to check this.

### Why Kafka at all

PostgreSQL alone could carry this many events. Kafka earns its place because two independent readers want the same stream: the statistics need each event once across all servers, and the live map needs every event on every server. Consumer groups give both without the dispatcher knowing about either. For a single reader I would leave Kafka out.

### The simple matching method

The comparison in the README showed no gain from the optimal algorithm, so the default repeatedly takes the cheapest pair. Cost is the distance to the pickup minus two metres for each second the order has waited, so a distant order rises in priority until someone takes it. `MATCHER=optimal` switches to the Hungarian algorithm, which is checked against brute force on 5,000 small cases.

### Positions live in their own table

Couriers report every second, but their status rarely changes. With both in one row, each report would wait whenever a round had that courier locked. The reply to each report contains the courier's whole current task, so an app that restarts needs nothing else to catch up.

### Counting events in batches

The first load test showed that the most expensive query was the smallest one: adding 1 to the current minute's totals. Four consumers were queueing for the same row, and it used 12.5 seconds of database time in a 30-second run. The consumer now adds up a batch in memory and writes once per minute touched.

The statistics can be up to half a second behind as a result. Back-to-back runs showed no clear change in API response times, so the gain is spare database capacity.

## When something fails

| Failure | What happens |
|---|---|
| A server dies mid-round | Its transaction rolls back and its locks are released. The other server runs the next round. |
| A server dies mid-request | nginx sends the request to the other server. Repeating it is safe. |
| Kafka is down | Orders and dispatch carry on. Events wait in the outbox, and the statistics and event list fall behind. In a trial 20-second outage, all 400 orders were delivered and the statistics caught up. |
| PostgreSQL is down | Everything stops. The API returns errors until it is back. |
| A courier goes silent before pickup | After 60 seconds the order returns to the queue. |
| A courier goes silent after pickup | The order stays with them, since they have the food. A person would need to step in. |
| A browser is slow | It has its own queue, so only its own updates are dropped. The next snapshot is complete. |

## Limits

- One round handles 200 orders, so dispatch tops out near 200 orders a second. Beyond that, the city would be split into zones with one lock each.
- PostgreSQL and Kafka each run as a single copy, so either one is a single point of failure.
- The live map reads the whole city twice a second on each server. That suits a demo, not thousands of couriers on screen.
