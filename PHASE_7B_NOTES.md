# Phase 7b notes: distributed tracing

Goal: open **one trace** for **one order** and see every hop: gateway, order-service, the database write, the outbox, Kafka,
catalog (stock), payment, delivery, notification. Phase 7 gave metrics and logs; this adds traces and links all three
(`traceId` in every JSON log line, a link from Loki to Jaeger, `X-Correlation-Id` still there).

## What was built

| Area | Change |
|---|---|
| All 7 services | `micrometer-tracing-bridge-otel` + `opentelemetry-exporter-otlp`; `management.tracing.sampling.probability` (env `TRACING_SAMPLING_PROBABILITY`, default 1.0); `management.otlp.tracing.endpoint` (env `OTLP_TRACING_ENDPOINT`) |
| Noise control | `management.observations.enable`: scheduled tasks and Spring Security spans off; an `ObservationPredicate` drops `/actuator/*` requests (common-web for servlet services, `ObservabilityConfig` in the gateway) |
| Kafka (5 services) | `spring.kafka.template.observation-enabled` and `spring.kafka.listener.observation-enabled`: a producer span and a `traceparent` header on every send, a consumer span around every `@KafkaListener` |
| **Outbox (the hard part)** | `outbox_events.traceparent` (4 migrations: catalog V3, delivery V3, payment V2, order V3). `OutboxWriter` stores the current W3C trace context; `KafkaOutboxSender` restores it as the parent of an `outbox publish` span before sending |
| Gateway | `io.micrometer:context-propagation` + `spring.reactor.context-propagation=auto`, so the reactive gateway keeps the trace context across threads and passes `traceparent` on to the services |
| `infra/otel`, compose | `otel-collector` (OTLP in, Jaeger out) and `jaeger` in the `observability` profile; every app service gets `OTLP_TRACING_ENDPOINT` / `TRACING_SAMPLING_PROBABILITY` |
| Grafana | Jaeger datasource; Loki derived field `TraceID` (log line -> trace) |
| Tests | `TraceparentTest`, `OutboxWriterTraceTest`, `KafkaOutboxSenderTest` (unit, no Docker); `TracePropagationIT` (real PostgreSQL + Kafka + OpenTelemetry SDK) |
| Scripts | `scripts/smoke-phase7b.sh`; `scripts/validate_observability.py` extended |

## How it works (the path of one event)

```
HTTP request ──► gateway span ──► order-service server span (current span = S1)
                                     │ OutboxWriter.append  (same DB transaction)
                                     └─ stores traceparent of S1 in outbox_events.traceparent
 ...later, in the outbox poller thread (no span active)...
OutboxPublisher ─► KafkaOutboxSender: restores S1 as parent ─► span "outbox publish" (child of S1)
                                     └─ KafkaTemplate observation: span "<topic> send" + header traceparent
Kafka ──► catalog / payment / delivery / notification @KafkaListener
          listener observation: span "<topic> receive", child of the send span, inside the SAME trace
          the consumer writes its own outbox row -> the trace continues to the next service
```
Without the stored `traceparent` the trace would stop at the database: the poller thread has no span, so Kafka's producer
span would start a **new** trace for every event. That is the classic gap when tracing is combined with an outbox.

## How to run

```bash
docker compose --profile apps --profile observability up -d --build
./scripts/smoke-phase7b.sh          # places an order and checks that one trace spans >= 4 services
```
Jaeger http://localhost:16686 (service `api-gateway` > Find Traces). In Grafana > Explore > Loki, a log line with a `traceId`
shows a **TraceID** link that opens the trace in Jaeger.
Apps in containers **without** the observability profile: set `TRACING_SAMPLING_PROBABILITY=0` (otherwise every service
warns that it cannot reach the collector). Apps on the host: the default endpoint `http://localhost:4318/v1/traces` reaches the
collector because compose publishes port 4318.

## Design decisions (and the interview answer)

1. **Store the trace context in the outbox row.** The only way to keep one trace across an asynchronous, decoupled publisher.
   Alternative: do not store it and use span *links* (loses the parent/child tree). Cost: one nullable column, no new table.
2. **W3C `traceparent` as plain text, parsed with Micrometer's `Propagator`.** No OpenTelemetry classes in `common-messaging`,
   only the Micrometer Tracing API, so the module still works when tracing is not on the classpath (the sender then sends plainly).
3. **Nothing breaks without tracing.** `OutboxWriter(jdbc)` and `KafkaOutboxSender(kafka, props)` still exist; the tracer is an
   `ObjectProvider`. Spring Boot disables tracing in tests unless `@AutoConfigureObservability`, so the existing tests are unchanged.
4. **OTLP/HTTP to a collector, not straight to Jaeger.** Services know one stable endpoint; sampling, retry, batching and the
   backend can change in the collector without redeploying 7 services.
5. **Sampling 1.0 is a demo setting.** In production 1-10% head sampling, or tail sampling in the collector (keep all errors and slow traces).
   Unsampled requests still carry the trace id (the `sampled` flag is part of `traceparent` and is honoured downstream).
6. **Scheduled-task and Spring Security spans are off.** The outbox poller runs twice a second per service: it would produce
   ~170,000 useless traces a day per service. Health and Prometheus scrapes are dropped for the same reason.
