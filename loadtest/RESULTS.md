# Load test results

**Measured 2026-12-14 on one Windows laptop with k6 (Docker).** Every number below comes from a run on that laptop; the raw
`--summary-export` files are in `loadtest/out/` (git-ignored). The laptop ran the load generator and all 13 containers together, so
treat the figures as the shape of the system and its first limits, not as what a server would do.

How to run: `loadtest/README.md`.

## Environment
| | |
|---|---|
| Date | 2026-12-14 |
| Machine | Intel Core i3-1005G1 (2 cores / 4 threads, 1.2 GHz base), 16 GB RAM, 256 GB SSD, plugged in, restarted before the final runs |
| Operating system | Windows, Docker Desktop (Engine 29) |
| Given to Docker | 4 CPUs, about 7.65 GB |
| Where the stack ran | docker compose, `--profile apps` only (Prometheus, Grafana, Loki, Jaeger and the collector were stopped) |
| Replicas per service | 1 each |
| AI provider | mock |
| Rate limiter | off (`RATE_LIMIT_ENABLED=false`) |
| Tracing | sampling 0 (`TRACING_SAMPLING_PROBABILITY=0`) |
| k6 | `grafana/k6` Docker image, run on the same laptop (`host.docker.internal:8080`); image version not recorded |
| Each run | one warm-up run first (thrown away), 45 s pause between runs |

## Results (final runs, three repeats per level)
`browse.js`: one round = list restaurants + open a menu + search, so 1 round is about 3 requests. `order.js`: `POST /orders`, response
time is the HTTP request only; payment and delivery run asynchronously after the 201.

| Script | Load | Requests/s | p95 | p99 | Max | Error rate | Dropped iterations | Notes |
|---|---|---|---|---|---|---|---|---|
| smoke.js | 1 user | | 676 ms (cold) | | | 0% | 0 | 25/25 checks; expected 404s declared in the script |
| browse.js | 25 rounds/s, 2 min x3 | 74.5, 74.6, 74.6 | 36, 33, 90 ms | 70, 63, 205 ms | 377, 245, 695 ms | 0%, 0%, 0% | 0, 0, 0 | 3 of 3 clean |
| browse.js | 35 rounds/s, 2 min x3 | 104.3, 104.1, 104.4 | 136, 194, 69 ms | 459, 744, 149 ms | 982, 1492, 529 ms | 0%, 0%, 0% | 0, 11, 0 | no errors; run 2 dropped 11 of about 4,200 iterations (0.26%), so this is the edge |
| browse.js | 50 rounds/s, 2 min x1 | | | | | errors | many | saturated: k6 used all 400 VUs, some requests ended in EOF, thresholds crossed (numbers in `final-r50-run1.json`) |
| order.js | 2 orders/s, 2 min x3 | | 15,121 / 150 / 95 ms | 17,908 / 224 / 136 ms | 26,160 / 355 / 184 ms | 8.39% / 0% / 0% | 28 / 0 / 0 | run 1 was a stall (see below); runs 2 and 3 clean |
| order.js | 5 orders/s, 2 min x3 | | 131, 117, 102 ms | 194, 177, 143 ms | 302, 259, 210 ms | 0%, 0%, 0% | 0, 0, 0 | 3 of 3 clean |
| order.js | 10 orders/s, 2 min x3 | | 169, 233, 178 ms | 352, 657, 351 ms | 721, 947, 676 ms | 0%, 0%, 0% | 0, 0, 0 | 3 of 3 clean; about 1,360 orders per run |
| mixed.js | | | | | | | | not run |

The p95 / p99 / max columns for `order.js` are `http_req_duration{name:POST /orders}`. An order run has a 20 s ramp-up, the hold,
and a 10 s ramp-down; the number of orders is about 280 / 685 / 1,360 per run at 2 / 5 / 10 per second (the request count in the
export also includes about 45 setup requests).

## What happened to the orders
After the order runs the `orders` table held about 7,000 orders in `CONFIRMED` (payment succeeded) and none in a pending or stuck
state; the small number of `DELIVERED`, `ASSIGNED`, `CANCELLED` and `REJECTED` orders come from the smoke scripts. Orders stay
`CONFIRMED` because no courier is free; delivery assignment is a separate queue. So the payment saga kept up with 10 orders/s.

## What limited it
- **Browse path:** clean at 25 rounds/s (about 75 requests/s), at the edge at 35 (about 104 requests/s), saturated at 50 on a 2-core
  laptop that also runs the load generator. `catalog-service` was the busiest Java container in earlier snapshots; the cause was not
  isolated further.
- **Order path:** the first 2 orders/s run stalled for about 30 s and again briefly at the end (8.4% errors, p95 15 s). The Kafka broker log
  shows its controller heartbeats timing out for 4 to 8 s at a time, and the order-service log shows producer timeouts and
  `NOT_LEADER_OR_FOLLOWER` at the same moment. Kafka (one broker, KRaft, 66 topics, 53 consumer groups) is the first thing to
  stall on this laptop. The same load was clean in every later run (6 of 6 runs at 2, 5 and 10 orders/s after it). I did not prove
  whether the cause was a cold start or a Kafka pause, so I treat it as a risk, not as solved.

## What changed between the first and the final browse numbers
The first browse runs on the same day were worse and not repeatable: 25 rounds/s was clean once (p95 312 ms) and 35 rounds/s was
clean once and degraded in 3 of 3 repeats (p95 1.5 to 4.4 s, up to 3.7% errors, up to 2,109 dropped iterations). At that time
tracing sampling was still 1.0 while the collector was stopped (the gateway logged a failed span export every few seconds), and
the laptop had Windows load of about 79% while idle. Before the final runs I set tracing sampling to 0, restarted Windows and
the containers, and ran on mains power; the same load then ran with p95 33 to 90 ms. I changed several things at once, so I cannot
say which one made the difference.

## Not measured
- `mixed.js`, more than one replica of any service, observability stack running during the load, real LLM provider, real network.
- The `50 rounds/s` browse run has no usable latency figures (the system was saturated).

## Sentences for the resume (use only what you are comfortable defending)
Safe version (every run clean):
"Load-tested with k6 on a 2-core laptop (single instance per service, docker compose): about 75 browse requests/s with p95 under
100 ms and 0 errors, and 10 orders/s (600 orders/min) placed with p95 under 250 ms, 0 errors, all orders confirmed by the payment saga."

Edge version: "...up to about 100 requests/s with 0 errors and p95 under 200 ms."

In an interview say it plainly: laptop, load generator on the same machine, mock AI, rate limiter off, one cold-start Kafka stall
I saw and did not fully root-cause.