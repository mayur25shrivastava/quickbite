# Phase 7 notes: metrics, logs and the monitoring stack

Goal: answer "is it healthy, and if not, where?" without attaching a debugger. Phase 7 covers **metrics** (Prometheus +
Grafana), **logs** (Alloy + Loki) and **alerts**. **Tracing** (OpenTelemetry, Jaeger, trace ids in logs) is Phase 7b, kept
separate so each part stays small and reviewable.

## What was built

| Area | Change |
|---|---|
| All 7 services | `micrometer-registry-prometheus`; `/actuator/prometheus` exposed; every series tagged `application=<service>`; latency histograms (`percentiles-histogram`) for `http.server.requests`, so p95/p99 can be computed in Prometheus |
| Security | `/actuator/prometheus` is `permitAll` in the 5 servlet services (the gateway has no Spring Security; it never blocks it) |
| `OutboxPublisher` | counter `outbox.published{topic}` (one increment per row, after the transaction committed), counter `outbox.failures`, gauge `outbox.pending` (existing) |
| Gateway `RateLimitFilter` | counter `ratelimit.rejected{scope=auth\|user\|ip}` |
| `infra/prometheus` | `prometheus.yml`, file-based service discovery (`targets/docker.yml`, `targets/host.yml.example`), `alerts.yml` (11 alerts) |
| `infra/loki`, `infra/alloy` | single-node Loki (7 days); Grafana Alloy reads container logs from the Docker socket, labels them `service_name` and `level` |
| `infra/grafana` | provisioned datasources (Prometheus, Loki) and 3 dashboards: *Service overview* (RED, JVM, Hikari, logs), *Orders and messaging* (saga outcomes, outbox, DLQ, lag, cache, breakers, rate limits), *Follow one request in the logs* |
| `docker-compose.yml` | profile `observability`: prometheus, loki, alloy, grafana (+4 named volumes, image tags overridable in `.env`) |
| Scripts | `scripts/smoke-phase7.sh`, `scripts/gen_dashboards.py` (generates the dashboard JSON), `scripts/validate_observability.py` (static checks) |
| Tests | `OutboxIT` (+1: per topic and failure counters), `RateLimitFilterTest` (+1: counted by scope), new `PrometheusEndpointIT` (order-service: public, tagged, expected series) |

## How to run

```bash
cp .env.example .env            # as before
docker compose --profile apps --profile observability up -d --build
./scripts/smoke-phase7.sh
```
Grafana http://localhost:3000 (admin / admin, change on first login; set `GRAFANA_ADMIN_PASSWORD` to avoid the default),
Prometheus http://localhost:9090 (Alerts page shows the rules), Loki http://localhost:3100/ready.

Services on the host (`mvn spring-boot:run`) instead of containers: rename `infra/prometheus/targets/host.yml.example` to
`host.yml` and move `docker.yml` away. Metrics and dashboards work; logs do not (Alloy reads container logs only).

Change a dashboard: edit `scripts/gen_dashboards.py`, run it, restart Grafana (or edit in the UI; provisioning allows UI
edits but they are lost when the file is regenerated).

## Design decisions (and the interview answer)

1. **Saga outcomes without new code in the saga.** Order outcomes are derived from `outbox_published_total{topic=...}`
   (confirmed / rejected / cancelled events published by the order service). Every outcome already becomes exactly one event,
   so counting events is exact and needs no change to constructors or tests. Trade-off: the metric is "events published",
   not "orders in state X"; for a state snapshot query the database.
2. **Counters tagged by `topic`, not by order id.** Label values must be a small fixed set. One time series per label
   combination: ids as labels would create millions of series (cardinality explosion) and kill Prometheus. Same rule for logs:
   only `service_name` and `level` are Loki labels; `correlationId` stays in the JSON body and is found with a filter.
3. **Histograms, not pre-computed percentiles.** `percentiles-histogram` publishes buckets, so p95 can be aggregated across
   instances with `histogram_quantile` (client-side percentiles cannot be averaged). Cost: ~70 series per endpoint.
   Only `http.server.requests` has it.
4. **Alerts on symptoms, with a `for:` duration and a minimum traffic.** `HighErrorRate` also requires traffic above 0.1 req/s,
   so one failed request at night does not page anyone. `DeadLetterMessages` has no `for:` on purpose: any dead letter needs a person.
5. **Grafana Alloy instead of Promtail.** Promtail reached end of life in March 2026; Alloy is the supported agent and
   discovers containers through the Docker socket (mounted read-only).
6. **File-based service discovery for Prometheus.** One file lists targets; running services in compose or on the host means
   swapping a file, with no change to `prometheus.yml`.
