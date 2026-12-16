# Load tests (k6)

| Script | What it does | Default load |
|---|---|---|
| `smoke.js` | 1 user, 5 rounds: browse, order, read the order. Run first, after every change to these scripts. | 5 iterations |
| `browse.js` | Restaurant list, menu and dish search (cached and database reads) | 50 rounds/s for 1 min |
| `order.js` | Place orders: idempotency, price lookup, outbox write, 201 | ramp to 10 orders/s, hold 1 min |
| `mixed.js` | browse 40/s + orders 5/s + chat 1/s at the same time | 2 min, `-e SCALE=3` triples it |

Every script prepares its own data (a restaurant with a menu that never runs out, a pool of customers), so it can be run against any
environment without a seed. Thresholds are in each file and make `k6 run` exit non-zero when missed, so these can run in a pipeline.

## Run
```bash
# 1. Install k6: https://grafana.com/docs/k6/latest/set-up/install-k6/   (or: docker run --rm -i --network host grafana/k6 run - < loadtest/smoke.js)
# 2. Switch the gateway rate limiter off. It exists to stop abuse (20 requests burst, 10 per second per user, 20 logins burst per IP),
#    and a load test from one machine would only measure the limiter.
RATE_LIMIT_ENABLED=false docker compose --profile apps up -d --build      # Kubernetes: set RATE_LIMIT_ENABLED to "false" in the ConfigMap
# 3. Go
k6 run loadtest/smoke.js
k6 run loadtest/browse.js
k6 run loadtest/order.js
k6 run loadtest/mixed.js
k6 run -e BASE_URL=http://localhost:8080 -e RATE=100 -e DURATION=3m loadtest/browse.js      # Prometheus remote write: add  -o experimental-prometheus-rw
```
Watch Grafana (Phase 7) while it runs: request rate and p95 per service, JVM memory, Kafka consumer lag, outbox backlog, DB pool
usage. A k6 number alone says "slow"; the dashboards say where.

## How to read the output
- **`http_req_duration{name:...}`** p95 and p99 per endpoint (the thresholds). The average hides the slow tail.
- **`dropped_iterations` must be 0.** The scripts use an *arrival-rate* (open) model: a new user arrives every 1/RATE seconds whether or not
  the system keeps up. If k6 cannot start them in time it drops iterations, and the run measured the load generator, not the system.
- **`http_req_failed` under 1%.** Order creation returns 201 as soon as the order and its outbox row are committed; the payment and
  delivery steps are asynchronous, so a fast 201 does not prove the whole saga keeps up. Check order statuses and Kafka lag too.
- The AI chat is limited to 10 questions per user per minute; `mixed.js` counts 429 as an expected answer. Runs use the mock model; with a
  real provider latency and cost are different, raise the chat threshold and keep the rate low.
- Run on a machine that is not also running the system under test, or say so with the numbers.

## Results
See `RESULTS.md`. It holds the measurements from YOUR environment; none were taken in the sandbox where this was written.