7. **Trace id vs correlation id.** Both stay. The correlation id is ours, visible to clients and in every log and event;
   the trace id belongs to the tracing system and exists only for sampled traffic. Logs have both, so either one finds the other.
8. **No trace ids as metric labels** (cardinality). Exemplars (metric -> trace links) are a possible next step, not done.

## Verification status

| Check | Result |
|---|---|
| Java parses (351 files, 0 syntax errors) | **Done** |
| Maven build, unit tests, `TracePropagationIT` and the other integration tests | **Not verified** (no Maven Central / Docker here). Run `mvn verify` |
| Micrometer Tracing API usage (`Propagator.extract(...).name().tag().start()`, `Tracer.withSpan`, `TraceContext.traceId/spanId/sampled`) | **Written from the API documentation, not compiled** |
| YAML (compose, collector, datasources, 7 application.yml), migration versions unique, poms contain the dependencies, 46 PromQL | **Done** (`scripts/validate_observability.py`) |
| Spring Boot property names (`management.tracing.sampling.probability`, `management.otlp.tracing.endpoint`, `management.observations.enable.*`, `spring.kafka.*.observation-enabled`, `spring.reactor.context-propagation`) | **From the Boot 3.4 documentation, not run**; a wrong name is silently ignored, so check Jaeger |
| Collector and Jaeger images start, Jaeger v2 accepts OTLP from the collector | **Not verified** (tags are defaults; override in `.env`) |
| Gateway really passes `traceparent` to the services (Reactor context propagation) | **Not verified**: the most likely place for a fix (see below) |
| Traces show in Jaeger, Loki -> Jaeger link works | **Not verified** |
| `smoke-phase7b.sh` | `bash -n` only |

## Manual checklist (first run)

1. `mvn verify` first. If `TracePropagationIT` fails to compile, the cause is the Micrometer API (see "may need a fix").
2. Compose up, `./scripts/smoke-phase7b.sh`. Expect: trace with `api-gateway`, `order-service`, `catalog-service`, `payment-service` (and delivery / notification a moment later).
3. Jaeger: open the trace. Look for the tree: gateway > order-service POST /api/orders > `outbox publish` > `order.order.created.v1 send` > `... receive` in catalog-service > ... The `outbox publish` span is the proof that the trace survived the outbox.
4. Decline path: place an order with `tok_declined`; the trace contains `payment.payment.failed.v1` and the compensation (`stock released`, `order cancelled`).
5. Stop Kafka, place an order, start Kafka: the order's trace gets its Kafka spans minutes later, still in the same trace (that is the point of storing the context).
6. Grafana Explore > Loki `{service_name="order-service"} | json`: a **TraceID** link next to a log line.

## Where the first run may need a fix

- **Gateway breaks the trace** (services show separate traces, no `api-gateway` parent): check `spring.reactor.context-propagation=auto` is
  active and `context-propagation` is on the classpath; Spring Cloud Gateway's Netty client observation is what writes `traceparent`.
  Fallback: a global filter that copies the `traceparent` header (the `Tracer` bean gives the current context).
- **Compile errors in `KafkaOutboxSender`**: `Propagator.Getter` / `Span.Builder` method names differ between Micrometer Tracing versions (the code targets 1.4, from Boot 3.4.5).
- **Consumer spans are in a new trace**: `spring.kafka.listener.observation-enabled` not applied (a custom `ConcurrentKafkaListenerContainerFactory`
  would ignore it; set `containerProperties.setObservationEnabled(true)`). The `@RetryableTopic` retry listeners use the same factory.
- **Traces exist but no `outbox publish` span**: `traceparent` column null: the writer ran with no active span (for example a scheduled
  job, like the saga step timeout), or tracing was off while writing. Both are expected for those rows.
- **Warnings "Failed to publish spans" in the logs**: collector not running; set `TRACING_SAMPLING_PROBABILITY=0` or start the observability profile.
- **`TracePropagationIT` times out**: it starts its own PostgreSQL and Kafka; check Docker memory. The probe listener must be started by the test (all other listeners are stopped on purpose).

## Known gaps

- The saga step-timeout job (orchestration mode) and other `@Scheduled` writers start new traces (no parent exists).
- SSE streams are one long server span each (minutes); they distort latency views; the p95 alert already excludes them.
- Reactive gateway log lines may lack `traceId` in the MDC; the trace itself is not affected.
- No exemplars (histogram bucket -> trace), no tail sampling, no Alertmanager.
- The 5 services that consume Kafka have no span attributes for business ids (orderId). Adding `orderId` as a *span tag* (not a metric label) is cheap and useful.

## Interview points

- Why a trace breaks at an outbox, and how storing `traceparent` fixes it; parent/child span versus a span link.
- W3C Trace Context: `traceparent` = version-traceid-spanid-flags; `sampled` flag; what "propagation" means and who injects/extracts (HTTP client/server, Kafka headers).
- Trace id vs correlation id vs request id.
- Head sampling vs tail sampling; cost of 100% sampling; why unsampled requests must still propagate the id.
- Why a collector between services and the backend.
- The three pillars linked: metrics tell you *that* something is wrong, traces *where*, logs *why*.