7. **Metrics are scraped (pull), logs are pushed.** Pull makes "is the service down" a query (`up == 0`) and lets Prometheus control load.
8. **Security trade-off.** `/actuator/prometheus` is unauthenticated on the application port, for simplicity. Series reveal
   endpoint names and volumes. In production: a separate management port (`management.server.port`) reachable only from the
   monitoring network, or a network policy.
9. **Resilience of the pipeline.** If Loki or Alloy is down, applications are unaffected (they only write to stdout).

## Verification status

| Check | Result |
|---|---|
| Java parses (344 files, 0 syntax errors) | **Done** |
| Maven build, unit and integration tests (including the 3 new ones) | **Not verified** (no Maven Central / Docker in the sandbox). Run `mvn verify` |
| All 46 PromQL expressions (11 alerts, 35 dashboard queries) parse (`promql-parser`) | **Done** (`scripts/validate_observability.py`) |
| YAML / JSON well-formed; dashboards have unique ids, fit the 24-column grid, no overlapping panels; compose services/volumes present | **Done** |
| Metric names and labels match what the code and Micrometer export (read from the source: `outbox.published` -> `outbox_published_total` etc.) | **Reasoned, not run** |
| Prometheus really loads the config/rules, targets go up | **Not verified** (no Docker; `promtool` could not be downloaded) |
| Alloy config syntax (River/Alloy language written from the documentation) | **Not verified** |
| Loki config accepted by the image; image tags exist | **Not verified** (tags are defaults, override in `.env`) |
| Dashboards render with data | **Not verified** |
| `smoke-phase7.sh` | `bash -n` only |

## Manual checklist (first run)

1. `docker compose --profile apps --profile observability up -d --build`, then `./scripts/smoke-phase7.sh`.
2. Prometheus > Status > Targets: 7 targets UP. Status > Rules: 11 rules, none in error.
3. `docker compose logs alloy loki`: no config errors. If Alloy complains, fix `infra/alloy/config.alloy` (usually a renamed argument).
4. Grafana > Dashboards > QuickBite: open the 3 dashboards. Place a few orders (frontend or `smoke-phase4.sh`) and watch
   *Orders and messaging* move: confirmed, cancelled (use `tok_declined`), rejected (quantity above stock).
5. Alert drill: `docker compose stop payment-service`: `ServiceDown` fires after 1 minute (Prometheus > Alerts).
   `docker compose stop kafka`: `OutboxBacklog` after orders are placed.
6. Logs dashboard: copy `X-Correlation-Id` from `curl -i` on a request and paste it into the variable.

## Where the first run may need a fix

- Dashboard panels empty: open Explore, run the query, compare the label names with the real series (`uri` for POST routes
  is the Spring route pattern, e.g. `/api/orders`). Fix in `scripts/gen_dashboards.py`.
- `KafkaConsumerLag`: the Spring Kafka consumer metric name depends on the client version; check
  `curl localhost:8083/actuator/prometheus | grep kafka_consumer_fetch`.
- `resilience4j_circuitbreaker_state` is bound in order and payment services only; the gateway uses its own Spring Cloud
  breaker metrics (`resilience4j_*` appear there only if the Micrometer binder is present).
- Loki rejecting old logs or "entry too far behind" after a restart: harmless on a laptop.
- If the `PrometheusEndpointIT` context fails to start, compare it with `OrderApiIT` (Testcontainers setup) first.

## Known gaps

- notification-service has HTTP/JVM metrics but no business metrics (sent / failed per channel): easy follow-up with a counter in `NotificationDispatcher`.
- No Alertmanager: rules are visible in Prometheus and Grafana but nobody is notified.
- No gateway-specific test for `/actuator/prometheus`.
- Trace ids are not in the logs yet: Phase 7b (Micrometer Tracing OTel bridge, OTLP, otel-collector, Jaeger, `traceparent` stored in outbox rows so a trace continues across Kafka).

## Interview points

- The four golden signals / RED: rate, errors, duration on every service; saturation from Hikari pending, GC, consumer lag, outbox backlog.
- Why the outbox backlog gauge is the best "Kafka is unhealthy" alert for a service that uses an outbox: it keeps working when the producer cannot report errors.
- Cardinality: what a label is, why `orderId` must never be one, how Loki labels differ from fields.
- `rate()` of a counter vs the counter itself; why `increase()` over a window is used for "how many in 5 minutes".
- Why `histogram_quantile` over summed buckets and not an average of per-instance p95.
- Symptom-based alerting vs cause-based, and why `for:` exists.
