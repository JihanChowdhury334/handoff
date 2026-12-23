# Handoff

Handoff is a delivery dispatch system. Orders come in over a REST API, and it decides which courier to offer each one while couriers move, decline, go quiet and disconnect. Two copies of the server run at once, and either can die without losing an order.

The city, couriers and orders are simulated.

![Placing an order on the live map and watching a courier collect it](docs/demo.gif)

## Run it

You need Docker.

```
docker compose up --build
```

Open <http://localhost:8080>. Forty simulated couriers are already working. Press **Place an order**, click two points on the map, and follow your order. The API reference is at <http://localhost:8080/swagger-ui/index.html>.

## How it works

```mermaid
flowchart LR
  B[React map] <-->|REST, live stream| N[nginx]
  C[Couriers] -->|position, answers| N
  N --> S1[Spring Boot server 1]
  N --> S2[Spring Boot server 2]
  S1 & S2 <--> P[(PostgreSQL)]
  S1 & S2 <-->|order events| K[[Kafka]]
```

Once a second, one of the servers matches waiting orders to free couriers and sends each courier an offer that lasts 15 seconds. If the courier accepts, the order is theirs. If they decline, or don't answer, it goes back in the queue for someone else.

- **No double booking.** Row locks stop two servers from claiming the same courier or order. Two partial unique indexes in PostgreSQL enforce the same rule if the code is ever wrong.
- **No lost events.** Each change and its event are saved in one transaction, then sent to Kafka. Consumers ignore repeats, so the totals stay right after a crash.
- **Safe retries.** Placing an order takes an idempotency key, and every other write can be repeated without changing the result.

[docs/design.md](docs/design.md) explains the decisions, what I tried instead, and what happens when each part fails.

## What I measured

### Which matching method is best?

I simulated 200 three-hour shifts at each of three demand levels, with 100 couriers. Every method got the same orders. Times are minutes from placing an order to delivery, and ± is a 95% confidence interval on the difference from the first row.

| Method, run every second | Quiet | Busy | Dinner rush |
|---|---|---|---|
| Oldest order first, to its nearest courier | 16.6 | 65.4 | 64.2 |
| Cheapest pair first | 16.6 (−0.00 ± 0.01) | 20.9 (−44.4 ± 0.8) | 27.1 (−37.1 ± 0.5) |
| Optimal (Hungarian algorithm) | 16.6 (−0.01 ± 0.01) | 21.0 (−44.4 ± 0.8) | 27.1 (−37.1 ± 0.5) |

Serving the oldest order first falls apart once couriers are scarce. Each free courier gets sent across the city, which keeps them busy longer, which makes couriers scarcer still. Average travel to pickup rises from 1.7 km to 5.1 km.

I expected the optimal algorithm to win, and it doesn't: picking the cheapest pair, over and over, does just as well. Handoff therefore uses the simpler method. Waiting longer to collect bigger batches changed the average by less than a minute either way.

The size of the gap depends on my made-up city, and "Busy" is set close to the most these couriers can handle.

### How much load can it take?

Two servers, PostgreSQL, Kafka and the load generator all shared one 4-core machine. Each level ran three times for 20 seconds, and the table shows the range. Orders are sent on a fixed timetable and timed from when they were due, so a slow server can't hide by slowing the test down.

| Load | Placing an order, p50 | p95 | p99 |
|---|---|---|---|
| 50 orders/s and 1,000 couriers | 2–3 ms | 5–11 ms | 8–16 ms |
| 100 orders/s and 2,000 couriers | 5–6 ms | 15–26 ms | 23–53 ms |

Each courier also reports its position every second. Half of the orders had a courier in under a second, and 95% in under two. At 100 orders/s the machine's processors are nearly full, so I didn't go higher.

### What happens when a server dies?

[scripts/crash-test.sh](scripts/crash-test.sh) kills one server without warning while 20 orders a second come in, restarts it 10 seconds later, then checks the database. In the latest run, all 800 orders were delivered exactly once, no courier held two jobs at once, and the totals built from Kafka matched the orders table. The longest any order waited for a courier ranged from 3 to 18 seconds across runs, with the slowest on GitHub's machines. CI repeats this test on every pull request.

## Run the tests and measurements

You need Java 21, Maven, Node 22 and Docker.

```
mvn verify                                            # server, matching and simulator tests
cd web && npm ci && npm test                          # front-end tests
scripts/crash-test.sh                                 # kill a server and check the books
java -jar sim/target/handoff-sim.jar compare          # compare matching methods
java -jar sim/target/handoff-sim.jar live --servers http://localhost:8081,http://localhost:8082 \
  --couriers 2000 --orders-per-minute 6000 --seconds 20 --speed 200 --heartbeat-ms 1000   # load test
```

The server tests start real PostgreSQL and Kafka containers. For the load test, run `server/target/handoff-server.jar` twice with `PORT` set to 8081 and 8082, next to a local PostgreSQL and Kafka.

## Put it online

[deploy/setup.sh](deploy/setup.sh) installs everything on one new Ubuntu 24.04 server with 2 GB of memory, such as a $12 a month AWS Lightsail server. Use this as the server's launch script, and the site should be up on port 80 about 15 minutes later:

```
curl -fsSL https://raw.githubusercontent.com/JihanChowdhury334/handoff/main/deploy/setup.sh | bash
```

## Where things are

| Folder | What's in it |
|---|---|
| `engine` | The three matching methods, in plain Java |
| `server` | The Spring Boot API, dispatcher and Kafka consumers |
| `sim` | The simulator, load generator and matching comparison |
| `web` | The React and TypeScript map |
| `deploy` | The server setup script |

## What it doesn't do

There are no accounts, so anyone who can reach the API can act as any courier. A courier carries one order at a time, orders can't be cancelled, and travel follows a plain street grid with no traffic.
